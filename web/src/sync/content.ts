// Does the relay already hold what we tried to write? (SYNC_PROTOCOL 8.1, v1 revised 2026-12-17)
//
// A write whose answer never arrived (the network dropped, the tab closed) is retried with a later updatedAt.
// If the relay meanwhile answers 409 stale, its stored version may simply be that first write. Then nothing
// diverged and no "(conflicted copy)" must appear. Content is compared without the sync fields
// (updatedAt, authorId), after a round trip through the codec, exactly as Android's sameContent does.
import type { Exercise, Session } from '../model/types';
import { decodeFromJson, encodeFile, fileOf } from '../model/codec';
import { stripSync, type Kind } from '../store/library';
import * as C from './crypto';

/** Canonical text of an item's content: codec-normalised, sync fields removed. */
export function contentKey(kind: Kind, data: Session | Exercise): string {
  const file = kind === 'session' ? fileOf.session(data as Session) : fileOf.exercise(data as Exercise);
  const round = decodeFromJson(JSON.parse(encodeFile(file)));
  const payload = (round.session ?? round.exercise)!;
  const bare = stripSync(payload);
  return kind === 'session' ? encodeFile(fileOf.session(bare as Session)) : encodeFile(fileOf.exercise(bare as Exercise));
}

export interface StoredEnvelope {
  id: string; type: string; author: string; epoch: number; updatedAt: string; nonce?: string; ct?: string; deleted?: boolean;
}

/** True when `env` (the relay's current version) decrypts to the same content as `ours`. Any failure means "different". */
export async function relayHoldsSame(R: Uint8Array | null, sid: string, env: StoredEnvelope | undefined, kind: Kind, ours: Session | Exercise): Promise<boolean> {
  try {
    if (!R || !env || env.deleted || !env.nonce || !env.ct || env.type !== 'item') return false;
    const pt = await C.openItem(R, sid, env as Required<StoredEnvelope>);
    const file = decodeFromJson(pt.data);
    const theirs = file.session ?? file.exercise;
    if (!theirs || file.kind !== kind) return false;
    return contentKey(kind, theirs) === contentKey(kind, ours);
  } catch {
    return false;
  }
}
