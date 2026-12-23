'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const H = require('./helpers');

let R;
test.before(async () => { R = await H.startRelay(); });
test.after(async () => { await R.stop(); });

const put = (sid, iid, dev, body) => H.call(R.base, 'PUT', `/v1/spaces/${sid}/items/${iid}`, { dev, body });

test('health and info', async () => {
  const h = await H.call(R.base, 'GET', '/healthz');
  assert.equal(h.status, 200);
  assert.equal(h.body.ok, true);
  assert.equal(h.body.storage, 'ok');
  const i = await H.call(R.base, 'GET', '/v1/info');
  assert.deepEqual(i.body.transports, ['ws', 'sse', 'poll']);
  assert.ok(i.headers.get('x-server-time'));
});

test('create a team: creator is admin, profile stored, invalid bodies rejected', async () => {
  const t = await H.createTeam(R.base);
  assert.equal(t.info.kind, 'team');
  assert.equal(t.info.admin, t.admin.mid);
  assert.equal(t.info.members[0].role, 'admin');
  assert.equal(t.info.seq, 1); // the profile
  const bad = await H.call(R.base, 'POST', '/v1/spaces', { body: { kind: 'team', spaceId: 'short', memberId: 'x', tokenHash: 'nope', inviteHash: 'nope' } });
  assert.equal(bad.status, 400);
  const dup = await H.call(R.base, 'POST', '/v1/spaces', {
    body: { kind: 'team', spaceId: t.sid, memberId: H.rnd(16), tokenHash: H.hash(H.rnd(32)), inviteHash: H.hash(H.rnd(16)) },
  });
  assert.equal(dup.status, 409);
});

