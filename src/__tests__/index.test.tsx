import type { ReactTestRenderer } from 'react-test-renderer';
import type { Draft, DraftOptions } from '../types';

type Form = { name: string; idPhoto: null };
type Photo = { id: string; field: string; uri: string };
type Saved = { values: string; version: number; photos: Photo[] };

const photo: Photo = { id: 'p1', field: 'idPhoto', uri: 'file:///p1.jpg' };

// Stands in for the phone's storage. It outlives the "app", like the real one.
let mockDisk: Map<string, Saved>;
let mockCalls: string[];
let mockCamera: () => Promise<Photo | null>;
let mockSaveFails: boolean;

const mockNative = {
  save: async (key: string, values: string, version: number) => {
    if (mockSaveFails) {
      throw Object.assign(new Error('disk full'), { code: 'storage-failed' });
    }
    mockCalls.push(`save ${values}`);
    const photos = mockDisk.get(key)?.photos ?? [];
    mockDisk.set(key, { values, version, photos });
  },
  load: async (key: string, version: number) => {
    const saved = mockDisk.get(key);
    if (saved && saved.version !== version) mockDisk.delete(key);
    return saved?.version === version ? { ...saved } : null;
  },
  waitingPhotos: async (key: string) => mockDisk.get(key)?.photos ?? [],
  list: async () => [{ key: 'kyc', updatedAt: 1, hasRescuedPhoto: false }],
  openPhoto: async (_key: string, _field: string, source: string) => {
    mockCalls.push(`open ${source}`);
    return mockCamera();
  },
  confirmPhotos: async (key: string, ids: string[]) => {
    mockCalls.push(`confirm ${ids}`);
    const saved = mockDisk.get(key);
    if (saved) saved.photos = saved.photos.filter((p) => !ids.includes(p.id));
  },
  deletePhotos: async (_key: string, uris: string[]) => {
    mockCalls.push(`delete ${uris}`);
  },
  clear: async (key: string) => {
    mockCalls.push('clear');
    mockDisk.delete(key);
  },
  clearAll: async () => mockDisk.clear(),
};

jest.mock('../NativeDraftRescue', () => ({
  __esModule: true,
  default: mockNative,
}));

/** A fresh JS world. Calling it again is the same as Android killing and restarting the app. */
function startApp(os = 'android') {
  jest.resetModules();
  const React = require('react');
  const { act, create } = require('react-test-renderer');
  const ReactNative = require('react-native');
  ReactNative.Platform.OS = os;
  const appState = jest.spyOn(ReactNative.AppState, 'addEventListener');
  const lib = require('../index');
  const onAppState = appState.mock.calls[0]![1] as (state: string) => void;

  async function open(options?: DraftOptions, key = 'kyc') {
    const shown = {} as { draft: Draft<Form>; close: () => Promise<void> };
    function Screen() {
      shown.draft = lib.useDraft(key, { name: '', idPhoto: null }, options);
      return null;
    }
    let root: ReactTestRenderer;
    await act(async () => {
      root = create(React.createElement(Screen));
    });
    shown.close = () => act(async () => root.unmount());
    return shown;
  }
  return { open, act, lib, onAppState };
}

beforeEach(() => {
  jest.useFakeTimers();
  mockDisk = new Map();
  mockCalls = [];
  mockSaveFails = false;
  mockCamera = async () => null;
});

afterEach(() => jest.useRealTimers());

const onDisk = () => JSON.parse(mockDisk.get('kyc')!.values);

test('saves once after typing stops and restores after a restart', async () => {
  const app = startApp();
  const form = await app.open();
  expect(form.draft).toMatchObject({ ready: true, restored: false });
  await app.act(async () => {
    form.draft.setValues({ name: 'R' });
    jest.advanceTimersByTime(200);
    form.draft.setValues({ name: 'Ravi' });
    jest.advanceTimersByTime(299);
  });
  expect(mockCalls).toEqual([]);
  await app.act(async () => jest.advanceTimersByTime(1));
  expect(mockCalls).toEqual(['save {"name":"Ravi","idPhoto":null}']);

  const again = await startApp().open();
  expect(again.draft).toMatchObject({
    restored: true,
    values: { name: 'Ravi', idPhoto: null },
  });
});

test('saves at once when the app goes to the background', async () => {
  const app = startApp();
  const form = await app.open();
  await app.act(async () => {
    form.draft.setValues({ name: 'Ravi' });
    app.onAppState('background');
  });
  expect(onDisk().name).toBe('Ravi');
});

test('saves the form before the camera opens, and the photo before it is confirmed', async () => {
  const app = startApp();
  const form = await app.open();
  mockCamera = async () => photo;
  await app.act(async () => {
    form.draft.setValues({ name: 'Ravi' });
    await expect(form.draft.capturePhoto('idPhoto')).resolves.toBe(photo.uri);
  });
  expect(mockCalls).toEqual([
    'save {"name":"Ravi","idPhoto":null}',
    'open camera',
    `save {"name":"Ravi","idPhoto":"${photo.uri}"}`,
    'confirm p1',
  ]);
  expect(form.draft.values.idPhoto).toBe(photo.uri);
});

