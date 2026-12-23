'use strict';
/**
 * Relay operations (docs/SYNC_PROTOCOL.md section 5-8), independent of HTTP so they can be unit tested.
 * The relay never decrypts anything: it checks member tokens against stored hashes, enforces author-only
 * writes by member ID, orders writes (last-write-wins) and keeps ciphertext.
 */
const crypto = require('crypto');
const { EventEmitter } = require('events');
const { Store } = require('./store');
const { RateLimiter } = require('./ratelimit');
const U = require('./util');

const TYPES = new Set(['item', 'profile', 'meta', 'vault']);
const EMPTY_HASH = U.sha256hex(Buffer.alloc(0));
const MAX_BATCH_ITEMS = 200;
const MAX_BATCH_BYTES = 2 * 1024 * 1024;

const bad = (msg) => new U.HttpError(400, 'bad_request', msg);
const isInt = (n, min = 0) => Number.isInteger(n) && n >= min;

class Relay {
  constructor(cfg) {
    this.cfg = cfg;
    this.store = new Store(cfg.dataDir);
    this.limiter = new RateLimiter();
    this.bus = new EventEmitter();
    this.bus.setMaxListeners(0);
    this.watched = new Map(); // sid -> { refs, stamp }
    this.started = Date.now();
    this.watchTimer = setInterval(() => this.checkWatched(), cfg.timing.watchMs);
    this.sweepTimer = setInterval(() => this.sweep(), cfg.timing.sweepMs);
    this.watchTimer.unref?.();
    this.sweepTimer.unref?.();
  }

  close() {
    clearInterval(this.watchTimer);
    clearInterval(this.sweepTimer);
  }

  // ---- notifications (in-process bus + a cheap stat() watcher for writes made by other processes) ----

  notify(sid) { this.bus.emit(`space:${sid}`); }

  watch(sid) {
    const w = this.watched.get(sid);
    if (w) w.refs++;
    else this.watched.set(sid, { refs: 1, stamp: this.store.spaceStamp(sid) });
  }

  unwatch(sid) {
    const w = this.watched.get(sid);
    if (!w) return;
    if (--w.refs <= 0) this.watched.delete(sid);
  }

  checkWatched() {
    for (const [sid, w] of this.watched) {
      const stamp = this.store.spaceStamp(sid);
      if (stamp !== w.stamp) { w.stamp = stamp; this.notify(sid); }
    }
  }

  mutate(sid, fn) {
    const r = this.store.mutateSpace(sid, fn);
    const w = this.watched.get(sid);
    if (w) w.stamp = this.store.spaceStamp(sid);
    this.notify(sid);
    return r;
  }

  // ---- rate limits ----

  rate(name, key, cost = 1) {
    const wait = this.limiter.take(name, this.cfg.rates[name], key, cost);
    if (wait > 0) throw new U.HttpError(429, 'rate_limited', 'Too many requests', { retryAfter: Math.ceil(wait / 1000) });
  }

  // ---- auth ----

  /** Member authenticated by (memberId, b64u token), or throws 401. */
  member(space, mid, tok) {
    if (!space) throw new U.HttpError(404, 'not_found', 'No such space');
    if (space.removed && space.removed[mid]) throw new U.HttpError(401, 'removed', 'You were removed from this space');
    const m = space.members[mid];
    const h = U.secretHash(tok);
    if (!m || !h || !U.hexEq(m.tokenHash, h)) throw new U.HttpError(401, 'unauthorized', 'Unknown member or wrong token');
    return m;
  }

  parseBearer(header) {
    const m = /^Bearer ([A-Za-z0-9_-]{22})\.([A-Za-z0-9_-]{43})$/.exec(header || '');
    if (!m) throw new U.HttpError(401, 'unauthorized', 'Missing or malformed Authorization header');
    return { mid: m[1], tok: m[2] };
  }

  auth(sid, header) {
    const { mid, tok } = this.parseBearer(header);
    const space = this.store.getSpace(sid);
    const m = this.member(space, mid, tok);
    return { space, mid, m };
  }

  // ---- validation helpers ----

