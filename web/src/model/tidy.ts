// Port of LayoutTidier.tidy and Spacing.enforce (deterministic layout clean-up, "Tidy").
import type { Equipment, G, Line, MeasurementUnit, Player, Team } from './types';
import { TEAMS, UNIT_PER_YARD, UNIT_SHORT } from './types';
import { PitchLayout, ViewTransform, curveMid, pitchArtScale } from './pitch';
import type { Pt } from './pitch';
import type { Bounds } from './ops';
import { isBall, isPlain } from './ops';
import { DENSITY, ITEM, PAWN, TOKENS } from './tokens';

export interface TidyReport {
  graphic: G;
  conesAligned: number; playersAligned: number; linesStraightened: number; arrowsSnapped: number;
  pulledOnPitch: number; playersSpread: number; arrowsRerouted: number; crowdedNote?: string;
}

const plural = (n: number, w: string) => (n === 1 ? `1 ${w}` : `${n} ${w}s`);
export const tidyChanged = (r: TidyReport) =>
  r.conesAligned + r.playersAligned + r.linesStraightened + r.arrowsSnapped + r.pulledOnPitch + r.playersSpread + r.arrowsRerouted > 0;
export function tidySummary(r: TidyReport) {
  const parts: string[] = [];
  if (r.conesAligned) parts.push(`lined up ${plural(r.conesAligned, 'cone')}`);
  if (r.playersAligned) parts.push(`straightened ${plural(r.playersAligned, 'player')} into lines`);
  if (r.arrowsSnapped) parts.push(`reconnected ${plural(r.arrowsSnapped, 'arrow')} to players`);
  if (r.linesStraightened) parts.push(`straightened ${plural(r.linesStraightened, 'line')}`);
  if (r.pulledOnPitch) parts.push(`brought ${plural(r.pulledOnPitch, 'item')} back onto the pitch`);
  if (r.playersSpread) parts.push(`gave ${plural(r.playersSpread, 'player')} room`);
  if (r.arrowsRerouted) parts.push(`bent ${plural(r.arrowsRerouted, 'arrow')} around players`);
  const joined = parts.join(', ');
  const base = parts.length ? joined[0].toUpperCase() + joined.slice(1) + '.' : 'Already tidy: nothing to change.';
  return r.crowdedNote ? `${base} ${r.crowdedNote}` : base;
}

const ALIGN_TOLERANCE_YD = 2, PLAYER_LINE_TOLERANCE_YD = 1.5, ARROW_SNAP_YD = 3, STRAIGHTEN_DEG = 6, EVEN_SPACING_RATIO = 1.6;
const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));
export const bounds = (minX: number, minY: number, maxX: number, maxY: number): Bounds => ({ minX, minY, maxX, maxY, cx: (minX + maxX) / 2, cy: (minY + maxY) / 2 });

function alignAxis(ids: string[], coord: Map<string, number>, other: Map<string, number>, tol: number, snapStep: number, origin: number) {
  if (ids.length < 2) return;
  const sorted = [...ids].sort((a, b) => coord.get(a)! - coord.get(b)!);
  let group = [sorted[0]];
  const flush = () => {
    if (group.length < 2) return;
    const values = group.map((id) => coord.get(id)!);
    let stacked = false;
    for (let i = 0; i < group.length && !stacked; i++) for (let j = i + 1; j < group.length; j++) if (Math.abs(other.get(group[i])! - other.get(group[j])!) < tol) { stacked = true; break; }
    if (Math.max(...values) - Math.min(...values) <= tol * 1.5 && !stacked) {
      let mean = values.reduce((a, b) => a + b, 0) / values.length;
      if (snapStep > 0) mean = origin + Math.round((mean - origin) / snapStep) * snapStep;
      group.forEach((id) => coord.set(id, mean));
    }
  };
  for (let i = 1; i < sorted.length; i++) {
    if (coord.get(sorted[i])! - coord.get(sorted[i - 1])! <= tol) group.push(sorted[i]);
    else { flush(); group = [sorted[i]]; }
  }
  flush();
}