test('brings back text and photo when the app dies behind the camera', async () => {
  const app = startApp();
  const form = await app.open();
  mockCamera = () => new Promise(() => {});
  await app.act(async () => {
    form.draft.setValues({ name: 'Ravi' });
    form.draft.capturePhoto('idPhoto');
  });
  // The app is gone. CaptureActivity stores the photo without any JS.
  mockDisk.get('kyc')!.photos.push(photo);
  mockCalls = [];

  const again = await startApp().open();
  expect(again.draft).toMatchObject({
    restored: true,
    values: { name: 'Ravi', idPhoto: photo.uri },
  });
  expect(mockCalls).toEqual([
    `save {"name":"Ravi","idPhoto":"${photo.uri}"}`,
    'confirm p1',
  ]);
});

test('picks up a photo that is stored after the form has loaded', async () => {
  mockDisk.set('kyc', { values: '{"name":"Ravi"}', version: 1, photos: [] });
  const app = startApp();
  const form = await app.open();
  expect(form.draft.values.idPhoto).toBeNull();
  await app.act(async () => form.draft.setValues({ name: 'Ravi K' }));
  // Seen on a real phone: the form loads first, then CaptureActivity stores the photo and closes.
  mockDisk.get('kyc')!.photos.push(photo);
  await app.act(async () => app.onAppState('active'));
  expect(form.draft.values).toEqual({ name: 'Ravi K', idPhoto: photo.uri });
  expect(onDisk()).toEqual({ name: 'Ravi K', idPhoto: photo.uri });
  expect(mockDisk.get('kyc')!.photos).toEqual([]);
});

test('coming back to the front does not take a photo from a running capture', async () => {
  const app = startApp();
  const form = await app.open();
  let take!: (p: Photo) => void;
  mockCamera = () => new Promise((resolve) => (take = resolve));
  await app.act(async () => {
    form.draft.capturePhoto('idPhoto');
  });
  mockDisk.get('kyc')!.photos.push(photo);
  await app.act(async () => app.onAppState('active'));
  expect(form.draft.values.idPhoto).toBeNull();
  await app.act(async () => take(photo));
  expect(form.draft.values.idPhoto).toBe(photo.uri);
  expect(mockCalls.filter((c) => c === 'confirm p1')).toHaveLength(1);
});

test('keeps a rescued photo in the inbox when saving fails', async () => {
  mockDisk.set('kyc', { values: '{"name":"A"}', version: 1, photos: [photo] });
  mockSaveFails = true;
  const form = await startApp().open();
  expect(form.draft.values.idPhoto).toBe(photo.uri);
  expect(form.draft.error).toMatchObject({ code: 'storage-failed' });
  expect(mockDisk.get('kyc')!.photos).toEqual([photo]);
});

test('a screen rebuilt while the camera is open still gets the photo', async () => {
  const app = startApp();
  const form = await app.open();
  let take!: (p: Photo) => void;
  mockCamera = () => new Promise((resolve) => (take = resolve));
  await app.act(async () => {
    form.draft.capturePhoto('idPhoto');
  });
  await form.close();
  await app.act(async () => jest.runAllTimers());
  const rebuilt = await app.open();
  await app.act(async () => take(photo));
  expect(rebuilt.draft.values.idPhoto).toBe(photo.uri);
});

test('a cancelled photo changes nothing', async () => {
  const app = startApp();
  const form = await app.open();
  await app.act(async () => {
    await expect(form.draft.pickPhoto('idPhoto')).resolves.toBeNull();
  });
  expect(mockCalls[1]).toBe('open gallery');
  expect(form.draft.values.idPhoto).toBeNull();
});

test('deletes a replaced photo only after the new draft is saved', async () => {
  const old = 'file:///old.jpg';
  mockDisk.set('kyc', {
    values: JSON.stringify({ name: '', idPhoto: old }),
    version: 1,
    photos: [],
  });
  const app = startApp();
  const form = await app.open();
  mockCamera = async () => photo;
  await app.act(async () => {
    await form.draft.capturePhoto('idPhoto');
  });
  expect(mockCalls.slice(-3)).toEqual([
    `save {"name":"","idPhoto":"${photo.uri}"}`,
    'confirm p1',
    `delete ${old}`,
  ]);
});

test('clear deletes the draft, resets the form and cancels a waiting save', async () => {
  const app = startApp();
  const form = await app.open();
  await app.act(async () => {
    form.draft.setValues({ name: 'Ravi' });
    await form.draft.clear();
    jest.advanceTimersByTime(1000);
  });
  expect(mockDisk.size).toBe(0);
  expect(form.draft.values).toEqual({ name: '', idPhoto: null });
});