  checkSealed(body, maxBytes) {
    if (!U.isB64u(body.nonce, 12)) throw bad('nonce must be 12 bytes base64url');
    const ct = U.b64uDecode(body.ct);
    if (!ct || U.b64u(ct) !== body.ct || ct.length < 16) throw bad('ct must be base64url ciphertext with tag');
    if (ct.length > maxBytes + 16) throw new U.HttpError(413, 'too_large', `Item over ${maxBytes} bytes`);
    return ct;
  }

  checkTime(iso) {
    if (!U.isIso(iso)) throw bad('updatedAt must be ISO-8601 UTC with milliseconds');
    if (Date.parse(iso) - Date.now() > this.cfg.limits.clockSkewMs) {
      throw new U.HttpError(409, 'clock_skew', 'updatedAt is too far in the future', { serverTime: U.nowIso() });
    }
  }

  // ---- spaces ----

  createSpace(body, ip) {
    this.rate('create', ip);
    const { kind, spaceId, memberId, tokenHash, inviteHash } = body || {};
    if (kind !== 'team' && kind !== 'pair') throw bad('kind must be team or pair');
    if (!U.isId(spaceId) || !U.isId(memberId)) throw bad('spaceId and memberId must be 16 bytes base64url');
    if (!U.isHex64(tokenHash) || !U.isHex64(inviteHash)) throw bad('tokenHash and inviteHash must be SHA-256 hex');
    if (this.store.countSpaces() >= this.cfg.limits.spaces) throw new U.HttpError(507, 'full', 'This relay is full');
    const now = U.nowIso();
    const space = {
      v: 1, id: spaceId, kind, createdAt: now, lastActive: Date.now(), epoch: 1, rev: 1, seq: 0,
      admin: kind === 'team' ? memberId : null,
      members: { [memberId]: { role: kind === 'team' ? 'admin' : 'member', tokenHash, joinedAt: now, keyEpoch: 1 } },
      removed: {}, inviteHash, ladder: {}, wraps: {}, needsRotation: false, items: {}, bytes: 0, tombHorizon: 0,
    };
    if (body.profile) this.applyWrite(space, `p_${memberId}`, memberId, body.profile, { joining: true });
    this.store.createSpace(space, () => this.flushPending(space));
    return this.info(space, memberId);
  }

  join(sid, body, ip) {
    this.rate('join', ip);
    const { invite, memberId, tokenHash } = body || {};
    const joinEpoch = body && body.epoch;
    if (!U.isB64u(invite, 16)) throw bad('invite must be 16 bytes base64url');
    if (!U.isId(memberId) || !U.isHex64(tokenHash)) throw bad('memberId or tokenHash malformed');
    if (!body.profile) throw bad('profile is required');
    const space = this.mutate(sid, (s) => {
      if (!U.hexEq(s.inviteHash, U.secretHash(invite))) throw new U.HttpError(403, 'bad_invite', 'This invite is no longer valid');
      if (s.members[memberId] || s.removed[memberId]) throw new U.HttpError(409, 'exists', 'Member ID already used');
      const cap = s.kind === 'team' ? this.cfg.limits.teamMembers : this.cfg.limits.pairDevices;
      if (Object.keys(s.members).length >= cap) throw new U.HttpError(507, 'full', 'This space is full');
      const keyEpoch = isInt(joinEpoch, 1) && joinEpoch <= s.epoch ? joinEpoch : 1;
      s.members[memberId] = { role: 'member', tokenHash, joinedAt: U.nowIso(), keyEpoch };
      this.applyWrite(s, `p_${memberId}`, memberId, body.profile, { joining: true });
      this.flushPending(s);
      s.rev++;
      s.lastActive = Date.now();
      return s;
    });
    return this.info(space, memberId);
  }

