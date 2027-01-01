import { findSession, resetSessions } from './DraftSession';
import { checkKey, getNative, toError } from './native';
import type { DraftInfo } from './types';

export const DraftRescue = {
  /** Unfinished drafts, newest first. Use it to offer "Continue your form?" after a restart. */
  async listDrafts(): Promise<DraftInfo[]> {
    try {
      return ((await getNative()?.list()) ?? []) as DraftInfo[];
    } catch (reason) {
      throw toError(reason);
    }
  },

  /** Deletes one draft and its photos. */
  async deleteDraft(key: string): Promise<void> {
    checkKey(key);
    try {
      await (findSession(key)?.clear() ?? getNative()?.clear(key));
    } catch (reason) {
      throw toError(reason);
    }
  },

  /** Deletes every draft and photo. Call it on logout. */
  async clearAll(): Promise<void> {
    try {
      resetSessions();
      await getNative()?.clearAll();
    } catch (reason) {
      throw toError(reason);
    }
  },
};
