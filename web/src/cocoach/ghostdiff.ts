// Port of GhostDiff.kt: a Co-Coach suggestion compared with the drill on the pitch, before anything is applied.
import type { Exercise, G } from '../model/types';
import type { Pt } from '../model/pitch';
import type { Outcome } from './engine';

/** Movement smaller than this (world units) is not shown as a move. */
const MOVE_EPS = 4;

export interface GhostDiff {
  base: G;
  graphic: G;
  outcome: Outcome;
  /** Ids new in the proposal. */
  added: Set<string>;
  /** Ids kept but moved, with where they were. */
  movedFrom: Map<string, Pt>;
  /** Items the proposal drops, and moved items at their old spots, as graphics the renderer can draw faintly. */
  removed: G;
  before: G;
  removedCount: number;
}

export function ghostDiff(base: G, graphic: G, outcome: Outcome): GhostDiff {
  const added = new Set<string>();
  const movedFrom = new Map<string, Pt>();
  const far = (ax: number, ay: number, bx: number, by: number) => Math.hypot(ax - bx, ay - by) > MOVE_EPS;
  const compare = <T extends { id: string }>(now: T[], old: T[], moved: (o: T, n: T) => boolean, was: (o: T) => Pt) => {
    const byId = new Map(old.map((o) => [o.id, o]));
    for (const n of now) {
      const o = byId.get(n.id);
      if (!o) added.add(n.id); else if (moved(o, n)) movedFrom.set(n.id, was(o));
    }
  };
  const spot = (o: { x: number; y: number }): Pt => ({ x: o.x, y: o.y });
  compare(graphic.players, base.players, (o, n) => far(o.x, o.y, n.x, n.y), spot);
  // A ball riding on a player is part of that player; it gets no halo of its own.
  compare(graphic.equipment.filter((e) => !e.attachedToPlayerId), base.equipment, (o, n) => far(o.x, o.y, n.x, n.y) || (o.rotation ?? 0) !== (n.rotation ?? 0), spot);
  compare(graphic.lines, base.lines, (o, n) => far(o.startX, o.startY, n.startX, n.startY) || far(o.endX, o.endY, n.endX, n.endY),
    (o) => ({ x: (o.startX + o.endX) / 2, y: (o.startY + o.endY) / 2 }));
  compare(graphic.zones, base.zones, (o, n) => far(o.x, o.y, n.x, n.y) || far(o.width, o.height, n.width, n.height), (o) => ({ x: o.x + o.width / 2, y: o.y + o.height / 2 }));
  compare(graphic.labels, base.labels, (o, n) => far(o.x, o.y, n.x, n.y) || o.text !== n.text, spot);

  const keep = new Set([graphic.players, graphic.equipment, graphic.lines, graphic.zones, graphic.labels].flatMap((l) => l.map((x) => x.id)));
  const only = (test: (id: string) => boolean): G => ({
    ...base, players: base.players.filter((x) => test(x.id)), equipment: base.equipment.filter((x) => test(x.id)),
    lines: base.lines.filter((x) => test(x.id)), zones: base.zones.filter((x) => test(x.id)), labels: base.labels.filter((x) => test(x.id)),
  });
  const removed = only((id) => !keep.has(id));
  removed.equipment = removed.equipment.filter((e) => !e.attachedToPlayerId || !keep.has(e.attachedToPlayerId));
  const removedCount = removed.players.length + removed.equipment.filter((e) => !e.attachedToPlayerId).length + removed.lines.length + removed.zones.length + removed.labels.length;
  return { base, graphic, outcome, added, movedFrom, removed, before: only((id) => movedFrom.has(id)), removedCount };
}

export const diffChanged = (d: GhostDiff) =>
  d.added.size + d.movedFrom.size + d.removedCount > 0 || d.base.pitch !== d.graphic.pitch || d.base.isHorizontalPitch !== d.graphic.isHorizontalPitch;

export function diffSummary(d: GhostDiff): string {
  const parts = [d.added.size && `${d.added.size} added`, d.movedFrom.size && `${d.movedFrom.size} moved`, d.removedCount && `${d.removedCount} removed`].filter(Boolean);
  return parts.join(' · ') || (diffChanged(d) ? 'Pitch changed' : 'No changes');
}

/** What an exercise can say about itself besides its drawing. */
export type Details = Partial<Omit<Exercise, 'id' | 'graphic' | 'updatedAt' | 'authorId' | 'parentExerciseId'>>;

/** An accepted suggestion fills in details the coach has left empty; it never overwrites their own words. */
export function fillEmptyDetails(mine: Exercise, from: Details): Exercise {
  const out = { ...mine } as Record<string, unknown>;
  for (const [k, v] of Object.entries(from)) {
    const cur = out[k];
    if (cur === undefined || (typeof cur === 'string' && k === 'title' && !cur.trim()) || (Array.isArray(cur) && !cur.length)) out[k] = v;
  }
  return out as unknown as Exercise;
}