  info(space, mid) {
    const members = Object.entries(space.members).map(([id, m]) => ({ id, role: m.role, joinedAt: m.joinedAt }));
    const wrap = space.wraps[mid];
    const pendingClaims = [];
    const pins = this.store.readPins();
    const now = Date.now();
    for (const p of Object.values(pins.byPin)) {
      if (p.sid === space.id && p.createdBy === mid && p.claimed && !p.answer && p.expiresAt > now) {
        pendingClaims.push({ inviteId: p.inviteId, eph: p.claimEph, claimedAt: U.nowIso(p.claimedAt), expiresAt: U.nowIso(p.expiresAt), intro: p.intro || null });
      }
    }
    return {
      id: space.id, kind: space.kind, epoch: space.epoch, rev: space.rev, seq: space.seq, admin: space.admin,
      members,
      ladder: Object.entries(space.ladder).map(([e, l]) => ({ epoch: Number(e), nonce: l.nonce, ct: l.ct })),
      wraps: wrap ? [{ memberId: mid, ...wrap }] : [],
      needsKey: Object.entries(space.members).filter(([, m]) => m.keyEpoch < space.epoch).map(([id]) => id),
      needsRotation: !!space.needsRotation,
      pendingClaims,
      createdAt: space.createdAt,
      serverTime: U.nowIso(),
    };
  }

  // ---- items ----

  envelope(space, iid, entry, withCt = true) {
    const env = { id: iid, type: entry.type, author: entry.author, epoch: entry.epoch, updatedAt: entry.updatedAt, seq: entry.seq };
    if (entry.deleted) return { ...env, deleted: true, deletedBy: entry.deletedBy };
    env.size = entry.size;
    if (withCt) {
      const stored = this.store.readItem(space.id, iid, entry.ctHash);
      if (!stored) return null;
      env.nonce = stored.nonce;
      env.ct = stored.ct;
    }
    return env;
  }

  /** Items with seq > since, oldest first, in batches. */
  changes(space, since, limit = MAX_BATCH_ITEMS) {
    let resync = false;
    if (since > 0 && since < (space.tombHorizon || 0)) { since = 0; resync = true; }
    const entries = Object.entries(space.items).filter(([, e]) => e.seq > since).sort((a, b) => a[1].seq - b[1].seq);
    const items = [];
    let bytes = 0;
    let lastSeq = since;
    for (const [iid, entry] of entries) {
      if (items.length >= Math.min(limit, MAX_BATCH_ITEMS) || (items.length > 0 && bytes + (entry.size || 0) > MAX_BATCH_BYTES)) break;
      const env = this.envelope(space, iid, entry);
      lastSeq = entry.seq;
      if (!env) continue;
      items.push(env);
      bytes += entry.size || 0;
    }
    const more = entries.length > 0 && lastSeq < entries[entries.length - 1][1].seq;
    return { seq: more ? lastSeq : space.seq, rev: space.rev, items, more, resync };
  }