function evenOut(ids: string[], along: Map<string, number>, across: Map<string, number>, minFix: number) {
  const rows = new Map<number, string[]>();
  ids.forEach((id) => { const k = across.get(id)!; rows.set(k, [...(rows.get(k) ?? []), id]); });
  for (const row of rows.values()) {
    if (row.length < 3) continue;
    const sorted = [...row].sort((a, b) => along.get(a)! - along.get(b)!);
    const gaps = sorted.slice(1).map((id, i) => along.get(id)! - along.get(sorted[i])!);
    if (Math.min(...gaps) <= 0 || Math.max(...gaps) / Math.min(...gaps) > EVEN_SPACING_RATIO) continue;
    const first = along.get(sorted[0])!, last = along.get(sorted[sorted.length - 1])!;
    const step = (last - first) / (sorted.length - 1);
    if (gaps.every((gp) => Math.abs(gp - step) < minFix)) continue;
    sorted.forEach((id, i) => along.set(id, first + step * i));
  }
}

function distToSegment(x: number, y: number, ax: number, ay: number, bx: number, by: number) {
  const dx = bx - ax, dy = by - ay, len2 = dx * dx + dy * dy;
  if (len2 <= 1e-6) return Math.hypot(x - ax, y - ay);
  const t = clamp(((x - ax) * dx + (y - ay) * dy) / len2, 0, 1);
  return Math.hypot(x - (ax + t * dx), y - (ay + t * dy));
}

export function drillArea(g: G): Bounds | null {
  const layout = PitchLayout.of(g), upy = layout.upy;
  const zone = g.zones.reduce<G['zones'][number] | null>((best, z) => (!best || z.width * z.height > best.width * best.height ? z : best), null);
  const cones = g.equipment.filter((e) => (e.type === 'CONE' || e.type === 'DISC_MARKER') && !e.attachedToPlayerId);
  let b: Bounds;
  if (zone && zone.width > 4 * upy && zone.height > 4 * upy) b = bounds(zone.x, zone.y, zone.x + zone.width, zone.y + zone.height);
  else if (cones.length >= 3) b = bounds(Math.min(...cones.map((c) => c.x)), Math.min(...cones.map((c) => c.y)), Math.max(...cones.map((c) => c.x)), Math.max(...cones.map((c) => c.y)));
  else return null;
  const c = bounds(Math.max(b.minX, layout.left), Math.max(b.minY, layout.top), Math.min(b.maxX, layout.right), Math.min(b.maxY, layout.bottom));
  return c.maxX - c.minX > 2 * upy && c.maxY - c.minY > 2 * upy ? c : null;
}

// ---- Spacing ----

const MIN_GAP_YD = typeof TOKENS.density?.minGapYd === 'number' ? TOKENS.density.minGapYd : 3;
const MAX_GAP_YD = typeof TOKENS.density?.maxGapYd === 'number' ? TOKENS.density.maxGapYd : 6.5;

export function spacingRules(g: G) {
  const layout = PitchLayout.of(g);
  const tr = ViewTransform.build(layout, DENSITY.REF_W, DENSITY.REF_H, 1, 500, 500);
  const ppy = layout.upy * tr.k;
  const art = pitchArtScale(ppy); // the same shrink the renderer gives big pitches
  // A pawn as drawn: shoulders (x1.05 pawn boost) plus its white rim; then a sliver of grass between two of them.
  const pawnW = 2 * ITEM.PLAYER_R * Math.max(1, PAWN.SHOULDER_W) * art * 1.05 + 3;
  const marker = (pawnW * 1.05) / ppy;
  const gap = clamp(marker, MIN_GAP_YD, MAX_GAP_YD);
  const cone = clamp(((ITEM.PLAYER_R + ITEM.CONE_HALF) * art * 1.05) / ppy, 1.5, gap);
  return { playerGapYd: gap, coneGapYd: cone, lineClearYd: Math.max(1.2, gap * 0.5) };
}

const sizeIn = (yd: number, unit: MeasurementUnit) => Math.round(yd * UNIT_PER_YARD[unit]);
const inside = (b: Bounds, x: number, y: number, slack: number) => x >= b.minX - slack && x <= b.maxX + slack && y >= b.minY - slack && y <= b.maxY + slack;

function closestPair(subject: Player[], all: Player[]): number | null {
  let best: number | null = null;
  for (const a of subject) for (const b of all) if (a.id !== b.id) { const d = Math.hypot(a.x - b.x, a.y - b.y); if (best === null || d < best) best = d; }
  return best;
}

