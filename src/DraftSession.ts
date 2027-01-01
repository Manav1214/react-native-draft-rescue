import { AppState } from 'react-native';
import { checkKey, getNative, toError } from './native';
import {
  DraftRescueError,
  type DraftOptions,
  type DraftState,
  type DraftValues,
} from './types';

const WEEK = 7 * 24 * 60 * 60 * 1000;

interface NativePhoto {
  id: string;
  field: string;
  uri: string;
}

interface NativeDraft {
  values: string;
  photos: NativePhoto[];
}

type Fields = Record<string, unknown>;

/**
 * One live draft. It belongs to the key and not to a component: Android can rebuild the screen
 * while the camera is open, and the photo must still reach the same form.
 */
export class DraftSession<T extends object> {
  state: DraftState<T>;

  private readonly options: Required<DraftOptions>;
  private readonly listeners = new Set<() => void>();
  private readonly loading: Promise<void>;
  private early: Fields = {};
  private timer: ReturnType<typeof setTimeout> | null = null;
  private dirty = false;
  private unusedPhotos: string[] = [];
  private busy = 0;
  private generation = 0;

  constructor(
    readonly key: string,
    private readonly initial: T,
    options: DraftOptions = {},
    private readonly onIdle: () => void = () => {}
  ) {
    checkKey(key);
    this.options = {
      debounceMs: options.debounceMs ?? 300,
      expiresAfterMs: options.expiresAfterMs ?? WEEK,
      version: options.version ?? 1,
    };
    this.state = {
      ready: false,
      restored: false,
      values: { ...initial } as DraftValues<T>,
      error: null,
    };
    this.loading = this.load();
  }

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    if (!sessions.has(this.key)) sessions.set(this.key, this);
    return () => {
      this.listeners.delete(listener);
      // React may subscribe again at once, for example in StrictMode.
      if (this.listeners.size === 0) setTimeout(() => this.release(), 0);
    };
  };

  getState = () => this.state;

  setValues = (changes: Partial<DraftValues<T>>) => {
    if (!this.state.ready) Object.assign(this.early, changes);
    this.apply(changes as Fields);
    if (this.state.ready) this.scheduleSave();
  };

  flush = async () => {
    await this.loading;
    this.cancelTimer();
    if (this.dirty) await this.save();
  };

  capturePhoto = (field: string) => this.openPhoto(field, 'camera');

  pickPhoto = (field: string) => this.openPhoto(field, 'gallery');

  clear = async () => {
    await this.loading;
    this.generation++;
    this.cancelTimer();
    this.dirty = false;
    this.unusedPhotos = [];
    this.update({
      restored: false,
      error: null,
      values: { ...this.initial } as DraftValues<T>,
    });
    await this.call(async () => getNative()?.clear(this.key));
  };

  /**
   * Picks up photos that were stored after the draft was loaded. After a kill, Android starts the
   * form and `CaptureActivity` together, and the form is often faster.
   */
  async collectPhotos() {
    await this.loading;
    if (this.busy > 0) return; // openPhoto delivers this one itself.
    const generation = this.generation;
    const photos = ((await getNative()?.waitingPhotos(this.key)) ??
      []) as NativePhoto[];
    if (photos.length === 0 || generation !== this.generation) return;
    const values: Fields = { ...this.state.values };
    for (const photo of photos) this.place(values, photo);
    this.update({ values: values as DraftValues<T> });
    this.cancelTimer();
    await this.save(photos.map((p) => p.id));
  }

  /** Used by `clearAll`, which has already deleted the files. */
  reset() {
    this.generation++;
    this.cancelTimer();
    this.early = {};
    this.dirty = false;
    this.unusedPhotos = [];
    this.update({
      restored: false,
      values: { ...this.initial } as DraftValues<T>,
    });
  }

  private async load() {
    const generation = this.generation;
    let saved: NativeDraft | null = null;
    let stored: Fields = {};
    let error: DraftRescueError | null = null;
    try {
      const native = getNative();
      saved = ((await native?.load(this.key, this.options.version)) ??
        null) as NativeDraft | null;
      if (generation !== this.generation) saved = null;
      if (saved) stored = JSON.parse(saved.values);
    } catch (reason) {
      error = toError(reason);
    }

    const photos = saved?.photos ?? [];
    const values: Fields = { ...this.initial, ...stored };
    for (const photo of photos) this.place(values, photo);
    // Typing that happened before the draft arrived is newer than the draft.
    this.update({
      ready: true,
      restored: saved !== null,
      error,
      values: { ...values, ...this.early } as DraftValues<T>,
    });
    if (photos.length > 0) {
      await this.save(photos.map((p) => p.id)).catch(() => {});
    } else if (Object.keys(this.early).length > 0) {
      this.scheduleSave();
    }
    this.early = {};
  }

  private async openPhoto(
    field: string,
    source: 'camera' | 'gallery'
  ): Promise<string | null> {
    this.busy++;
    try {
      await this.loading;
      const native = getNative();
      if (!native) {
        throw new DraftRescueError(
          'unsupported',
          'Photos are supported on Android only'
        );
      }
      const generation = this.generation;
      // The app may be dead a second from now, so the form goes to disk first.
      this.cancelTimer();
      await this.save();
      const photo = (await native.openPhoto(
        this.key,
        field,
        source
      )) as NativePhoto | null;
      if (!photo) return null;
      if (generation !== this.generation) {
        // The draft was cleared meanwhile. Do not leave the photo behind.
        await native.confirmPhotos(this.key, [photo.id]);
        await native.deletePhotos(this.key, [photo.uri]);
        return null;
      }
      const values: Fields = {};
      this.place(values, photo);
      this.apply(values);
      this.cancelTimer();
      await this.save([photo.id]);
      return photo.uri;
    } catch (reason) {
      throw toError(reason);
    } finally {
      this.busy--;
      if (this.listeners.size === 0) this.release();
    }
  }

  private place(values: Fields, photo: NativePhoto) {
    const previous = values[photo.field];
    if (typeof previous === 'string' && previous !== photo.uri) {
      this.unusedPhotos.push(previous);
    }
    values[photo.field] = photo.uri;
  }

  private apply(changes: Fields) {
    const before = this.state.values as Fields;
    for (const [field, value] of Object.entries(changes)) {
      const old = before[field];
      if (typeof old === 'string' && old !== value && old.startsWith('file:')) {
        this.unusedPhotos.push(old);
      }
    }
    this.dirty = true;
    this.update({ values: { ...before, ...changes } as DraftValues<T> });
  }

  private scheduleSave() {
    this.cancelTimer();
    this.timer = setTimeout(() => {
      this.timer = null;
      this.save().catch(() => {});
    }, this.options.debounceMs);
  }

  private cancelTimer() {
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }

  /** Photos leave the inbox only after the draft that holds them is on disk. */
  private async save(photoIds: string[] = []) {
    this.dirty = false;
    const generation = this.generation;
    const replaced = this.unusedPhotos;
    this.unusedPhotos = [];
    try {
      await this.call(async () => {
        const values = JSON.stringify(this.state.values);
        // The form may have moved a photo elsewhere, for example into a list.
        const unused = replaced.filter((uri) => !values.includes(uri));
        const native = getNative();
        if (!native) return;
        await native.save(
          this.key,
          values,
          this.options.version,
          this.options.expiresAfterMs
        );
        if (photoIds.length > 0) await native.confirmPhotos(this.key, photoIds);
        if (unused.length > 0) await native.deletePhotos(this.key, unused);
      });
    } catch (error) {
      if (generation === this.generation) {
        this.dirty = true;
        this.unusedPhotos.push(...replaced);
      }
      throw error;
    }
  }

  private async call(work: () => Promise<unknown>) {
    try {
      await work();
      if (this.state.error) this.update({ error: null });
    } catch (reason) {
      const error = toError(reason);
      this.update({ error });
      throw error;
    }
  }

  private update(changes: Partial<DraftState<T>>) {
    this.state = { ...this.state, ...changes };
    this.listeners.forEach((listener) => listener());
  }

  /** Saves and forgets the session when nothing uses it any more. */
  release() {
    if (this.listeners.size > 0 || this.busy > 0) return;
    this.flush()
      .catch(() => {})
      .then(() => {
        if (this.listeners.size === 0 && this.busy === 0) this.onIdle();
      });
  }
}

