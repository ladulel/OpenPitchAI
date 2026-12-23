// SYNC_PROTOCOL 8.1 (v1 revised 2026-12-17): a "(conflicted copy)" only on real divergence.
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { decode, encodeFile, fileOf } from '../src/model/codec';
import type { Exercise, Session } from '../src/model/types';
import { stripSync } from '../src/store/library';
import * as C from '../src/sync/crypto';
import { contentKey, relayHoldsSame } from '../src/sync/content';

const sid = C.randomId();
const author = C.randomId();
const R = C.randomBytes(32);
const exercise = decode(readFileSync(join(__dirname, 'fixtures', 'android-exercise-synced.openpitchai'), 'utf8')).exercise!;

/** Seals an item exactly like SyncEngine.send does. */
async function envelope(kind: 'session' | 'exercise', payload: Session | Exercise, updatedAt: string, key = R) {
  const data: any = { ...stripSync(payload), updatedAt, authorId: author };
  const file = kind === 'session' ? fileOf.session(data) : fileOf.exercise(data);
  const plain = { v: 1, type: 'item', data: JSON.parse(encodeFile(file)) };
  const id = C.randomId();
  const sealed = await C.sealItem(key, sid, id, 'item', author, 1, updatedAt, plain);
  return { id, type: 'item', author, epoch: 1, updatedAt, nonce: sealed.nonce, ct: sealed.ct };
}

describe('stale write: does the relay already hold our content?', () => {
  it('same content under another updatedAt is not a conflict (an interrupted write)', async () => {
    const env = await envelope('exercise', exercise, '2026-12-17T10:00:00.000Z');
    const ours = { ...exercise, updatedAt: '2026-12-17T10:00:05.123Z' } as Exercise;
    expect(await relayHoldsSame(R, sid, env, 'exercise', ours)).toBe(true);
  });

  it('sync fields and codec normalisation do not count as changes', () => {
    const withSync = { ...exercise, updatedAt: '2026-12-17T10:00:00.000Z', authorId: 'someone' } as Exercise;
    expect(contentKey('exercise', withSync)).toBe(contentKey('exercise', stripSync(exercise)));
  });

  it('real divergence is a conflict', async () => {
    const env = await envelope('exercise', { ...exercise, title: 'Changed on the other device' } as Exercise, '2026-12-17T10:00:00.000Z');
    expect(await relayHoldsSame(R, sid, env, 'exercise', exercise)).toBe(false);
    const moved = JSON.parse(JSON.stringify(exercise));
    const first = moved.graphic?.players?.[0];
    expect(first, 'fixture has an item to move').toBeTruthy();
    for (const k of ['x', 'cx', 'x1']) if (typeof first[k] === 'number') { first[k] += 7; break; }
    const env2 = await envelope('exercise', moved, '2026-12-17T10:00:00.000Z');
    expect(await relayHoldsSame(R, sid, env2, 'exercise', exercise)).toBe(false);
  });

  it('anything unreadable counts as different (tombstone, wrong key, missing key, other kind)', async () => {
    const env = await envelope('exercise', exercise, '2026-12-17T10:00:00.000Z');
    expect(await relayHoldsSame(R, sid, { ...env, deleted: true, nonce: undefined, ct: undefined }, 'exercise', exercise)).toBe(false);
    expect(await relayHoldsSame(C.randomBytes(32), sid, env, 'exercise', exercise)).toBe(false);
    expect(await relayHoldsSame(null, sid, env, 'exercise', exercise)).toBe(false);
    expect(await relayHoldsSame(R, sid, undefined, 'exercise', exercise)).toBe(false);
    const session: Session = { id: 's1', title: 'Tuesday', exercises: [exercise] } as any;
    const sEnv = await envelope('session', session, '2026-12-17T10:00:00.000Z');
    expect(await relayHoldsSame(R, sid, sEnv, 'exercise', exercise)).toBe(false);
    expect(await relayHoldsSame(R, sid, sEnv, 'session', { ...session, updatedAt: '2026-12-17T11:00:00.000Z' } as Session)).toBe(true);
  });
});