  /** Validates and applies one write to an in-memory space; the item file is written by flushPending. */
  applyWrite(space, iid, mid, body, opts = {}) {
    if (!U.isItemId(iid)) throw bad('Bad item id');
    if (!body || !TYPES.has(body.type)) throw bad('type must be item, profile, meta or vault');
    const type = body.type;
    if (!isInt(body.epoch, 1)) throw bad('epoch must be an integer >= 1');
    const ct = this.checkSealed(body, this.cfg.limits.itemBytes);
    this.checkTime(body.updatedAt);
    const team = space.kind === 'team';
    const member = space.members[mid];

    // Which ids each type may use, and who may write it.
    if (type === 'profile') {
      if (iid !== `p_${mid}`) throw new U.HttpError(403, 'forbidden', 'A profile id must be p_<your member id>');
      if (body.epoch > space.epoch) throw new U.HttpError(409, 'epoch', 'Unknown epoch', { epoch: space.epoch });
    } else {
      if (body.epoch !== space.epoch) throw new U.HttpError(409, 'epoch', 'Encrypt with the current key', { epoch: space.epoch });
      if (type === 'meta') {
        if (iid !== 'meta') throw bad('meta must use id "meta"');
        if (team && member.role !== 'admin') throw new U.HttpError(403, 'not_admin', 'Only the team admin writes team details');
      } else if (type === 'vault') {
        if (team) throw new U.HttpError(403, 'forbidden', 'No vault in team spaces');
        if (iid !== 'vault') throw bad('vault must use id "vault"');
      } else if (iid === 'meta' || iid === 'vault' || iid.startsWith('p_')) {
        throw bad('Reserved item id');
      }
    }

    const existing = space.items[iid];
    if (existing) {
      if (existing.type !== type) throw new U.HttpError(409, 'exists', 'Item id used by another type');
      if (team && existing.deleted && existing.deletedBy !== existing.author) {
        throw new U.HttpError(410, 'deleted_by_admin', 'The team admin removed this item');
      }
      if (team && existing.author !== mid && type !== 'meta') {
        throw new U.HttpError(403, 'not_author', 'Only the author can change this item');
      }
      const newer = body.updatedAt > existing.updatedAt ||
        (body.updatedAt === existing.updatedAt && U.sha256hex(ct) > (existing.ctHash || EMPTY_HASH));
      if (!newer) throw new U.HttpError(409, 'stale', 'A newer version exists', { current: this.envelope(space, iid, existing) });
    } else if (Object.keys(space.items).length >= this.cfg.limits.itemsPerSpace) {
      throw new U.HttpError(507, 'full', 'This space holds the maximum number of items');
    }
    const size = ct.length;
    const delta = size - (existing && !existing.deleted ? existing.size || 0 : 0);
    if ((space.bytes || 0) + delta > this.cfg.limits.bytesPerSpace) throw new U.HttpError(507, 'full', 'This space is full');

    space.seq++;
    space.bytes = (space.bytes || 0) + delta;
    space.items[iid] = { type, author: mid, epoch: body.epoch, updatedAt: body.updatedAt, seq: space.seq, size, ctHash: U.sha256hex(ct) };
    space.lastActive = Date.now();
    (space._pending ||= []).push([iid, { nonce: body.nonce, ct: body.ct }, space.items[iid].ctHash]);
    return space.items[iid];
  }

  /** Writes item files queued by applyWrite, then drops the queue (never persisted). */
  flushPending(space) {
    const pending = space._pending;
    if (!pending) return;
    delete space._pending;
    for (const [iid, sealed, hash] of pending) this.store.writeItem(space.id, iid, sealed, hash);
  }

  putItem(sid, iid, header, body) {
    const { mid } = this.auth(sid, header);
    this.rate('writes', mid);
    const result = this.mutate(sid, (s) => {
      this.member(s, mid, this.parseBearer(header).tok);
      const entry = this.applyWrite(s, iid, mid, body);
      // Item files are written inside the lock so a reader never sees an index entry without its file.
      this.flushPending(s);
      return { seq: entry.seq, item: this.envelope(s, iid, entry, false) };
    });
    return result;
  }

  deleteItem(sid, iid, header, body) {
    const { mid } = this.auth(sid, header);
    this.rate('writes', mid);
    if (!U.isItemId(iid)) throw bad('Bad item id');
    const updatedAt = body && body.updatedAt;
    this.checkTime(updatedAt);
    return this.mutate(sid, (s) => {
      const m = this.member(s, mid, this.parseBearer(header).tok);
      const e = s.items[iid];
      if (!e) throw new U.HttpError(404, 'not_found', 'No such item');
      const team = s.kind === 'team';
      const adminDelete = team && e.author !== mid && m.role === 'admin' && e.type === 'item';
      if (team && e.author !== mid && !adminDelete) throw new U.HttpError(403, 'not_author', 'Only the author or the team admin can delete this item');
      if (e.type === 'meta' || e.type === 'profile') throw new U.HttpError(403, 'forbidden', 'This item cannot be deleted');
      if (e.deleted) return { seq: e.seq, item: this.envelope(s, iid, e, false) };
      let at = updatedAt;
      if (adminDelete) {
        const floor = new Date(Date.parse(e.updatedAt) + 1).toISOString();
        if (at <= e.updatedAt) at = floor;
      } else if (!(at > e.updatedAt || (at === e.updatedAt && EMPTY_HASH > (e.ctHash || '')))) {
        throw new U.HttpError(409, 'stale', 'A newer version exists', { current: this.envelope(s, iid, e) });
      }
      s.seq++;
      s.bytes = Math.max(0, (s.bytes || 0) - (e.size || 0));
      s.items[iid] = { type: e.type, author: e.author, epoch: e.epoch, updatedAt: at, seq: s.seq, deleted: true, deletedBy: mid, deletedAt: Date.now(), ctHash: EMPTY_HASH };
      s.lastActive = Date.now();
      this.store.deleteItemFile(sid, iid);
      return { seq: s.seq, item: this.envelope(s, iid, s.items[iid], false) };
    });
  }