test('a photo that arrives after clear is thrown away', async () => {
  const app = startApp();
  const form = await app.open();
  let take!: (p: Photo) => void;
  mockCamera = () => new Promise((resolve) => (take = resolve));
  await app.act(async () => {
    const result = form.draft.capturePhoto('idPhoto');
    await Promise.resolve();
    await form.draft.clear();
    await jest.advanceTimersByTimeAsync(0);
    take(photo);
    await expect(result).resolves.toBeNull();
  });
  expect(form.draft.values.idPhoto).toBeNull();
  expect(mockCalls).toContain(`delete ${photo.uri}`);
});

test('ignores a draft from another form version', async () => {
  mockDisk.set('kyc', { values: '{"name":"Old"}', version: 1, photos: [] });
  const form = await startApp().open({ version: 2 });
  expect(form.draft).toMatchObject({ restored: false, values: { name: '' } });
});

test('a damaged draft still gives a usable form', async () => {
  mockDisk.set('kyc', { values: '{"name":', version: 1, photos: [] });
  const form = await startApp().open();
  expect(form.draft.ready).toBe(true);
  expect(form.draft.error).toMatchObject({ code: 'storage-failed' });
});

test('reports a failed save and recovers with the next one', async () => {
  const app = startApp();
  const form = await app.open();
  mockSaveFails = true;
  await app.act(async () => {
    form.draft.setValues({ name: 'Ravi' });
    await expect(form.draft.flush()).rejects.toMatchObject({
      name: 'DraftRescueError',
      code: 'storage-failed',
    });
  });
  expect(form.draft.error?.message).toBe('disk full');
  mockSaveFails = false;
  await app.act(() => form.draft.flush());
  expect(form.draft.error).toBeNull();
  expect(onDisk().name).toBe('Ravi');
});

test('saves the last change when the screen closes', async () => {
  const app = startApp();
  const form = await app.open();
  await app.act(async () => form.draft.setValues({ name: 'Ravi' }));
  await form.close();
  await app.act(async () => jest.advanceTimersByTime(0));
  expect(onDisk().name).toBe('Ravi');
});

test('clearAll empties the disk and open forms', async () => {
  const app = startApp();
  const form = await app.open();
  await app.act(async () => {
    form.draft.setValues({ name: 'Ravi' });
    await form.draft.flush();
    await app.lib.DraftRescue.clearAll();
  });
  expect(mockDisk.size).toBe(0);
  expect(form.draft.values.name).toBe('');
});

test('keeps a photo that the form moved into a list', async () => {
  const app = startApp();
  const form = await app.open();
  mockCamera = async () => photo;
  await app.act(async () => {
    await form.draft.capturePhoto('idPhoto');
    form.draft.setValues({ idPhoto: null, photos: [photo.uri] } as object);
    await form.draft.flush();
  });
  expect(mockCalls).not.toContain(`delete ${photo.uri}`);
});

test('reports values that cannot be saved, and recovers', async () => {
  const app = startApp();
  const form = await app.open();
  const loop: Record<string, unknown> = {};
  loop.self = loop;
  await app.act(async () => {
    form.draft.setValues({ name: loop } as object);
    jest.advanceTimersByTime(300);
  });
  expect(form.draft.error).toMatchObject({ name: 'DraftRescueError' });
  await app.act(async () => {
    form.draft.setValues({ name: 'Ravi' });
    jest.advanceTimersByTime(300);
  });
  expect(form.draft.error).toBeNull();
  expect(onDisk().name).toBe('Ravi');
});

test('a change from a closed screen reaches the screen that is open now', async () => {
  const app = startApp();
  const first = await app.open();
  const late = first.draft;
  await first.close();
  await app.act(async () => jest.runAllTimers());
  const second = await app.open();
  await app.act(async () => late.setValues({ name: 'late' }));
  expect(second.draft.values.name).toBe('late');
});

test('a change after the last screen closed is saved, and restored later', async () => {
  const app = startApp();
  const first = await app.open();
  const late = first.draft;
  await first.close();
  await app.act(async () => jest.runAllTimers());
  await app.act(async () => {
    late.setValues({ name: 'late' });
    await jest.runAllTimersAsync();
  });
  expect(onDisk().name).toBe('late');
  const second = await app.open();
  expect(second.draft).toMatchObject({
    restored: true,
    values: { name: 'late' },
  });
});

test('works in memory on iOS, without photos', async () => {
  const app = startApp('ios');
  const form = await app.open();
  await app.act(async () => {
    form.draft.setValues({ name: 'Ravi' });
    await expect(form.draft.capturePhoto('idPhoto')).rejects.toMatchObject({
      code: 'unsupported',
    });
  });
  expect(form.draft.values.name).toBe('Ravi');
  await expect(app.lib.DraftRescue.listDrafts()).resolves.toEqual([]);
  expect(mockCalls).toEqual([]);
});

test('rejects an empty key', () => {
  const { lib } = startApp();
  return expect(lib.DraftRescue.deleteDraft(' ')).rejects.toThrow('key');
});
