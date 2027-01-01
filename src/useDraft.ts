import { useMemo, useSyncExternalStore } from 'react';
import { getActions, getSession } from './DraftSession';
import type { Draft, DraftOptions } from './types';

/**
 * Form state that survives Android killing the app. Use one key per form, and put the user id in it
 * when people share a phone. `initial` and `options` are read once per key.
 */
export function useDraft<T extends object>(
  key: string,
  initial: T,
  options?: DraftOptions
): Draft<T> {
  const session = getSession(key, initial, options);
  const state = useSyncExternalStore(
    session.subscribe,
    session.getState,
    session.getState
  );
  const actions = useMemo(() => getActions(session), [session]);
  return useMemo(() => ({ ...state, ...actions }), [state, actions]);
}