test('join needs the invite secret; tokens are checked', async () => {
  const t = await H.createTeam(R.base);
  const wrong = await H.join(R.base, t.sid, H.rnd(16));
  assert.equal(wrong.r.status, 403);
  assert.equal(wrong.r.body.error, 'bad_invite');
  const ok = await H.join(R.base, t.sid, t.invite);
  assert.equal(ok.r.status, 200);
  assert.equal(ok.r.body.members.length, 2);
  const forged = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: { mid: ok.dev.mid, tok: H.rnd(32) } });
  assert.equal(forged.status, 401);
  const noAuth = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`);
  assert.equal(noAuth.status, 401);
});

test('author-only: others cannot edit or delete; admin can delete but never edit; admin delete is final', async () => {
  const t = await H.createTeam(R.base);
  const { dev: bob } = await H.join(R.base, t.sid, t.invite);
  const { dev: cara } = await H.join(R.base, t.sid, t.invite);
  const iid = H.rnd(16);
  const w1 = await put(t.sid, iid, bob, H.sealed());
  assert.equal(w1.status, 200);
  assert.equal(w1.body.item.author, bob.mid);
  const byCara = await put(t.sid, iid, cara, H.sealed('item', 1, H.iso(Date.now() + 1000)));
  assert.equal(byCara.status, 403);
  assert.equal(byCara.body.error, 'not_author');
  const byAdmin = await put(t.sid, iid, t.admin, H.sealed('item', 1, H.iso(Date.now() + 1000)));
  assert.equal(byAdmin.status, 403, 'admin never edits others');
  const caraDel = await H.call(R.base, 'DELETE', `/v1/spaces/${t.sid}/items/${iid}`, { dev: cara, body: { updatedAt: H.iso() } });
  assert.equal(caraDel.status, 403);
  const adminDel = await H.call(R.base, 'DELETE', `/v1/spaces/${t.sid}/items/${iid}`, { dev: t.admin, body: { updatedAt: H.iso(Date.now() - 60000) } });
  assert.equal(adminDel.status, 200);
  assert.equal(adminDel.body.item.deleted, true);
  assert.equal(adminDel.body.item.deletedBy, t.admin.mid);
  const resurrect = await put(t.sid, iid, bob, H.sealed('item', 1, H.iso(Date.now() + 5000)));
  assert.equal(resurrect.status, 410);
  assert.equal(resurrect.body.error, 'deleted_by_admin');
});

test('reserved ids: meta only by admin, profile only by its member, no vault in teams', async () => {
  const t = await H.createTeam(R.base);
  const { dev: bob } = await H.join(R.base, t.sid, t.invite);
  assert.equal((await put(t.sid, 'meta', bob, H.sealed('meta'))).status, 403);
  assert.equal((await put(t.sid, 'meta', t.admin, H.sealed('meta'))).status, 200);
  assert.equal((await put(t.sid, `p_${t.admin.mid}`, bob, H.sealed('profile'))).status, 403);
  assert.equal((await put(t.sid, 'vault', bob, H.sealed('vault'))).status, 403);
  assert.equal((await put(t.sid, 'meta', bob, H.sealed('item'))).status, 400);
});

test('last-write-wins: older and equal-but-smaller writes are stale; future clocks are refused', async () => {
  const t = await H.createTeam(R.base);
  const iid = H.rnd(16);
  const at = H.iso(Date.now() - 1000);
  assert.equal((await put(t.sid, iid, t.admin, H.sealed('item', 1, at))).status, 200);
  const older = await put(t.sid, iid, t.admin, H.sealed('item', 1, H.iso(Date.now() - 5000)));
  assert.equal(older.status, 409);
  assert.equal(older.body.error, 'stale');
  assert.ok(older.body.current.ct, 'stale reply carries the stored version');
  // Same timestamp: the larger SHA-256(ct) wins; exactly one of two candidates is accepted.
  const a = H.sealed('item', 1, H.iso(Date.now() + 2000));
  const b = { ...H.sealed('item', 1, a.updatedAt) };
  const ra = await put(t.sid, iid, t.admin, a);
  const rb = await put(t.sid, iid, t.admin, b);
  assert.equal(ra.status, 200);
  const crypto = require('crypto');
  const hx = (s) => crypto.createHash('sha256').update(Buffer.from(s, 'base64url')).digest('hex');
  assert.equal(rb.status, hx(b.ct) > hx(a.ct) ? 200 : 409);
  const skew = await put(t.sid, iid, t.admin, H.sealed('item', 1, H.iso(Date.now() + 3600 * 1000)));
  assert.equal(skew.status, 409);
  assert.equal(skew.body.error, 'clock_skew');
  assert.ok(skew.body.serverTime);
});

test('writes must use the current epoch (profiles may use an older one)', async () => {
  const t = await H.createTeam(R.base);
  const r = await put(t.sid, H.rnd(16), t.admin, H.sealed('item', 2));
  assert.equal(r.status, 409);
  assert.equal(r.body.error, 'epoch');
});

test('changes are ordered by seq and paginate; tombstones are listed', async () => {
  const t = await H.createTeam(R.base);
  const ids = [];
  for (let i = 0; i < 5; i++) { const id = H.rnd(16); ids.push(id); await put(t.sid, id, t.admin, H.sealed()); }
  await H.call(R.base, 'DELETE', `/v1/spaces/${t.sid}/items/${ids[0]}`, { dev: t.admin, body: { updatedAt: H.iso(Date.now() + 10) } });
  const c = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}/changes?since=0&limit=3`, { dev: t.admin });
  assert.equal(c.body.items.length, 3);
  assert.equal(c.body.more, true);
  const rest = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}/changes?since=${c.body.seq}`, { dev: t.admin });
  assert.equal(rest.body.more, false);
  const all = [...c.body.items, ...rest.body.items];
  assert.deepEqual(all.map((e) => e.seq), [...all.map((e) => e.seq)].sort((a, b) => a - b));
  const tomb = all.find((e) => e.id === ids[0]);
  assert.equal(tomb.deleted, true);
  assert.equal(tomb.ct, undefined);
});

test('rotation removes a member at once, stores wraps and the ladder, resets the invite', async () => {
  const t = await H.createTeam(R.base);
  const { dev: bob } = await H.join(R.base, t.sid, t.invite);
  const { dev: cara } = await H.join(R.base, t.sid, t.invite);
  const wrap = (mid) => ({ memberId: mid, epoch: 2, eph: H.rnd(65), nonce: H.rnd(12), ct: H.rnd(48) });
  const notAdmin = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/rotate`, { dev: bob, body: { newEpoch: 2, remove: [cara.mid], ladder: { nonce: H.rnd(12), ct: H.rnd(48) }, wraps: [] } });
  assert.equal(notAdmin.status, 403);
  const newInvite = H.rnd(16);
  const r = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/rotate`, {
    dev: t.admin,
    body: { newEpoch: 2, remove: [cara.mid], ladder: { nonce: H.rnd(12), ct: H.rnd(48) }, wraps: [wrap(bob.mid), wrap(t.admin.mid)], inviteHash: H.hash(newInvite) },
  });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.equal(r.body.epoch, 2);
  assert.equal(r.body.ladder[0].epoch, 2);
  assert.equal(r.body.members.length, 2);
  const caraTry = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: cara });
  assert.equal(caraTry.status, 401);
  assert.equal(caraTry.body.error, 'removed');
  const caraWrite = await put(t.sid, H.rnd(16), cara, H.sealed('item', 2));
  assert.equal(caraWrite.status, 401);
  const bobInfo = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: bob });
  assert.equal(bobInfo.body.wraps.length, 1);
  assert.equal(bobInfo.body.wraps[0].epoch, 2);
  assert.deepEqual(bobInfo.body.needsKey, []);
  assert.equal((await H.join(R.base, t.sid, t.invite)).r.status, 403, 'old invite is dead');
  const late = await H.join(R.base, t.sid, newInvite, H.device(), 1);
  assert.equal(late.r.status, 200);
  assert.deepEqual(late.r.body.needsKey, [late.dev.mid], 'joined with an old key: needs a wrap');
  const served = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/wraps`, { dev: bob, body: { epoch: 2, wraps: [wrap(late.dev.mid)] } });
  assert.equal(served.body.accepted, 1);
  const again = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/wraps`, { dev: t.admin, body: { epoch: 2, wraps: [wrap(late.dev.mid)] } });
  assert.equal(again.body.accepted, 0, 'first answer wins');
});

test('leave and delete: members leave (rotation flagged); the admin hands over or deletes', async () => {
  const t = await H.createTeam(R.base);
  const { dev: bob } = await H.join(R.base, t.sid, t.invite);
  const adminLeaves = await H.call(R.base, 'DELETE', `/v1/spaces/${t.sid}/members/me`, { dev: t.admin });
  assert.equal(adminLeaves.status, 403);
  assert.equal(adminLeaves.body.error, 'admin_cannot_leave');
  assert.equal((await H.call(R.base, 'DELETE', `/v1/spaces/${t.sid}/members/me`, { dev: bob })).status, 200);
  const info = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: t.admin });
  assert.equal(info.body.needsRotation, true);
  assert.equal((await H.call(R.base, 'DELETE', `/v1/spaces/${t.sid}`, { dev: bob })).status, 401, 'a member who left cannot delete');
  assert.equal((await H.call(R.base, 'DELETE', `/v1/spaces/${t.sid}`, { dev: t.admin })).status, 200);
  assert.equal((await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: t.admin })).status, 404);
});

test('make admin: one admin, handed over; the old admin may then leave; meta follows the role', async () => {
  const t = await H.createTeam(R.base);
  const { dev: bob } = await H.join(R.base, t.sid, t.invite);
  const { dev: cara } = await H.join(R.base, t.sid, t.invite);
  const byMember = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/admin`, { dev: bob, body: { memberId: bob.mid } });
  assert.equal(byMember.status, 403);
  assert.equal(byMember.body.error, 'not_admin');
  const stranger = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/admin`, { dev: t.admin, body: { memberId: H.rnd(16) } });
  assert.equal(stranger.status, 404);
  const before = (await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: bob })).body.rev;
  const r = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/admin`, { dev: t.admin, body: { memberId: bob.mid } });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.equal(r.body.admin, bob.mid);
  assert.deepEqual(r.body.members.filter((m) => m.role === 'admin').map((m) => m.id), [bob.mid], 'exactly one admin');
  const bobInfo = (await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: bob })).body;
  assert.ok(bobInfo.rev > before, 'rev moves so every device learns');
  // the old admin lost the admin rights, the new one has them
  assert.equal((await put(t.sid, 'meta', t.admin, H.sealed('meta'))).status, 403);
  assert.equal((await put(t.sid, 'meta', bob, H.sealed('meta'))).status, 200, 'the new admin rewrites meta');
  assert.equal((await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/admin`, { dev: t.admin, body: { memberId: cara.mid } })).status, 403);
  assert.equal((await H.call(R.base, 'DELETE', `/v1/spaces/${t.sid}`, { dev: t.admin })).status, 403);
  assert.equal((await H.call(R.base, 'DELETE', `/v1/spaces/${t.sid}/members/me`, { dev: t.admin })).status, 200, 'old admin leaves after handing over');
  assert.equal((await H.call(R.base, 'DELETE', `/v1/spaces/${t.sid}/members/me`, { dev: bob })).body.error, 'admin_cannot_leave');
  const pair = await H.createTeam(R.base, H.device(), 'pair');
  const p = await H.join(R.base, pair.sid, pair.invite);
  assert.equal((await H.call(R.base, 'POST', `/v1/spaces/${pair.sid}/admin`, { dev: pair.admin, body: { memberId: p.dev.mid } })).status, 403);
});

test('reset invite is a rotation: the old invite and key stop at once, no separate invite endpoint', async () => {
  const t = await H.createTeam(R.base);
  const { dev: bob } = await H.join(R.base, t.sid, t.invite);
  const old = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/invite`, { dev: t.admin, body: { inviteHash: H.hash(H.rnd(16)) } });
  assert.equal(old.status, 404, 'v1 revised: POST /invite is gone');
  const pin = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/pins`, { dev: t.admin, body: { eph: H.rnd(65) } });
  const newInvite = H.rnd(16);
  const wrap = (mid) => ({ memberId: mid, epoch: 2, eph: H.rnd(65), nonce: H.rnd(12), ct: H.rnd(48) });
  const r = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/rotate`, {
    dev: t.admin, body: { newEpoch: 2, remove: [], ladder: { nonce: H.rnd(12), ct: H.rnd(48) }, wraps: [wrap(bob.mid), wrap(t.admin.mid)], inviteHash: H.hash(newInvite) },
  });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.equal(r.body.epoch, 2);
  assert.equal(r.body.members.length, 2, 'nobody removed');
  assert.equal((await H.join(R.base, t.sid, t.invite)).r.body.error, 'bad_invite', 'old QR or link no longer joins');
  assert.equal((await H.call(R.base, 'POST', '/v1/pins/claim', { body: { pin: pin.body.pin, eph: H.rnd(65) } })).status, 404, 'open PINs cancelled');
  assert.equal((await put(t.sid, H.rnd(16), bob, H.sealed('item', 1))).body.error, 'epoch', 'nothing new under the old key');
  const late = await H.join(R.base, t.sid, newInvite, H.device(), 2);
  assert.equal(late.r.status, 200);
});