  // ---- membership and keys ----

  checkWrap(w, epoch) {
    if (!w || !U.isId(w.memberId)) throw bad('wrap.memberId malformed');
    if (w.epoch !== epoch) throw bad('wrap.epoch must be the new epoch');
    if (!U.isB64u(w.eph, 65)) throw bad('wrap.eph must be a 65-byte P-256 point');
    if (!U.isB64u(w.nonce, 12) || !U.isB64u(w.ct, 48)) throw bad('wrap nonce/ct malformed');
  }

  rotate(sid, header, body) {
    const { mid } = this.auth(sid, header);
    const { newEpoch, remove = [], ladder, wraps = [], inviteHash } = body || {};
    if (!Array.isArray(remove) || !Array.isArray(wraps)) throw bad('remove and wraps must be arrays');
    if (wraps.length > this.cfg.limits.wrapsPerCall) throw bad('Too many wraps');
    if (!ladder || !U.isB64u(ladder.nonce, 12) || !U.isB64u(ladder.ct, 48)) throw bad('ladder malformed');
    if (inviteHash !== undefined && !U.isHex64(inviteHash)) throw bad('inviteHash malformed');
    const removed = [];
    const space = this.mutate(sid, (s) => {
      const m = this.member(s, mid, this.parseBearer(header).tok);
      if (s.kind === 'team' && m.role !== 'admin') throw new U.HttpError(403, 'not_admin', 'Only the team admin can remove members');
      if (newEpoch !== s.epoch + 1) throw new U.HttpError(409, 'epoch', 'newEpoch must be epoch + 1', { epoch: s.epoch });
      if (m.keyEpoch < s.epoch) throw new U.HttpError(409, 'epoch', 'You do not hold the current key yet', { epoch: s.epoch });
      for (const r of remove) {
        if (!s.members[r]) throw bad(`Unknown member ${r}`);
        if (r === mid) throw bad('Use leave to remove yourself');
      }
      for (const w of wraps) {
        this.checkWrap(w, newEpoch);
        if (!s.members[w.memberId] || remove.includes(w.memberId)) throw bad(`Wrap for a member who is not staying: ${w.memberId}`);
      }
      for (const r of remove) {
        delete s.members[r];
        delete s.wraps[r];
        s.removed[r] = U.nowIso();
        removed.push(r);
      }
      s.epoch = newEpoch;
      s.ladder[newEpoch] = { nonce: ladder.nonce, ct: ladder.ct };
      for (const w of wraps) {
        s.wraps[w.memberId] = { epoch: w.epoch, eph: w.eph, nonce: w.nonce, ct: w.ct };
        s.members[w.memberId].keyEpoch = newEpoch;
      }
      s.members[mid].keyEpoch = newEpoch;
      if (inviteHash) s.inviteHash = inviteHash;
      s.needsRotation = false;
      s.rev++;
      return s;
    });
    if (inviteHash || removed.length) this.cancelPins(sid, true);
    return this.info(space, mid);
  }

