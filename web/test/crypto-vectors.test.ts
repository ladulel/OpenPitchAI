// The shared test vectors (docs/sync-test-vectors.json) must reproduce exactly with WebCrypto.
// The Kotlin side runs the same vectors (docs/SYNC_PROTOCOL.md section 12).
import { describe, expect, it } from 'vitest';
import V from '../../docs/sync-test-vectors.json';
import * as C from '../src/sync/crypto';
import { buildLink, parseLink } from '../src/sync/links';

const u = C.unb64u;

describe('sync crypto vectors', () => {
  it('HKDF subkeys', async () => {
    expect(C.b64u(await C.kItem(u(V.hkdf.R1)))).toBe(V.hkdf.K_item_1);
    expect(C.b64u(await C.kLadder(u(V.hkdf.R1)))).toBe(V.hkdf.K_ladder_1);
    expect(C.b64u(await C.kItem(u(V.hkdf.R2)))).toBe(V.hkdf.K_item_2);
    expect(C.b64u(await C.kLadder(u(V.hkdf.R2)))).toBe(V.hkdf.K_ladder_2);
  });

  it('AES-GCM with fixed nonce, and open', async () => {
    const s = await C.seal(u(V.aesgcm.key), C.utf8(V.aesgcm.plaintext), V.aesgcm.aad, u(V.aesgcm.nonce));
    expect(s.ct).toBe(V.aesgcm.ct);
    expect(C.fromUtf8(await C.open(u(V.aesgcm.key), V.aesgcm.nonce, V.aesgcm.ct, V.aesgcm.aad))).toBe(V.aesgcm.plaintext);
    await expect(C.open(u(V.aesgcm.key), V.aesgcm.nonce, V.aesgcm.ct, 'other aad')).rejects.toBeTruthy();
  });

  it('item envelope encryption and AAD', async () => {
    const it_ = V.item;
    expect(C.itemAad(it_.spaceId, it_.itemId, it_.type, it_.author, it_.epoch, it_.updatedAt)).toBe(it_.aad);
    const s = await C.seal(await C.kItem(u(it_.R)), C.utf8(it_.plaintext), it_.aad, u(it_.nonce));
    expect(s.ct).toBe(it_.ct);
    const pt = await C.openItem(u(it_.R), it_.spaceId, { id: it_.itemId, type: it_.type, author: it_.author, epoch: it_.epoch, updatedAt: it_.updatedAt, nonce: it_.nonce, ct: it_.ct });
    expect(JSON.stringify(pt)).toBe(it_.plaintext);
    // A relay that relabels the author breaks decryption.
    await expect(C.openItem(u(it_.R), it_.spaceId, { id: it_.itemId, type: it_.type, author: V.rewrap.memberId, epoch: it_.epoch, updatedAt: it_.updatedAt, nonce: it_.nonce, ct: it_.ct })).rejects.toBeTruthy();
  });

  it('key ladder', async () => {
    const L = V.ladder;
    expect(C.ladderAad(L.spaceId, L.epoch)).toBe(L.aad);
    const w = await C.wrapLadder(u(L.R_new), u(L.R_old), L.spaceId, L.epoch, u(L.nonce));
    expect(w.ct).toBe(L.ct);
    expect(C.b64u(await C.unwrapLadder(u(L.R_new), L.spaceId, L.epoch, w))).toBe(L.R_old);
  });

  it('ECDH shared secret both ways', async () => {
    const E = V.ecdh;
    expect(C.b64u(await C.ecdh(E.alice, E.bob.pub))).toBe(E.shared);
    expect(C.b64u(await C.ecdh(E.bob, E.alice.pub))).toBe(E.shared);
  });

  it('rewrap', async () => {
    const W = V.rewrap;
    expect(C.rewrapInfo(W.spaceId, W.epoch, W.memberId)).toBe(W.info);
    const w = await C.rewrap(W.eph, W.recipient.pub, W.spaceId, W.epoch, W.memberId, u(W.R), u(W.nonce));
    expect(w.ct).toBe(W.ct);
    expect(C.b64u(await C.unwrapRewrap(W.recipient, W.spaceId, w))).toBe(W.R);
  });

  it('PIN handshake keys and safety code', async () => {
    const P = V.pin;
    const a = await C.pinKeys(P.inviter, P.joiner.pub, P.inviter.pub, P.joiner.pub, P.inviteId);
    const b = await C.pinKeys(P.joiner, P.inviter.pub, P.inviter.pub, P.joiner.pub, P.inviteId);
    expect(C.b64u(a.kHs)).toBe(P.K_hs);
    expect(C.b64u(b.kHs)).toBe(P.K_hs);
    expect(a.sas).toBe(P.sas);
    expect(b.sas).toBe(P.sas);
    const s = await C.seal(a.kHs, C.utf8(P.plaintext), P.aad, u(P.nonce));
    expect(s.ct).toBe(P.ct);
    // the joiner's introduction (v1 revised 2026-12-17)
    expect(C.pinIntroInfo(P.inviteId)).toBe(P.intro.aad);
    const i = await C.seal(b.kHs, C.utf8(P.intro.plaintext), C.pinIntroInfo(P.inviteId), u(P.intro.nonce));
    expect(i.ct).toBe(P.intro.ct);
    expect(C.fromUtf8(await C.open(a.kHs, i.nonce, i.ct, P.intro.aad))).toBe(P.intro.plaintext);
  });

  it('secret hashes and pair item ids', async () => {
    expect(await C.secretHash(V.hashes.token)).toBe(V.hashes.tokenHashHex);
    expect(await C.secretHash(V.hashes.invite)).toBe(V.hashes.inviteHashHex);
    expect(await C.pairItemId(V.hashes.pairItemIdForLongId.id)).toBe(V.hashes.pairItemIdForLongId.itemId);
    expect(await C.pairItemId('ex12ab34cd')).toBe('ex12ab34cd');
  });

  it('base64url is strict', () => {
    expect(() => C.unb64u('ab+c')).toThrow();
    expect(() => C.unb64u('abc=')).toThrow();
    expect(C.b64u(C.unb64u('AAECAwQFBgcICQoLDA0ODw'))).toBe('AAECAwQFBgcICQoLDA0ODw');
  });

  it('join links build and parse like the vector', () => {
    const p = V.link.params;
    expect(buildLink('https://pitch.futurestarsjuba.org', { v: 1, t: 'team', s: p.s, e: p.e, k: p.k, i: p.i, r: p.r, n: p.n })).toBe(V.link.url);
    const back = parseLink(V.link.url);
    expect(back).toEqual({ v: 1, t: 'team', s: p.s, e: p.e, k: p.k, i: p.i, r: p.r, n: p.n });
    expect(() => parseLink(V.link.url.replace('v=1', 'v=2'))).toThrow();
    expect(() => parseLink(V.link.url.replace(`k=${p.k}`, 'k=AAAA'))).toThrow();
  });
});
