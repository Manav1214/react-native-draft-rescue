/** A field that starts as `null` may later hold a photo URI. */
export type DraftValues<T> = {
  [K in keyof T]: [T[K]] extends [null] ? string | null : T[K];
};

/** Names of the fields that can hold a photo: `null` or `string | null` at the start. */
export type PhotoField<T> = {
  [K in keyof T]-?: null extends T[K]
    ? [T[K]] extends [string | null]
      ? K
      : never
    : never;
}[keyof T] &
  string;

export interface DraftOptions {
  /** Wait this long after the last change before saving. Default 300. */
  debounceMs?: number;
  /** Forget the draft this long after the last change. Default 7 days. */
  expiresAfterMs?: number;
  /** Raise this when the form fields change. Drafts from other versions are deleted. Default 1. */
  version?: number;
}

export interface DraftState<T> {
  /** False until the saved draft has been looked up. */
  ready: boolean;
  /** True when the form was filled from a saved draft. */
  restored: boolean;
  values: DraftValues<T>;
  /** Why the last automatic save or load failed, or `null`. */
  error: DraftRescueError | null;
}

export interface Draft<T> extends DraftState<T> {
  /** Changes some fields. The draft is saved shortly after. */
  setValues(changes: Partial<DraftValues<T>>): void;
  /** Opens the camera. Resolves with the photo URI, or `null` when cancelled. */
  capturePhoto(field: PhotoField<T>): Promise<string | null>;
  /** Opens the gallery. Resolves with the photo URI, or `null` when cancelled. */
  pickPhoto(field: PhotoField<T>): Promise<string | null>;
  /** Saves now instead of waiting for `debounceMs`. */
  flush(): Promise<void>;
  /** Deletes the draft and its photos, and resets the form. Call it after a successful submit. */
  clear(): Promise<void>;
}

export interface DraftInfo {
  key: string;
  updatedAt: number;
  /** A photo came back after the app was killed and the form has not seen it yet. */
  hasRescuedPhoto: boolean;
}

export type DraftErrorCode =
  | 'unsupported'
  | 'not-linked'
  | 'permission-denied'
  | 'no-app'
  | 'photo-failed'
  | 'busy'
  | 'not-visible'
  | 'storage-failed';

export class DraftRescueError extends Error {
  readonly code: DraftErrorCode;

  constructor(code: DraftErrorCode, message: string) {
    super(message);
    this.name = 'DraftRescueError';
    this.code = code;
  }
}
