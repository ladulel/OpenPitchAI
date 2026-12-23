import { useEffect, useReducer } from 'preact/hooks';
import { sync, type SyncStatus } from '../sync/engine';

/** Re-renders on any sync engine change; returns the current status. */
export function useSync(): SyncStatus {
  const [, bump] = useReducer((x: number) => x + 1, 0);
  useEffect(() => sync.subscribe(() => bump(0)), []);
  return sync.status;
}

/**
 * Poll fast (about every 1.75 s on a relay in poll mode) only while [active]: a join or approve screen that is open and
 * waiting. [until] (epoch ms) ends the wait at the PIN or approval deadline; the default is the 5-minute approval window.
 */
export function useFastPoll(active: boolean, until?: number) {
  useEffect(() => {
    if (!active) return;
    return sync.holdFast(until ? Math.max(1000, until - Date.now()) : undefined);
  }, [active, until]);
}

export function statusText(s: SyncStatus) {
  if (s.state === 'off') return 'Not syncing';
  if (s.state === 'offline') return s.pending ? `Offline · ${s.pending} change${s.pending === 1 ? '' : 's'} waiting` : 'Offline · changes wait here';
  if (s.state === 'connecting') return s.pending ? `Connecting · ${s.pending} waiting` : 'Connecting…';
  return s.pending ? `Syncing ${s.pending}…` : 'Up to date';
}