async function pinClaim(t) {
  const created = await H.call(R.base, 'POST', `/v1/spaces/${t.sid}/pins`, { dev: t.admin, body: { eph: H.rnd(65) } });
  assert.equal(created.status, 201);
  assert.match(created.body.pin, /^\d{6}$/);
  const claimEph = H.rnd(65);
  const claim = await H.call(R.base, 'POST', '/v1/pins/claim', { body: { pin: created.body.pin, eph: claimEph } });
  assert.equal(claim.status, 200);
  return { created: created.body, claim: claim.body, claimEph };
}
const intro = (c) => H.call(R.base, 'POST', `/v1/pins/${c.claim.inviteId}/intro`, { body: { claim: c.claim.claim, nonce: H.rnd(12), ct: H.rnd(60) } });
const poll = (c, wait = 0) => H.call(R.base, 'GET', `/v1/pins/${c.claim.inviteId}/answer?claim=${c.claim.claim}&wait=${wait}`);
const answer = (t, c, body) => H.call(R.base, 'POST', `/v1/spaces/${t.sid}/pins/${c.created.inviteId}/answer`, { dev: t.admin, body });

test('PIN invites: single use, joiner introduces itself, inviter approves, claimer polls', async () => {
  const t = await H.createTeam(R.base);
  const c = await pinClaim(t);
  assert.equal(c.claim.kind, 'team');
  assert.equal(c.claim.inviteId, c.created.inviteId);
  const deadline = Date.parse(c.claim.expiresAt) - Date.now();
  assert.ok(deadline > 4 * 60000 && deadline <= 5 * 60000, 'claim answers with the approval deadline');
  const second = await H.call(R.base, 'POST', '/v1/pins/claim', { body: { pin: c.created.pin, eph: H.rnd(65) } });
  assert.equal(second.status, 404, 'PIN is single use');
  let info = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: t.admin });
  assert.equal(info.body.pendingClaims.length, 1);
  assert.equal(info.body.pendingClaims[0].eph, c.claimEph);
  assert.equal(info.body.pendingClaims[0].intro, null);
  const badIntro = await H.call(R.base, 'POST', `/v1/pins/${c.claim.inviteId}/intro`, { body: { claim: H.rnd(32), nonce: H.rnd(12), ct: H.rnd(60) } });
  assert.equal(badIntro.status, 404, 'intro needs the claim secret');
  const rev = info.body.rev;
  assert.equal((await intro(c)).status, 200);
  assert.equal((await intro(c)).status, 409, 'one intro per claim');
  info = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: t.admin });
  assert.ok(info.body.rev > rev, 'intro moves rev');
  assert.ok(info.body.pendingClaims[0].intro.ct);
  assert.equal((await poll(c)).status, 204, 'nothing until approved');
  const waiting = poll(c, 5);
  await H.wait(150);
  const ans = { nonce: H.rnd(12), ct: H.rnd(200) };
  assert.equal((await answer(t, c, ans)).status, 200);
  const got = await waiting;
  assert.equal(got.status, 200);
  assert.deepEqual(got.body, ans);
  assert.equal((await poll(c)).status, 404, 'answer is delivered once');
  const wrongClaim = await H.call(R.base, 'GET', `/v1/pins/${c.claim.inviteId}/answer?claim=${H.rnd(32)}`);
  assert.equal(wrongClaim.status, 404);
});