const sessions = new Map<string, DraftSession<any>>();

export function getSession<T extends object>(
  key: string,
  initial: T,
  options?: DraftOptions
): DraftSession<T> {
  let session = sessions.get(checkKey(key));
  if (!session) {
    const created = new DraftSession(key, initial, options, () => {
      if (sessions.get(key) === created) sessions.delete(key);
    });
    sessions.set(key, created);
    session = created;
  }
  return session;
}

/**
 * What a screen may call, even after it has closed. The call then goes to the session that is in
 * use now, so two sessions never overwrite each other.
 */
export function getActions<T extends object>(session: DraftSession<T>) {
  const live = (): DraftSession<T> => {
    const current = sessions.get(session.key);
    if (current) return current;
    sessions.set(session.key, session);
    setTimeout(() => session.release(), 0);
    return session;
  };
  return {
    setValues: (changes: Partial<DraftValues<T>>) => live().setValues(changes),
    capturePhoto: (field: string) => live().capturePhoto(field),
    pickPhoto: (field: string) => live().pickPhoto(field),
    flush: () => live().flush(),
    clear: () => live().clear(),
  };
}

export function findSession(key: string): DraftSession<any> | undefined {
  return sessions.get(key);
}

export function resetSessions() {
  sessions.forEach((session) => session.reset());
}

AppState.addEventListener('change', (next) => {
  sessions.forEach((session) => {
    // In the background Android may kill the app at any time. Back in front, CaptureActivity has
    // closed, and it closes only after its photo is stored.
    const work = next === 'active' ? session.collectPhotos() : session.flush();
    work.catch(() => {});
  });
});
