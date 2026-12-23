// Sync cryptography (docs/SYNC_PROTOCOL.md section 3), WebCrypto only.
const subtle = () => globalThis.crypto.subtle;
const enc = new TextEncoder();
const dec = new TextDecoder();

// ---- encoding ----

export function b64u(bytes: Uint8Array): string {
  let s = '';
  for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function unb64u(s: string): Uint8Array {
  if (!/^[A-Za-z0-9_-]*$/.test(s)) throw new Error('bad base64url');
  const pad = s.length % 4 === 2 ? '==' : s.length % 4 === 3 ? '=' : s.length % 4 === 0 ? '' : null;
  if (pad === null) throw new Error('bad base64url length');
  const bin = atob(s.replace(/-/g, '+').replace(/_/g, '/') + pad);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

export const utf8 = (s: string) => enc.encode(s);
export const fromUtf8 = (b: Uint8Array) => dec.decode(b);
export const randomBytes = (n: number) => globalThis.crypto.getRandomValues(new Uint8Array(n));
export const randomId = () => b64u(randomBytes(16));
export const hex = (b: Uint8Array) => Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('');
const concat = (...parts: Uint8Array[]) => { const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0)); let o = 0; for (const p of parts) { out.set(p, o); o += p.length; } return out; };
// WebCrypto wants BufferSource; copies keep TypeScript's ArrayBuffer-vs-SharedArrayBuffer typing happy.
const buf = (b: Uint8Array) => b.slice().buffer as ArrayBuffer;

export const Z32 = new Uint8Array(32);

// ---- primitives ----

export async function sha256(data: Uint8Array): Promise<Uint8Array> { return new Uint8Array(await subtle().digest('SHA-256', buf(data))); }
export const sha256hex = async (data: Uint8Array) => hex(await sha256(data));

export async function hkdf(ikm: Uint8Array, salt: Uint8Array, info: string, length: number): Promise<Uint8Array> {
  const key = await subtle().importKey('raw', buf(ikm), 'HKDF', false, ['deriveBits']);
  return new Uint8Array(await subtle().deriveBits({ name: 'HKDF', hash: 'SHA-256', salt: buf(salt), info: buf(utf8(info)) }, key, length * 8));
}

async function aesKey(raw: Uint8Array, usage: KeyUsage[]) { return subtle().importKey('raw', buf(raw), { name: 'AES-GCM' }, false, usage); }

export async function seal(key: Uint8Array, plaintext: Uint8Array, aad: string, nonce: Uint8Array = randomBytes(12)): Promise<{ nonce: string; ct: string }> {
  const k = await aesKey(key, ['encrypt']);
  const ct = new Uint8Array(await subtle().encrypt({ name: 'AES-GCM', iv: buf(nonce), additionalData: buf(utf8(aad)), tagLength: 128 }, k, buf(plaintext)));
  return { nonce: b64u(nonce), ct: b64u(ct) };
}

export async function open(key: Uint8Array, nonce: string, ct: string, aad: string): Promise<Uint8Array> {
  const k = await aesKey(key, ['decrypt']);
  return new Uint8Array(await subtle().decrypt({ name: 'AES-GCM', iv: buf(unb64u(nonce)), additionalData: buf(utf8(aad)), tagLength: 128 }, k, buf(unb64u(ct))));
}

// ---- ECDH P-256 ----

export interface KeyPairB64 { d: string; pub: string }