function point(l: Line, t: number, cx = l.controlX, cy = l.controlY): Pt {
  const u = 1 - t;
  if (cx === undefined || cy === undefined) return { x: l.startX + (l.endX - l.startX) * t, y: l.startY + (l.endY - l.startY) * t };
  return { x: u * u * l.startX + 2 * u * t * cx + t * t * l.endX, y: u * u * l.startY + 2 * u * t * cy + t * t * l.endY };
}
const endsOf = (g: G, l: Line, gap: number) =>
  new Set(g.players.filter((p) => Math.hypot(p.x - l.startX, p.y - l.startY) < gap * 0.6 || Math.hypot(p.x - l.endX, p.y - l.endY) < gap * 0.6).map((p) => p.id));
function clearance(g: G, l: Line, skip: Set<string>, cx?: number, cy?: number): [Player | null, number] {
  let worst: Player | null = null, best = Infinity;
  for (const p of g.players) {
    if (skip.has(p.id)) continue;
    for (let k = 1; k <= 24; k++) { const q = point(l, k / 25, cx, cy); const d = Math.hypot(q.x - p.x, q.y - p.y); if (d < best) { best = d; worst = p; } }
  }
  return [worst, best];
}
function blockerOf(g: G, l: Line, clear: number, gap: number): Player | null {
  const [p, d] = clearance(g, l, endsOf(g, l, gap), l.controlX, l.controlY);
  return p && d < clear ? p : null;
}
function bendAround(g: G, l: Line, blocker: Player, clear: number, gap: number): Line | null {
  const dx = l.endX - l.startX, dy = l.endY - l.startY, len = Math.hypot(dx, dy);
  if (len < 1) return null;
  const nx = -dy / len, ny = dx / len, mx = (l.startX + l.endX) / 2, my = (l.startY + l.endY) / 2;
  const side = (blocker.x - mx) * nx + (blocker.y - my) * ny > 0 ? -1 : 1;
  const skip = endsOf(g, l, gap);
  for (let step = 1; step <= 10; step++) {
    const dev = clear * 0.75 * step;
    for (const s of [side, -side]) {
      const cx = mx + nx * s * dev * 2, cy = my + ny * s * dev * 2;
      if (cx < 0 || cx > 1000 || cy < 0 || cy > 1000) continue;
      if (clearance(g, l, skip, cx, cy)[1] >= clear) return { ...l, controlX: cx, controlY: cy };
    }
  }
  return null;
}

export interface SpacingReport { spread: number; rerouted: number; crowded: boolean; note?: string }