  postWraps(sid, header, body) {
    const { mid } = this.auth(sid, header);
    const { epoch, wraps } = body || {};
    if (!Array.isArray(wraps) || wraps.length === 0 || wraps.length > this.cfg.limits.wrapsPerCall) throw bad('wraps must be a non-empty array');
    let accepted = 0;
    this.mutate(sid, (s) => {
      const m = this.member(s, mid, this.parseBearer(header).tok);
      if (epoch !== s.epoch || m.keyEpoch < s.epoch) throw new U.HttpError(409, 'epoch', 'Wraps must be for the current epoch', { epoch: s.epoch });
      for (const w of wraps) {
        this.checkWrap(w, epoch);
        const target = s.members[w.memberId];
        if (!target || target.keyEpoch >= s.epoch) continue; // first answer wins
        s.wraps[w.memberId] = { epoch, eph: w.eph, nonce: w.nonce, ct: w.ct };
        target.keyEpoch = epoch;
        accepted++;
      }
      if (accepted) s.rev++;
      return s;
    });
    return { accepted };
  }

  /** Hands the team admin role to another member (one admin per team). */
  transferAdmin(sid, header, body) {
    const { mid } = this.auth(sid, header);
    const to = body && body.memberId;
    if (!U.isId(to)) throw bad('memberId must be 16 bytes base64url');
    const space = this.mutate(sid, (s) => {
      const m = this.member(s, mid, this.parseBearer(header).tok);
      if (s.kind !== 'team') throw new U.HttpError(403, 'forbidden', 'Only team spaces have an admin');
      if (m.role !== 'admin') throw new U.HttpError(403, 'not_admin', 'Only the team admin can hand over the role');
      if (to === mid) throw bad('You are already the admin');
      if (!s.members[to]) throw new U.HttpError(404, 'not_found', 'That coach is not a member of this team');
      m.role = 'member';
      s.members[to].role = 'admin';
      s.admin = to;
      s.rev++;
      s.lastActive = Date.now();
      return s;
    });
    this.notify(sid);
    return this.info(space, mid);
  }

  leave(sid, header) {
    const { mid } = this.auth(sid, header);
    let empty = false;
    this.mutate(sid, (s) => {
      const m = this.member(s, mid, this.parseBearer(header).tok);
      if (s.kind === 'team' && m.role === 'admin') throw new U.HttpError(403, 'admin_cannot_leave', 'Hand the admin role to another coach first, or delete the team');
      delete s.members[mid];
      delete s.wraps[mid];
      s.removed[mid] = U.nowIso();
      s.needsRotation = true;
      s.rev++;
      empty = s.kind === 'pair' && Object.keys(s.members).length === 0; // a team always keeps its admin
      return s;
    });
    if (empty) this.store.deleteSpace(sid);
    this.notify(sid);
    return {};
  }

  deleteSpace(sid, header) {
    const { space, m } = this.auth(sid, header);
    if (space.kind !== 'team' || m.role !== 'admin') throw new U.HttpError(403, 'not_admin', 'Only the team admin can delete the team');
    this.store.deleteSpace(sid);
    this.cancelPins(sid);
    this.notify(sid);
    return {};
  }

  // ---- PIN invites (section 6.3) ----

  createPin(sid, header, body) {
    const { space, mid } = this.auth(sid, header);
    if (!body || !U.isB64u(body.eph, 65)) throw bad('eph must be a 65-byte P-256 point');
    return this.store.mutatePins((pins, now) => {
      const mine = Object.values(pins.byPin).filter((p) => p.sid === sid && !p.claimed && p.expiresAt > now);
      if (mine.length >= this.cfg.limits.activePinsPerSpace) throw new U.HttpError(429, 'rate_limited', 'Too many open PINs for this space', { retryAfter: 60 });
      let pin;
      for (let i = 0; i < 50; i++) {
        const c = String(crypto.randomInt(0, 1000000)).padStart(6, '0');
        if (!pins.byPin[c]) { pin = c; break; }
      }
      if (!pin) throw new U.HttpError(503, 'busy', 'No free PIN, try again');
      const inviteId = U.randomId();
      const expiresAt = now + this.cfg.retention.pinMs;
      pins.byPin[pin] = { inviteId, sid, kind: space.kind, createdBy: mid, eph: body.eph, expiresAt, claimed: false };
      return { inviteId, pin, expiresAt: U.nowIso(expiresAt) };
    });
  }