test('PIN invites: a denied joiner is told so, during a long poll or after', async () => {
  const t = await H.createTeam(R.base);
  const c = await pinClaim(t);
  await intro(c);
  const waiting = poll(c, 5);
  await H.wait(150);
  assert.equal((await answer(t, c, { denied: true })).status, 200);
  const got = await waiting;
  assert.equal(got.status, 403);
  assert.equal(got.body.error, 'pin_denied');
  const info = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: t.admin });
  assert.equal(info.body.pendingClaims.length, 0);
  const c2 = await pinClaim(t);
  assert.equal((await answer(t, c2, { denied: true })).status, 200);
  assert.equal((await answer(t, c2, { nonce: H.rnd(12), ct: H.rnd(100) })).status, 200, 'first answer stands');
  assert.equal((await poll(c2)).body.error, 'pin_denied');
  assert.equal((await answer(t, c2, { nonce: H.rnd(12), ct: H.rnd(100) })).status, 404, 'gone once delivered');
  assert.equal((await answer(t, await pinClaim(t), { nonce: 'x' })).status, 400);
});

test('PIN invites: an unanswered claim expires with a clear code', async () => {
  const t = await H.createTeam(R.base);
  const keep = R.cfg.retention.pinApproveMs;
  R.cfg.retention.pinApproveMs = 300;
  try {
    const c = await pinClaim(t);
    await H.wait(400);
    const got = await poll(c);
    assert.equal(got.status, 410);
    assert.equal(got.body.error, 'expired');
    assert.equal((await intro(c)).status, 410);
    assert.equal((await answer(t, c, { nonce: H.rnd(12), ct: H.rnd(100) })).body.error, 'expired');
    const info = await H.call(R.base, 'GET', `/v1/spaces/${t.sid}`, { dev: t.admin });
    assert.equal(info.body.pendingClaims.length, 0);
  } finally { R.cfg.retention.pinApproveMs = keep; }
});

