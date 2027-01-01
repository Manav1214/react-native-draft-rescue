import { Platform } from 'react-native';
import NativeDraftRescue, { type Spec } from './NativeDraftRescue';
import { DraftRescueError, type DraftErrorCode } from './types';

/** `null` on platforms without native support, where drafts live in memory only. */
export function getNative(): Spec | null {
  if (Platform.OS !== 'android') return null;
  if (!NativeDraftRescue) {
    throw new DraftRescueError(
      'not-linked',
      'react-native-draft-rescue is not in this build. Rebuild the Android app. Expo Go is not supported.'
    );
  }
  return NativeDraftRescue;
}

export function toError(reason: unknown): DraftRescueError {
  if (reason instanceof DraftRescueError) return reason;
  const { code, message } = (reason ?? {}) as {
    code?: string;
    message?: string;
  };
  return new DraftRescueError(
    (code as DraftErrorCode) ?? 'storage-failed',
    message ?? String(reason)
  );
}

export function checkKey(key: string): string {
  if (typeof key !== 'string' || !key.trim()) {
    throw new TypeError('A draft key must be a non-empty string');
  }
  return key;
}
