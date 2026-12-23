// Personal library ("everything saves on this device") on IndexedDB, with change notifications.
import type { Exercise, Session } from '../model/types';
import { isoNow, newId } from '../model/ids';
import { STORES, del, get, getAll, put } from './db';
import { isSampleId } from '../help/samples';

export type Kind = 'session' | 'exercise';
export interface LibraryRecord {
  id: string;
  kind: Kind;
  data: Session | Exercise;
  createdAt: string;
  updatedAt: string;
  /** Set when this item mirrors a team item the coach shared: sid -> team item id. */
  shared?: Record<string, string>;
}

type Listener = (r: LibraryRecord | null, id: string) => void;
const listeners = new Set<Listener>();
export const onLibraryChange = (fn: Listener) => { listeners.add(fn); return () => { listeners.delete(fn); }; };
const emit = (r: LibraryRecord | null, id: string) => listeners.forEach((l) => l(r, id));

/** Sync fields live on the record, not in the stored data (files stay readable by today's Android app). */
export function stripSync<T extends Session | Exercise>(x: T): T {
  const { updatedAt: _u, authorId: _a, ...rest } = x as any;
  if ('exercises' in rest) rest.exercises = (rest.exercises as Exercise[]).map((e) => stripSync(e));
  return rest as T;
}

export async function listLibrary(): Promise<LibraryRecord[]> {
  const all = await getAll<LibraryRecord>(STORES.library);
  return all.sort((a, b) => (a.updatedAt < b.updatedAt ? 1 : -1));
}
export const getRecord = (id: string) => get<LibraryRecord>(STORES.library, id);

export interface SaveOptions { updatedAt?: string; silent?: boolean; origin?: 'local' | 'sync' }

/** Thrown when something tries to save a "Try it" sample: samples live in memory and never reach IndexedDB or the sync outbox. */
export class SampleNotSavedError extends Error {
  constructor(id: string) { super(`"${id}" is a sample from the guide and is never saved. Use Keep a copy.`); this.name = 'SampleNotSavedError'; }
}
const isSample = (data: Session | Exercise) => isSampleId(data.id) || ('exercises' in data && data.exercises.some((e) => isSampleId(e.id)));

export async function saveRecord(kind: Kind, data: Session | Exercise, opts: SaveOptions = {}): Promise<LibraryRecord> {
  // Second guard (the sandbox never calls this): a sample can never be written, so it can never be synced either.
  if (isSample(data)) throw new SampleNotSavedError(data.id);
  const prev = await getRecord(data.id);
  const now = opts.updatedAt ?? isoNow();
  const rec: LibraryRecord = { id: data.id, kind, data: stripSync(data), createdAt: prev?.createdAt ?? now, updatedAt: now, shared: prev?.shared };
  await put(STORES.library, rec);
  if (!opts.silent) emit(rec, rec.id);
  if (opts.origin !== 'sync') localSaveHooks.forEach((h) => h(rec));
  return rec;
}

export async function setShared(id: string, sid: string, itemId: string | null) {
  const rec = await getRecord(id);
  if (!rec) return;
  const shared = { ...(rec.shared ?? {}) };
  if (itemId) shared[sid] = itemId; else delete shared[sid];
  await put(STORES.library, { ...rec, shared });
  emit({ ...rec, shared }, id);
}

export async function deleteRecord(id: string, origin: 'local' | 'sync' = 'local') {
  const rec = await getRecord(id);
  await del(STORES.library, id);
  emit(null, id);
  if (origin !== 'sync' && rec) localDeleteHooks.forEach((h) => h(rec));
}

/** Sync hooks: pair spaces mirror every local change. */
type Hook = (r: LibraryRecord) => void;
const localSaveHooks = new Set<Hook>();
const localDeleteHooks = new Set<Hook>();
export const onLocalSave = (h: Hook) => { localSaveHooks.add(h); return () => { localSaveHooks.delete(h); }; };
export const onLocalDelete = (h: Hook) => { localDeleteHooks.add(h); return () => { localDeleteHooks.delete(h); }; };

/** Fresh copy with new ids (sessions renumber their exercises too). */
export function cloneWithNewIds<T extends Session | Exercise>(x: T, kind: Kind, titleSuffix = ''): T {
  const base = stripSync(x);
  if (kind === 'exercise') {
    const e = base as Exercise;
    return { ...e, id: newId('ex'), title: e.title ? e.title + titleSuffix : e.title } as T;
  }
  const s = base as Session;
  return { ...s, id: newId('s'), title: s.title ? s.title + titleSuffix : s.title, exercises: s.exercises.map((e) => ({ ...e, id: newId('ex') })) } as T;
}