  claimPin(body, ip) {
    this.rate('pinClaim', ip);
    const pin = body && body.pin;
    if (typeof pin !== 'string' || !/^\d{6}$/.test(pin)) throw bad('pin must be 6 digits');
    if (!U.isB64u(body.eph, 65)) throw bad('eph must be a 65-byte P-256 point');
    const claim = U.randomId(32);
    const res = this.store.mutatePins((pins, now) => {
      const p = pins.byPin[pin];
      if (!p || p.claimed || p.expiresAt <= now) return null;
      p.claimed = true;
      p.claimEph = body.eph;
      p.claimHash = U.sha256hex(Buffer.from(claim, 'base64url'));
      p.claimedAt = now;
      p.expiresAt = now + this.cfg.retention.pinApproveMs; // the inviter approves or denies before this
      p.dropAt = p.expiresAt + this.cfg.retention.pinGraceMs;
      return { inviteId: p.inviteId, claim, kind: p.kind, eph: p.eph, expiresAt: U.nowIso(p.expiresAt), sid: p.sid };
    });
    if (!res) {
      this.limiter.fail('pinFailGlobal', this.cfg.rates.pinFailGlobal);
      throw new U.HttpError(404, 'invalid_pin', 'That PIN is wrong or has expired');
    }
    try { this.mutate(res.sid, (s) => { s.rev++; return s; }); } catch { /* space vanished */ }
    delete res.sid;
    return res;
  }

  /** Joiner: sends its name, sealed with K_hs, so the inviter can approve it. Once per claim. */
  introPin(inviteId, body) {
    if (!body || !U.isB64u(body.nonce, 12) || !U.isB64u(body.ct, undefined, 1024)) throw bad('nonce/ct malformed');
    const h = U.secretHash(body.claim);
    if (!h) throw bad('claim malformed');
    const sid = this.store.mutatePins((pins, now) => {
      const p = Object.values(pins.byPin).find((x) => x.inviteId === inviteId);
      if (!p || !p.claimHash || !U.hexEq(p.claimHash, h)) throw new U.HttpError(404, 'not_found', 'No such invite or it was cancelled');
      if (p.expiresAt <= now) throw new U.HttpError(410, 'expired', 'The request was not approved in time');
      if (p.intro || p.answer) throw new U.HttpError(409, 'exists', 'Already introduced');
      p.intro = { nonce: body.nonce, ct: body.ct };
      return p.sid;
    });
    try { this.mutate(sid, (s) => { s.rev++; return s; }); } catch { /* space vanished */ }
    return {};
  }

  answerPin(sid, inviteId, header, body) {
    const { mid } = this.auth(sid, header);
    const denied = !!(body && body.denied === true);
    if (!body || (!denied && (!U.isB64u(body.nonce, 12) || !U.isB64u(body.ct, undefined, 4096)))) throw bad('Send {nonce, ct} to approve or {denied: true} to deny');
    const ok = this.store.mutatePins((pins, now) => {
      const p = Object.values(pins.byPin).find((x) => x.inviteId === inviteId);
      if (!p || p.sid !== sid || p.createdBy !== mid) throw new U.HttpError(404, 'not_found', 'No such invite');
      if (!p.claimed) throw new U.HttpError(409, 'not_claimed', 'Nobody has claimed this PIN yet');
      if (p.answer) return false;
      if (p.expiresAt <= now) throw new U.HttpError(410, 'expired', 'The request was not approved in time');
      p.answer = denied ? { denied: true } : { nonce: body.nonce, ct: body.ct };
      return true;
    });
    if (ok) {
      this.mutate(sid, (s) => { s.rev++; return s; });
      this.bus.emit(`pin:${inviteId}`);
    }
    return {};
  }