export function enforceSpacing(g: G, movable: Set<string> | null = null, reroute: Set<string> | null = null, area: Bounds | null = drillArea(g), widened = false): [G, SpacingReport] {
  if (!g.players.length && !g.lines.length) return [g, { spread: 0, rerouted: 0, crowded: false }];
  const layout = PitchLayout.of(g), upy = layout.upy, r = spacingRules(g);
  const gap = r.playerGapYd * upy, inset = 0.5 * upy;
  const pitch = bounds(layout.left + inset, layout.top + inset, layout.right - inset, layout.bottom - inset);
  const n = g.players.length;
  const xs = g.players.map((p) => p.x), ys = g.players.map((p) => p.y);
  const can = g.players.map((p) => !movable || movable.has(p.id));
  const bound = g.players.map((_, i) => (area && inside(area, xs[i], ys[i], upy)
    ? bounds(Math.max(area.minX - upy, pitch.minX), Math.max(area.minY - upy, pitch.minY), Math.min(area.maxX + upy, pitch.maxX), Math.min(area.maxY + upy, pitch.maxY))
    : pitch));
  const obstacles = g.equipment.filter((e) => !e.attachedToPlayerId && !isBall(e) && e.type !== 'AGILITY_LADDER');
  const need = (e: Equipment, p: Player) => {
    if (p.team === 'GOALKEEPER' && (e.type === 'GOAL_FULL' || e.type === 'GOAL_MINI')) return 0;
    const extra = e.type === 'GOAL_FULL' ? 4 : e.type === 'GOAL_MINI' ? 1.5 : e.type === 'HURDLE' ? 1.25 : e.type === 'REBOUNDER' ? 1.5 : e.type === 'MANNEQUIN' || e.type === 'COACH' ? 0.5 : 0;
    return r.coneGapYd * upy + extra * upy * 0.8;
  };
  const cx = area ? (area.minX + area.maxX) / 2 : (layout.left + layout.right) / 2;
  const cy = area ? (area.minY + area.maxY) / 2 : (layout.top + layout.bottom) / 2;
  for (let round = 0; round < 120; round++) {
    let worst = 0;
    for (let i = 0; i < n; i++) for (let j = i + 1; j < n; j++) {
      if (!can[i] && !can[j]) continue;
      let dx = xs[j] - xs[i], dy = ys[j] - ys[i], d = Math.hypot(dx, dy);
      if (d >= gap) continue;
      if (d < 0.01 * upy) { const a = i * 2.399963 + j * 0.7; dx = Math.cos(a); dy = Math.sin(a); d = 1; }
      const push = gap - Math.max(0, Math.hypot(xs[j] - xs[i], ys[j] - ys[i]));
      worst = Math.max(worst, push);
      const ux = dx / d, uy = dy / d;
      const [wi, wj] = can[i] && can[j] ? [0.5, 0.5] : can[i] ? [1, 0] : [0, 1];
      xs[i] -= ux * push * wi; ys[i] -= uy * push * wi;
      xs[j] += ux * push * wj; ys[j] += uy * push * wj;
    }
    for (let i = 0; i < n; i++) {
      if (!can[i]) continue;
      const p = g.players[i];
      for (const e of obstacles) {
        const req = need(e, p);
        if (req <= 0) continue;
        let dx = xs[i] - e.x, dy = ys[i] - e.y, d = Math.hypot(dx, dy);
        if (d >= req) continue;
        if (d < 0.01 * upy) { dx = xs[i] - cx; dy = ys[i] - cy; d = Math.hypot(dx, dy); if (d < 0.01) { dx = 0; dy = 1; d = 1; } }
        const push = req - Math.hypot(xs[i] - e.x, ys[i] - e.y);
        worst = Math.max(worst, push);
        xs[i] += (dx / d) * push; ys[i] += (dy / d) * push;
      }
      const b = bound[i];
      xs[i] = clamp(xs[i], b.minX, b.maxX); ys[i] = clamp(ys[i], b.minY, b.maxY);
    }
    if (worst < 0.02 * upy) break;
  }
  if (movable && !widened) {
    const stuck: number[] = [];
    for (let i = 0; i < n; i++) if (can[i] && g.players.some((_, j) => j !== i && Math.hypot(xs[j] - xs[i], ys[j] - ys[i]) < gap * 0.9)) stuck.push(i);
    if (stuck.length) {
      const near = g.players.filter((p) => stuck.some((i) => Math.hypot(p.x - xs[i], p.y - ys[i]) < gap * 1.6)).map((p) => p.id);
      return enforceSpacing(g, new Set([...movable, ...near]), reroute, area, true);
    }
  }
  const delta = new Map<string, Pt>();
  let spread = 0;
  g.players.forEach((p, i) => {
    const dx = xs[i] - p.x, dy = ys[i] - p.y;
    if (Math.abs(dx) > 0.01 || Math.abs(dy) > 0.01) delta.set(p.id, { x: dx, y: dy });
    if (Math.hypot(dx, dy) > 0.3 * upy) spread++;
  });
  const players = g.players.map((p, i) => (delta.has(p.id) ? { ...p, x: xs[i], y: ys[i] } : p));
  const equipment = g.equipment.map((e) => {
    const d = e.attachedToPlayerId ? delta.get(e.attachedToPlayerId) : undefined;
    return d ? { ...e, x: clamp(e.x + d.x, 0, 1000), y: clamp(e.y + d.y, 0, 1000) } : e;
  });
  const owner = 1.2 * upy;
  const shiftAt = (x: number, y: number): Pt | undefined => {
    let best: Player | null = null, bd = Infinity;
    for (const p of g.players) if (delta.has(p.id)) { const d = Math.hypot(p.x - x, p.y - y); if (d <= owner && d < bd) { bd = d; best = p; } }
    return best ? delta.get(best.id) : undefined;
  };
  let lines = g.lines.map((l) => {
    const ds = shiftAt(l.startX, l.startY), de = shiftAt(l.endX, l.endY);
    if (!ds && !de) return l;
    const sx = ds?.x ?? 0, sy = ds?.y ?? 0, ex = de?.x ?? 0, ey = de?.y ?? 0;
    return {
      ...l, startX: l.startX + sx, startY: l.startY + sy, endX: l.endX + ex, endY: l.endY + ey,
      controlX: l.controlX === undefined ? undefined : l.controlX + (sx + ex) / 2, controlY: l.controlY === undefined ? undefined : l.controlY + (sy + ey) / 2,
    };
  });
  let out: G = { ...g, players, equipment, lines };
  let rerouted = 0;
  const clear = r.lineClearYd * upy;
  lines = out.lines.map((l) => {
    if (reroute && !reroute.has(l.id)) return l;
    const b = blockerOf(out, l, clear, gap);
    if (!b) return l;
    const bent = bendAround(out, l, b, clear, gap);
    if (bent) { rerouted++; return bent; }
    return l;
  });
  out = { ...out, lines };
  let crowded = false;
  let note: string | undefined;
  const u = g.displayUnit, us = UNIT_SHORT[u];
  const boxed = g.players.some((_, i) => area && bound[i] !== pitch && can[i]);
  if (area && boxed) {
    const wYd = (area.maxX - area.minX) / upy, hYd = (area.maxY - area.minY) / upy;
    const cap = (Math.floor(wYd / r.playerGapYd) + 1) * (Math.floor(hYd / (r.playerGapYd * 0.866)) + 1);
    const inArea = bound.filter((b) => b !== pitch).length;
    if (inArea > cap) {
      crowded = true;
      note = `Tight for space: ${inArea} players in ${sizeIn(wYd, u)} x ${sizeIn(hYd, u)} ${us} can't keep ${sizeIn(r.playerGapYd, u)} ${us} apart. A bigger area or fewer players would read better.`;
    }
  }
  if (!crowded) {
    const tight = closestPair(out.players.filter((p) => !movable || movable.has(p.id) || out.players.length < 2), out.players);
    if (tight !== null && tight < 0.85 * gap) {
      crowded = true;
      note = `Tight for space: some players stand closer than ${sizeIn(r.playerGapYd, u)} ${us}. A bigger area or fewer players would read better.`;
    }
  }
  return [out, { spread, rerouted, crowded, note }];
}