test('CORS is locked to the configured web origin', async () => {
  const ok = await H.call(R.base, 'GET', '/v1/info', { headers: { origin: 'http://allowed.test' } });
  assert.equal(ok.headers.get('access-control-allow-origin'), 'http://allowed.test');
  const pre = await fetch(`${R.base}/v1/spaces`, { method: 'OPTIONS', headers: { origin: 'http://allowed.test', 'access-control-request-method': 'POST' } });
  assert.equal(pre.status, 204);
  assert.match(pre.headers.get('access-control-allow-headers'), /authorization/);
  const evil = await H.call(R.base, 'GET', '/v1/info', { headers: { origin: 'https://evil.example' } });
  assert.equal(evil.status, 403);
  assert.equal(evil.headers.get('access-control-allow-origin'), null);
  const native = await H.call(R.base, 'GET', '/v1/info');
  assert.equal(native.status, 200, 'apps without an Origin header are allowed');
});

test('size limits', async () => {
  const t = await H.createTeam(R.base);
  const big = await put(t.sid, H.rnd(16), t.admin, H.sealed('item', 1, H.iso(), R.cfg.limits.itemBytes + 10));
  assert.equal(big.status, 413);
  const badNonce = await put(t.sid, H.rnd(16), t.admin, { ...H.sealed(), nonce: H.rnd(8) });
  assert.equal(badNonce.status, 400);
});