  /** The claimer's view: {nonce, ct} once answered, else null. Removes the invite once delivered. */
  takeAnswer(inviteId, claim) {
    const h = U.secretHash(claim);
    if (!h) throw bad('claim malformed');
    const pins = this.store.readPins();
    const entry = Object.entries(pins.byPin).find(([, p]) => p.inviteId === inviteId);
    if (!entry || !entry[1].claimHash || !U.hexEq(entry[1].claimHash, h)) throw new U.HttpError(404, 'not_found', 'No such invite or it was cancelled');
    if (!entry[1].answer) {
      if (entry[1].expiresAt <= Date.now()) throw new U.HttpError(410, 'expired', 'The request was not approved in time');
      return null;
    }
    const answer = this.store.mutatePins((ps) => {
      const p = ps.byPin[entry[0]];
      if (!p || !p.answer) return null;
      delete ps.byPin[entry[0]];
      return p.answer;
    });
    if (answer && answer.denied) throw new U.HttpError(403, 'pin_denied', 'The other device said no');
    return answer;
  }

  /** Drops the space's open PINs; with all, also answered ones (whose link a rotation just made useless). */
  cancelPins(sid, all = false) {
    this.store.mutatePins((pins) => {
      for (const [pin, p] of Object.entries(pins.byPin)) if (p.sid === sid && (all || !p.answer)) delete pins.byPin[pin];
    });
  }

  // ---- stream subscriptions ----

  /** Validates one stream subscription and returns its current sync message (or an error message). */
  syncFor(sub) {
    const space = this.store.getSpace(sub.sid);
    if (!space) return { t: 'error', sid: sub.sid, error: 'gone' };
    try { this.member(space, sub.mid, sub.tok); } catch (e) { return { t: 'error', sid: sub.sid, error: e.code }; }
    if (space.seq <= sub.since && space.rev === sub.rev) return null;
    const c = this.changes(space, sub.since);
    return { t: 'sync', sid: sub.sid, seq: c.seq, rev: c.rev, items: c.items, more: c.more, resync: c.resync || undefined };
  }

  parseSubs(subs) {
    if (!Array.isArray(subs) || subs.length === 0 || subs.length > 20) throw bad('subs must hold 1..20 subscriptions');
    return subs.map((s) => {
      if (!s || !U.isId(s.sid) || !U.isId(s.mid) || !U.isB64u(s.tok, 32)) throw bad('subscription malformed');
      return { sid: s.sid, mid: s.mid, tok: s.tok, since: isInt(s.since) ? s.since : 0, rev: isInt(s.rev) ? s.rev : 0 };
    });
  }

  createTicket(body) {
    const subs = this.parseSubs(body && body.subs);
    const ticket = U.randomId(24);
    this.store.putTicket(ticket, { subs, expiresAt: Date.now() + this.cfg.retention.ticketMs });
    return { ticket, expiresAt: U.nowIso(Date.now() + this.cfg.retention.ticketMs) };
  }

  takeTicket(ticket) {
    const t = this.store.takeTicket(ticket);
    if (!t || t.expiresAt < Date.now()) throw new U.HttpError(410, 'expired', 'Stream ticket expired or used');
    return t.subs;
  }

  // ---- retention ----

  sweep() {
    const now = Date.now();
    const r = this.cfg.retention;
    this.limiter.sweep(now);
    try { this.store.sweepTickets(r.ticketMs * 2); } catch { /* ignore */ }
    try { this.store.mutatePins(() => null); } catch { /* ignore */ }
    for (const sid of this.store.listSpaceIds()) {
      const s = this.store.getSpace(sid);
      if (!s) continue;
      const age = now - Date.parse(s.createdAt);
      const lonelyPair = s.kind === 'pair' && Object.keys(s.members).length <= 1 && age > r.lonelyPairMs;
      if (lonelyPair || now - (s.lastActive || 0) > r.idleSpaceMs) { this.store.deleteSpace(sid); continue; }
      const old = Object.entries(s.items).filter(([, e]) => e.deleted && now - (e.deletedAt || 0) > r.tombstoneMs);
      if (old.length) {
        try {
          this.mutate(sid, (sp) => {
            for (const [iid, e] of old) {
              if (sp.items[iid] && sp.items[iid].deleted) { sp.tombHorizon = Math.max(sp.tombHorizon || 0, e.seq); delete sp.items[iid]; }
            }
            return sp;
          });
        } catch { /* busy: next sweep */ }
      }
    }
  }
}

module.exports = { Relay };
