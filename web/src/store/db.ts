// Minimal promise wrapper over IndexedDB (no library). Works in browsers and, in tests, with fake-indexeddb.

const DB_NAME = 'openpitchai';
const DB_VERSION = 1;

export const STORES = {
  /** Personal library: { id, kind, data (Session | Exercise without sync fields), updatedAt, createdAt } */
  library: 'library',
  /** Key-value settings: { key, value } */
  prefs: 'prefs',
  /** Sync spaces this device belongs to: { sid, ...credentials, cursor } */
  spaces: 'spaces',
  /** Decrypted copies of space items for offline use: { key: `${sid}/${id}`, sid, id, ... } */
  spaceItems: 'spaceItems',
  /** Offline queue: { key: `${sid}/${id}`, sid, id, op, ... } */
  outbox: 'outbox',
} as const;

let dbp: Promise<IDBDatabase> | null = null;
let dbName = DB_NAME;

/** Tests use a separate database per run. */
export function useDatabase(name: string) { dbName = name; dbp = null; }

export function openDb(): Promise<IDBDatabase> {
  if (dbp) return dbp;
  dbp = new Promise((resolve, reject) => {
    const req = indexedDB.open(dbName, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORES.library)) db.createObjectStore(STORES.library, { keyPath: 'id' });
      if (!db.objectStoreNames.contains(STORES.prefs)) db.createObjectStore(STORES.prefs, { keyPath: 'key' });
      if (!db.objectStoreNames.contains(STORES.spaces)) db.createObjectStore(STORES.spaces, { keyPath: 'sid' });
      if (!db.objectStoreNames.contains(STORES.spaceItems)) {
        const s = db.createObjectStore(STORES.spaceItems, { keyPath: 'key' });
        s.createIndex('sid', 'sid');
      }
      if (!db.objectStoreNames.contains(STORES.outbox)) {
        const s = db.createObjectStore(STORES.outbox, { keyPath: 'key' });
        s.createIndex('sid', 'sid');
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
    req.onblocked = () => reject(new Error('Database blocked by another tab'));
  });
  return dbp;
}

const done = <T>(req: IDBRequest<T>) => new Promise<T>((res, rej) => { req.onsuccess = () => res(req.result); req.onerror = () => rej(req.error); });

async function store(name: string, mode: IDBTransactionMode) {
  const db = await openDb();
  return db.transaction(name, mode).objectStore(name);
}

export async function get<T>(name: string, key: IDBValidKey): Promise<T | undefined> { return done((await store(name, 'readonly')).get(key)) as Promise<T | undefined>; }
export async function getAll<T>(name: string): Promise<T[]> { return done((await store(name, 'readonly')).getAll()) as Promise<T[]>; }
export async function getAllBy<T>(name: string, index: string, value: IDBValidKey): Promise<T[]> {
  return done((await store(name, 'readonly')).index(index).getAll(value)) as Promise<T[]>;
}
export async function put<T>(name: string, value: T): Promise<void> { await done((await store(name, 'readwrite')).put(value)); }
export async function del(name: string, key: IDBValidKey): Promise<void> { await done((await store(name, 'readwrite')).delete(key)); }

export async function delWhere(name: string, index: string, value: IDBValidKey): Promise<void> {
  const db = await openDb();
  const tx = db.transaction(name, 'readwrite');
  const idx = tx.objectStore(name).index(index);
  await new Promise<void>((resolve, reject) => {
    const req = idx.openCursor(IDBKeyRange.only(value));
    req.onsuccess = () => { const c = req.result; if (c) { c.delete(); c.continue(); } else resolve(); };
    req.onerror = () => reject(req.error);
  });
}

export async function getPref<T>(key: string, fallback: T): Promise<T> {
  try { const row = await get<{ key: string; value: T }>(STORES.prefs, key); return row ? row.value : fallback; } catch { return fallback; }
}
export async function setPref<T>(key: string, value: T) { await put(STORES.prefs, { key, value }); }

/** Ask the browser to keep our data (Safari and Chrome may evict otherwise). Returns whether storage is persistent. */
export async function requestPersistence(): Promise<boolean> {
  try {
    if (!navigator.storage?.persist) return false;
    if (await navigator.storage.persisted()) return true;
    return await navigator.storage.persist();
  } catch { return false; }
}
