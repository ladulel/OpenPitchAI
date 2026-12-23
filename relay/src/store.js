'use strict';
/**
 * File store. No database, no native modules: one directory per space holding space.json (members, keys
 * metadata, item index) and one file per item envelope. Every write is tmp-file + rename, and every
 * mutation runs under a lock file so several Passenger processes can share the data directory safely.
 * Reads are cached in memory and reloaded when the file's mtime changes (another process wrote it).
 */
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { HttpError } = require('./util');

const sleeper = new Int32Array(new SharedArrayBuffer(4));
const sleepSync = (ms) => Atomics.wait(sleeper, 0, 0, ms);

class Store {
  constructor(dataDir) {
    this.dir = dataDir;
    this.spacesDir = path.join(dataDir, 'spaces');
    this.ticketsDir = path.join(dataDir, 'tickets');
    fs.mkdirSync(this.spacesDir, { recursive: true });
    fs.mkdirSync(this.ticketsDir, { recursive: true });
    this.cache = new Map(); // sid -> { space, mtimeMs, size, ino }
    this.items = new Map(); // `${sid}/${iid}` -> { hash, env, bytes } (LRU by insertion order)
    this.itemBytes = 0;
    this.itemCacheMax = 32 * 1024 * 1024;
    this.pinsCache = null;
    this.spaceCount = null;
  }

  // ---- low level ----

  writeAtomic(file, text) {
    const tmp = `${file}.${process.pid}.${crypto.randomBytes(4).toString('hex')}.tmp`;
    fs.writeFileSync(tmp, text);
    for (let i = 0; ; i++) {
      try { fs.renameSync(tmp, file); return; } catch (e) {
        if ((e.code === 'EPERM' || e.code === 'EACCES' || e.code === 'EBUSY') && i < 20) { sleepSync(10); continue; }
        try { fs.unlinkSync(tmp); } catch { /* ignore */ }
        throw e;
      }
    }
  }

  /** Runs fn while holding an exclusive lock file. Stale locks (crashed process) are broken after 10 s. */
  withLock(lockPath, fn) {
    const deadline = Date.now() + 3000;
    let fd = null;
    while (fd === null) {
      try {
        fd = fs.openSync(lockPath, 'wx');
      } catch (e) {
        if (e.code === 'ENOENT') { fs.mkdirSync(path.dirname(lockPath), { recursive: true }); continue; }
        if (e.code !== 'EEXIST' && e.code !== 'EPERM') throw e;
        try {
          const st = fs.statSync(lockPath);
          if (Date.now() - st.mtimeMs > 10000) { fs.unlinkSync(lockPath); continue; }
        } catch { /* vanished: retry */ }
        if (Date.now() > deadline) throw new HttpError(503, 'busy', 'Storage is busy, try again');
        sleepSync(4);
      }
    }
    try {
      fs.writeSync(fd, String(process.pid));
      return fn();
    } finally {
      try { fs.closeSync(fd); } catch { /* ignore */ }
      try { fs.unlinkSync(lockPath); } catch { /* ignore */ }
    }
  }

  // ---- spaces ----

  spaceDir(sid) { return path.join(this.spacesDir, sid); }
  spaceFile(sid) { return path.join(this.spaceDir(sid), 'space.json'); }
  itemFile(sid, iid) { return path.join(this.spaceDir(sid), 'items', `${iid}.json`); }

  /** Current space (or null). Cached; reloaded when another process changed the file. */
  getSpace(sid) {
    const file = this.spaceFile(sid);
    let st;
    try { st = fs.statSync(file); } catch { this.cache.delete(sid); return null; }
    const c = this.cache.get(sid);
    // Every write is a rename of a fresh file, so mtime + size + inode change whenever any process writes.
    if (c && c.mtimeMs === st.mtimeMs && c.size === st.size && c.ino === st.ino) return c.space;
    let space;
    try { space = JSON.parse(fs.readFileSync(file, 'utf8')); } catch { return c ? c.space : null; }
    this.cache.set(sid, { space, mtimeMs: st.mtimeMs, size: st.size, ino: st.ino });
    return space;
  }

  spaceStamp(sid) {
    try { const st = fs.statSync(this.spaceFile(sid)); return `${st.mtimeMs}:${st.size}`; } catch { return null; }
  }

  /** Exclusive read-modify-write of a space. fn(space) mutates and returns a result; throw to abort. */
  mutateSpace(sid, fn) {
    return this.withLock(path.join(this.spaceDir(sid), '.lock'), () => {
      // Inside the lock the cached copy is current unless the file changed (checked by getSpace). Work on a copy so
      // a failed mutation never leaves a half-changed cached space.
      const cur = this.getSpace(sid);
      const space = cur && JSON.parse(JSON.stringify(cur));
      if (!space) throw new HttpError(404, 'not_found', 'No such space');
      const result = fn(space);
      this.saveSpace(space);
      return result;
    });
  }