export async function generateKeyPair(): Promise<KeyPairB64> {
  const kp = (await subtle().generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits'])) as CryptoKeyPair;
  const jwk = await subtle().exportKey('jwk', kp.privateKey);
  const pub = new Uint8Array(await subtle().exportKey('raw', kp.publicKey));
  return { d: jwk.d!, pub: b64u(pub) };
}

async function importPrivate(kp: KeyPairB64): Promise<CryptoKey> {
  const pub = unb64u(kp.pub);
  if (pub.length !== 65 || pub[0] !== 4) throw new Error('bad public key');
  const jwk: JsonWebKey = { kty: 'EC', crv: 'P-256', d: kp.d, x: b64u(pub.slice(1, 33)), y: b64u(pub.slice(33, 65)), ext: true };
  return subtle().importKey('jwk', jwk, { name: 'ECDH', namedCurve: 'P-256' }, false, ['deriveBits']);
}

async function importPublic(pub: string): Promise<CryptoKey> {
  const raw = unb64u(pub);
  if (raw.length !== 65 || raw[0] !== 4) throw new Error('bad public key');
  return subtle().importKey('raw', buf(raw), { name: 'ECDH', namedCurve: 'P-256' }, false, []);
}

/** 32-byte shared X coordinate. */
export async function ecdh(mine: KeyPairB64, theirPub: string): Promise<Uint8Array> {
  return new Uint8Array(await subtle().deriveBits({ name: 'ECDH', public: await importPublic(theirPub) }, await importPrivate(mine), 256));
}

// ---- protocol constructions ----

export const kItem = (R: Uint8Array) => hkdf(R, Z32, 'openpitchai/v1/item', 32);
export const kLadder = (R: Uint8Array) => hkdf(R, Z32, 'openpitchai/v1/ladder', 32);

export const itemAad = (sid: string, id: string, type: string, author: string, epoch: number, updatedAt: string) =>
  `openpitchai/v1/item|${sid}|${id}|${type}|${author}|${epoch}|${updatedAt}`;
export const ladderAad = (sid: string, epoch: number) => `openpitchai/v1/ladder|${sid}|${epoch}`;
export const rewrapInfo = (sid: string, epoch: number, memberId: string) => `openpitchai/v1/rewrap|${sid}|${epoch}|${memberId}`;
export const pinInfo = (inviteId: string) => `openpitchai/v1/pin|${inviteId}`;
/** AAD of the joiner's introduction (its name), sealed with K_hs (v1 revised 2026-12-17). */
export const pinIntroInfo = (inviteId: string) => `openpitchai/v1/pin-intro|${inviteId}`;

export async function sealItem(R: Uint8Array, sid: string, id: string, type: string, author: string, epoch: number, updatedAt: string, plaintext: unknown, nonce?: Uint8Array) {
  return seal(await kItem(R), utf8(JSON.stringify(plaintext)), itemAad(sid, id, type, author, epoch, updatedAt), nonce);
}

export async function openItem(R: Uint8Array, sid: string, env: { id: string; type: string; author: string; epoch: number; updatedAt: string; nonce: string; ct: string }) {
  const pt = await open(await kItem(R), env.nonce, env.ct, itemAad(sid, env.id, env.type, env.author, env.epoch, env.updatedAt));
  return JSON.parse(fromUtf8(pt));
}

export async function wrapLadder(Rnew: Uint8Array, Rold: Uint8Array, sid: string, epoch: number, nonce?: Uint8Array) {
  return seal(await kLadder(Rnew), Rold, ladderAad(sid, epoch), nonce);
}
export async function unwrapLadder(Rnew: Uint8Array, sid: string, epoch: number, entry: { nonce: string; ct: string }) {
  return open(await kLadder(Rnew), entry.nonce, entry.ct, ladderAad(sid, epoch));
}

/** Wraps root key R for one member (3.5). */
export async function rewrap(eph: KeyPairB64, recipientPub: string, sid: string, epoch: number, memberId: string, R: Uint8Array, nonce?: Uint8Array) {
  const Z = await ecdh(eph, recipientPub);
  const salt = await sha256(concat(unb64u(eph.pub), unb64u(recipientPub)));
  const info = rewrapInfo(sid, epoch, memberId);
  const kek = await hkdf(Z, salt, info, 32);
  const s = await seal(kek, R, info, nonce);
  return { memberId, epoch, eph: eph.pub, nonce: s.nonce, ct: s.ct };
}
export async function unwrapRewrap(mine: KeyPairB64, sid: string, w: { memberId: string; epoch: number; eph: string; nonce: string; ct: string }) {
  const Z = await ecdh(mine, w.eph);
  const salt = await sha256(concat(unb64u(w.eph), unb64u(mine.pub)));
  const info = rewrapInfo(sid, w.epoch, w.memberId);
  return open(await hkdf(Z, salt, info, 32), w.nonce, w.ct, info);
}

/** PIN handshake keys (3.6). A = inviter's ephemeral public key, B = joiner's. */
export async function pinKeys(mine: KeyPairB64, theirPub: string, aPub: string, bPub: string, inviteId: string) {
  const Z = await ecdh(mine, theirPub);
  const salt = await sha256(concat(unb64u(aPub), unb64u(bPub)));
  const kHs = await hkdf(Z, salt, pinInfo(inviteId), 32);
  const sasBytes = await hkdf(Z, salt, 'openpitchai/v1/sas', 4);
  const n = ((sasBytes[0] << 24) >>> 0) + (sasBytes[1] << 16) + (sasBytes[2] << 8) + sasBytes[3];
  return { kHs, sas: String(n % 10000).padStart(4, '0') };
}

export const secretHash = async (b64: string) => sha256hex(unb64u(b64));

/** Pair-space item id for a local id (7.1). */
export async function pairItemId(localId: string) {
  if (/^[A-Za-z0-9_-]{4,64}$/.test(localId)) return localId;
  return 'h_' + b64u(await sha256(utf8(localId))).slice(0, 22);
}