// ---- Tidy ----

export function tidy(g: G): TidyReport {
  const layout = PitchLayout.of(g), upy = layout.upy, eps = 0.05 * upy;
  const markerTypes = new Set(['CONE', 'DISC_MARKER', 'POLE']);
  const markers = g.equipment.filter((e) => markerTypes.has(e.type) && !e.attachedToPlayerId);
  const mx = new Map<string, number>(), my = new Map<string, number>();
  markers.forEach((m) => { mx.set(m.id, m.x); my.set(m.id, m.y); });
  const mids = markers.map((m) => m.id);
  alignAxis(mids, my, mx, ALIGN_TOLERANCE_YD * upy, 0.5 * upy, layout.top);
  alignAxis(mids, mx, my, ALIGN_TOLERANCE_YD * upy, 0.5 * upy, layout.left);
  evenOut(mids, mx, my, 0.25 * upy);
  evenOut(mids, my, mx, 0.25 * upy);

  const px = new Map<string, number>(), py = new Map<string, number>();
  g.players.forEach((p) => { px.set(p.id, p.x); py.set(p.id, p.y); });
  const depth = g.isHorizontalPitch ? px : py, across = g.isHorizontalPitch ? py : px;
  for (const team of TEAMS as Team[]) {
    if (team === 'GOALKEEPER') continue;
    alignAxis(g.players.filter((p) => p.team === team).map((p) => p.id), depth, across, PLAYER_LINE_TOLERANCE_YD * upy, 0, 0);
  }
  [...new Set(g.players.map((p) => p.linkedUnitId).filter((u): u is string => !!u))].forEach((unit) =>
    alignAxis(g.players.filter((p) => p.linkedUnitId === unit).map((p) => p.id), depth, across, ALIGN_TOLERANCE_YD * upy, 0, 0));

  const inset = 0.5 * upy;
  let pulled = 0;
  const inX = (v: number) => clamp(v, layout.left + inset, layout.right - inset);
  const inY = (v: number) => clamp(v, layout.top + inset, layout.bottom - inset);
  for (const [xm, ym] of [[px, py], [mx, my]] as const) {
    for (const id of [...xm.keys()]) {
      const nx = inX(xm.get(id)!), ny = inY(ym.get(id)!);
      if (Math.abs(nx - xm.get(id)!) > eps || Math.abs(ny - ym.get(id)!) > eps) pulled++;
      xm.set(id, nx); ym.set(id, ny);
    }
  }
  const players = g.players.map((p) => ({ ...p, x: px.get(p.id)!, y: py.get(p.id)! }));
  const equipment = g.equipment.map((e) => {
    const owner = e.attachedToPlayerId ? g.players.find((p) => p.id === e.attachedToPlayerId) : undefined;
    if (owner) return { ...e, x: clamp(e.x + px.get(owner.id)! - owner.x, 0, 1000), y: clamp(e.y + py.get(owner.id)! - owner.y, 0, 1000) };
    if (mx.has(e.id)) return { ...e, x: mx.get(e.id)!, y: my.get(e.id)! };
    return e;
  });
  const conesAligned = markers.filter((m) => Math.abs(mx.get(m.id)! - m.x) > eps || Math.abs(my.get(m.id)! - m.y) > eps).length;
  const playersAligned = g.players.filter((p) => Math.abs(px.get(p.id)! - p.x) > eps || Math.abs(py.get(p.id)! - p.y) > eps).length;

  let snapped = 0, straightened = 0;
  const snapR = ARROW_SNAP_YD * upy, attached = 0.6 * upy;
  const ownerOf = (x: number, y: number, radius: number) => {
    let best: Player | null = null, bd = Infinity;
    for (const p of g.players) { const d = Math.hypot(p.x - x, p.y - y); if (d <= radius && d < bd) { bd = d; best = p; } }
    return best as Player | null;
  };
  const lines = g.lines.map((l) => {
    let sx = l.startX, sy = l.startY, ex = l.endX, ey = l.endY, startFixed = false, endFixed = false;
    // A plain line (boundary, offside line, gate) is a marking: it never reattaches to a player.
    const plain = isPlain(l);
    const so = plain ? null : ownerOf(l.startX, l.startY, snapR);
    if (so) { if (Math.hypot(so.x - l.startX, so.y - l.startY) > attached) snapped++; sx = px.get(so.id)!; sy = py.get(so.id)!; startFixed = true; }
    const endSnaps = l.style === 'SOLID_PASS' || l.style === 'TRANSITION_COUNTER';
    const eo = plain ? null : ownerOf(l.endX, l.endY, endSnaps ? snapR : attached);
    if (eo && Math.hypot(eo.x - sx, eo.y - sy) > attached) {
      if (Math.hypot(eo.x - l.endX, eo.y - l.endY) > attached) snapped++;
      ex = px.get(eo.id)!; ey = py.get(eo.id)!; endFixed = true;
    }
    let cx = l.controlX, cy = l.controlY;
    if (cx !== undefined && cy !== undefined) {
      cx += (sx - l.startX + (ex - l.endX)) / 2; cy += (sy - l.startY + (ey - l.endY)) / 2;
      const mid = curveMid({ ...l, startX: sx, startY: sy, endX: ex, endY: ey, controlX: cx, controlY: cy });
      if (distToSegment(mid.x, mid.y, sx, sy, ex, ey) < 0.4 * upy) { cx = undefined; cy = undefined; straightened++; }
    } else if (!(startFixed && endFixed)) {
      const deg = (Math.atan2(ey - sy, ex - sx) * 180) / Math.PI;
      const off = ((deg % 90) + 90) % 90;
      const nearSquare = off < STRAIGHTEN_DEG || off > 90 - STRAIGHTEN_DEG;
      if (nearSquare && off > 0.3 && off < 89.7) {
        const horizontal = Math.abs(ex - sx) >= Math.abs(ey - sy);
        if (!endFixed) { if (horizontal) ey = sy; else ex = sx; } else { if (horizontal) sy = ey; else sx = ex; }
        straightened++;
      }
    }
    return { ...l, startX: sx, startY: sy, endX: ex, endY: ey, controlX: cx, controlY: cy };
  });
  const clampAll = (v: number) => clamp(Number.isFinite(v) ? v : 500, 0, 1000);
  const sanitized: G = {
    ...g, players: players.map((p) => ({ ...p, x: clampAll(p.x), y: clampAll(p.y) })),
    equipment: equipment.map((e) => ({ ...e, x: clampAll(e.x), y: clampAll(e.y) })),
    lines: lines.map((l) => ({
      ...l, startX: clampAll(l.startX), startY: clampAll(l.startY), endX: clampAll(l.endX), endY: clampAll(l.endY),
      controlX: l.controlX === undefined ? undefined : clampAll(l.controlX), controlY: l.controlY === undefined ? undefined : clampAll(l.controlY),
    })),
  };
  const [spaced, sp] = enforceSpacing(sanitized);
  return {
    graphic: spaced, playersSpread: sp.spread, arrowsRerouted: sp.rerouted, crowdedNote: sp.note,
    conesAligned, playersAligned, linesStraightened: straightened, arrowsSnapped: snapped, pulledOnPitch: pulled,
  };
}