  saveSpace(space) {
    const file = this.spaceFile(space.id);
    this.writeAtomic(file, JSON.stringify(space, (k, v) => (k === '_pending' ? undefined : v)));
    const st = fs.statSync(file);
    this.cache.set(space.id, { space, mtimeMs: st.mtimeMs, size: st.size, ino: st.ino });
  }

  /** Creates the directory and first space.json; beforeSave runs inside the lock (e.g. to write item files). */
  createSpace(space, beforeSave) {
    const dir = this.spaceDir(space.id);
    try { fs.mkdirSync(dir); } catch (e) {
      if (e.code === 'EEXIST') throw new HttpError(409, 'exists', 'Space already exists');
      throw e;
    }
    fs.mkdirSync(path.join(dir, 'items'));
    this.withLock(path.join(dir, '.lock'), () => { if (beforeSave) beforeSave(); this.saveSpace(space); });
    if (this.spaceCount !== null) this.spaceCount++;
  }

  deleteSpace(sid) {
    this.cache.delete(sid);
    for (const k of [...this.items.keys()]) if (k.startsWith(`${sid}/`)) this.dropItemCache(k);
    try { fs.rmSync(this.spaceDir(sid), { recursive: true, force: true }); } catch { /* ignore */ }
    this.spaceCount = null;
  }

  listSpaceIds() {
    try { return fs.readdirSync(this.spacesDir).filter((n) => /^[A-Za-z0-9_-]{22}$/.test(n)); } catch { return []; }
  }

  countSpaces() {
    if (this.spaceCount === null) this.spaceCount = this.listSpaceIds().length;
    return this.spaceCount;
  }

  /**
   * Sealed item {nonce, ct}. When [hash] (the index's ctHash) is given, a cached copy with the same hash is used, so a
   * push to many subscribers reads the file once.
   */
  readItem(sid, iid, hash) {
    const key = `${sid}/${iid}`;
    const c = this.items.get(key);
    if (c && hash && c.hash === hash) { this.items.delete(key); this.items.set(key, c); return c.env; }
    let env;
    try { env = JSON.parse(fs.readFileSync(this.itemFile(sid, iid), 'utf8')); } catch { return null; }
    if (hash) this.cacheItem(key, hash, env);
    return env;
  }

  cacheItem(key, hash, env) {
    this.dropItemCache(key);
    const bytes = (env.ct ? env.ct.length : 0) + 64;
    if (bytes > this.itemCacheMax / 8) return;
    this.items.set(key, { hash, env, bytes });
    this.itemBytes += bytes;
    for (const [k] of this.items) { if (this.itemBytes <= this.itemCacheMax) break; this.dropItemCache(k); }
  }

  dropItemCache(key) {
    const c = this.items.get(key);
    if (c) { this.itemBytes -= c.bytes; this.items.delete(key); }
  }

  writeItem(sid, iid, env, hash) {
    this.writeAtomic(this.itemFile(sid, iid), JSON.stringify(env));
    if (hash) this.cacheItem(`${sid}/${iid}`, hash, env); else this.dropItemCache(`${sid}/${iid}`);
  }

  deleteItemFile(sid, iid) { this.dropItemCache(`${sid}/${iid}`); try { fs.unlinkSync(this.itemFile(sid, iid)); } catch { /* ignore */ } }

  // ---- PIN invites (one small global file, so a PIN is unique across all spaces) ----

  pinsFile() { return path.join(this.dir, 'pins.json'); }

  readPins() {
    try { return JSON.parse(fs.readFileSync(this.pinsFile(), 'utf8')); } catch { return { byPin: {} }; }
  }

  mutatePins(fn) {
    return this.withLock(path.join(this.dir, 'pins.lock'), () => {
      const pins = this.readPins();
      const now = Date.now();
      for (const [pin, p] of Object.entries(pins.byPin)) if ((p.dropAt || p.expiresAt) < now) delete pins.byPin[pin];
      const result = fn(pins, now);
      this.writeAtomic(this.pinsFile(), JSON.stringify(pins));
      return result;
    });
  }

  // ---- stream tickets (files, so a ticket made in one Passenger process works in another) ----

  putTicket(ticket, data) { this.writeAtomic(path.join(this.ticketsDir, `${ticket}.json`), JSON.stringify(data)); }

  takeTicket(ticket) {
    if (!/^[A-Za-z0-9_-]{22,64}$/.test(ticket || '')) return null;
    const file = path.join(this.ticketsDir, `${ticket}.json`);
    let data = null;
    try { data = JSON.parse(fs.readFileSync(file, 'utf8')); fs.unlinkSync(file); } catch { return null; }
    return data;
  }

  sweepTickets(maxAgeMs) {
    const now = Date.now();
    for (const n of fs.readdirSync(this.ticketsDir)) {
      const f = path.join(this.ticketsDir, n);
      try { if (now - fs.statSync(f).mtimeMs > maxAgeMs) fs.unlinkSync(f); } catch { /* ignore */ }
    }
  }

  writable() {
    try {
      const f = path.join(this.dir, '.probe');
      fs.writeFileSync(f, String(Date.now()));
      fs.unlinkSync(f);
      return true;
    } catch { return false; }
  }
}

module.exports = { Store };
