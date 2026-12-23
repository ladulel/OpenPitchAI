// Port of GraphicOps.kt: pure edits on the editor graphic (every function returns a new object).
import type { ElementKind, LineHandle, Pt } from './pitch';
import { PitchLayout, curveMid, fitUnitsPerYard, specOf } from './pitch';
import type { Equipment, EquipmentType, G, Kit, Line, LineStyle, Player, PitchPreset, Team, ZoneShape, Label, Zone } from './types';
import { LINE_STYLES } from './types';
import { newId } from './ids';
import { GESTURES, LINES, TOKENS } from './tokens';

export const WORLD = 1000;
const CLONE_OFFSET = 36;

export const Palette = {
  HOME: '#2563EB', AWAY: '#FACC15', NEUTRAL: '#FFFFFF', GOALKEEPER: '#7C3AED', CONE: '#F97316', DISC: '#FACC15', SHOT: '#FF5A5F',
  KITS: ['#2563EB', '#FACC15', '#FFFFFF', '#F97316', '#7C3AED', '#DC2626'],
  MARKUP: ['#FFFFFF', '#FACC15', '#F97316', '#DC2626', '#2563EB', '#7C3AED', '#22D3EE', '#0F172A'],
  INTENSITY: ['#38BDF8', '#6366F1', '#F97316'],
  CONES: ['#F97316', '#FACC15', '#2563EB', '#DC2626'],
};

const styleTok = (s: LineStyle) => TOKENS.lines?.styles?.[s] ?? {};
export const lineDefaultColor = (s: LineStyle): string =>
  styleTok(s).defaultColor ?? { SOLID_PASS: '#FFFFFF', DASHED_RUN: '#FACC15', SNAKED_DRIBBLE: '#FFFFFF', TRANSITION_COUNTER: '#F97316', SHOT: Palette.SHOT }[s];
export const defaultStroke = (s: LineStyle): number =>
  styleTok(s).strokeWidth ?? { SOLID_PASS: 4, DASHED_RUN: 4, SNAKED_DRIBBLE: 4, TRANSITION_COUNTER: 6, SHOT: 12 }[s];
export const LINE_LABEL: Record<LineStyle, string> = { SOLID_PASS: 'Pass', DASHED_RUN: 'Run', SNAKED_DRIBBLE: 'Dribble', TRANSITION_COUNTER: 'Counter', SHOT: 'Shot' };

/** Colour of the plain "Line" tool: cyan, clearly apart from the white pitch markings and every pass/run/shot colour. */
export const PLAIN_LINE = LINES.PLAIN_COLOR;
/**
 * A plain line (no arrowhead) is an ordinary stored line with hasArrow = false and style SOLID_PASS (solid) or
 * DASHED_RUN (dashed); a dribble, shot or counter without an arrowhead stays that style (SessionModels.kt isPlain).
 */
export const isPlain = (l: Line): boolean => l.hasArrow === false && (l.style === 'SOLID_PASS' || l.style === 'DASHED_RUN');
export const lineDefaultColorFor = (style: LineStyle, plain = false): string => (plain ? PLAIN_LINE : lineDefaultColor(style));

const coord = (v: number) => Math.min(WORLD, Math.max(0, v));
const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));
export const isBall = (e: Equipment) => e.type === 'BALL';

export interface Bounds { minX: number; minY: number; maxX: number; maxY: number; cx: number; cy: number }

export function wrap(deg: number) {
  let a = deg % 360;
  if (a > 180) a -= 360;
  if (a <= -180) a += 360;
  return a;
}

export function kindOf(g: G, id: string): ElementKind | null {
  if (g.players.some((x) => x.id === id)) return 'PLAYER';
  if (g.equipment.some((x) => x.id === id)) return 'EQUIPMENT';
  if (g.lines.some((x) => x.id === id)) return 'LINE';
  if (g.zones.some((x) => x.id === id)) return 'ZONE';
  if (g.labels.some((x) => x.id === id)) return 'LABEL';
  return null;
}
export const existingIds = (g: G, ids: Set<string>) => new Set([...ids].filter((id) => kindOf(g, id) !== null));
export const itemCount = (g: G) => g.players.length + g.equipment.length + g.lines.length + g.zones.length + g.labels.length;

// ---- creation ----

export function nextPlayerLabel(g: G, team: Team) {
  const used = new Set(g.players.filter((p) => p.team === team).map((p) => (/^-?\d+$/.test(p.label) ? parseInt(p.label, 10) : NaN)).filter((n) => !isNaN(n)));
  let n = 1;
  while (used.has(n)) n++;
  return String(n);
}

export function addPlayer(g: G, team: Team, x: number, y: number): [G, string] {
  const p: Player = { id: newId('p'), x: coord(x), y: coord(y), team, label: nextPlayerLabel(g, team) };
  return [{ ...g, players: [...g.players, p] }, p.id];
}

export function addEquipment(g: G, type: EquipmentType, x: number, y: number, colorHex?: string, rotation = 0): [G, string] {
  const e: Equipment = { id: newId('e'), type, x: coord(x), y: coord(y), colorHex, rotation };
  return [{ ...g, equipment: [...g.equipment, e] }, e.id];
}

export function addLine(g: G, style: LineStyle, sx: number, sy: number, ex: number, ey: number, colorHex?: string, autoNumber = false, hasArrow = true): [G, string] {
  const seq = autoNumber ? Math.min(99, Math.max(0, ...g.lines.map((l) => l.sequenceNumber ?? 0)) + 1) : undefined;
  const l: Line = { id: newId('l'), style, startX: coord(sx), startY: coord(sy), endX: coord(ex), endY: coord(ey), colorHex, sequenceNumber: seq, strokeWidth: hasArrow ? defaultStroke(style) : LINES.PLAIN_STROKE };
  if (!hasArrow) l.hasArrow = false;
  return [{ ...g, lines: [...g.lines, l] }, l.id];
}

export function addZone(g: G, shape: ZoneShape, x0: number, y0: number, x1: number, y1: number, colorHex?: string): [G, string] {
  const left = coord(Math.min(x0, x1)), top = coord(Math.min(y0, y1));
  const z: Zone = {
    id: newId('z'), shape, x: left, y: top,
    width: Math.max(1, clamp(Math.abs(x1 - x0), 1, WORLD - left)),
    height: Math.max(1, clamp(Math.abs(y1 - y0), 1, WORLD - top)), colorHex,
  };
  return [{ ...g, zones: [...g.zones, z] }, z.id];
}

export function addLabel(g: G, x: number, y: number, text: string): [G, string] {
  const l: Label = { id: newId('t'), x: coord(x), y: coord(y), text: text.slice(0, 200) };
  return [{ ...g, labels: [...g.labels, l] }, l.id];
}

export function addConeBox(g: G, x0: number, y0: number, x1: number, y1: number, colorHex?: string): [G, string[]] {
  const cones: Equipment[] = [[x0, y0], [x1, y0], [x1, y1], [x0, y1]].map(([x, y]) => ({ id: newId('e'), type: 'CONE', x: coord(x), y: coord(y), colorHex }));
  return [{ ...g, equipment: [...g.equipment, ...cones] }, cones.map((c) => c.id)];
}

export const goalRotationFor = (horizontal: boolean, x: number, y: number) =>
  horizontal ? (x <= WORLD / 2 ? -90 : 90) : (y <= WORLD / 2 ? 0 : 180);

export function expandUnits(g: G, ids: Set<string>) {
  const units = new Set(g.players.filter((p) => ids.has(p.id) && p.linkedUnitId).map((p) => p.linkedUnitId!));
  if (!units.size) return ids;
  return new Set([...ids, ...g.players.filter((p) => p.linkedUnitId && units.has(p.linkedUnitId)).map((p) => p.id)]);
}

export const setPlayerLabel = (g: G, id: string, label: string): G =>
  ({ ...g, players: g.players.map((p) => (p.id === id ? { ...p, label: label.trim().slice(0, 12) } : p)) });
export const setZoneShape = (g: G, ids: Set<string>, shape: ZoneShape): G =>
  ({ ...g, zones: g.zones.map((z) => (ids.has(z.id) ? { ...z, shape } : z)) });

// ---- geometry ----

export function anchorOf(g: G, id: string): Pt | null {
  const p = g.players.find((x) => x.id === id) ?? g.equipment.find((x) => x.id === id) ?? g.labels.find((x) => x.id === id);
  if (p) return { x: p.x, y: p.y };
  const z = g.zones.find((x) => x.id === id);
  if (z) return { x: z.x + z.width / 2, y: z.y + z.height / 2 };
  const l = g.lines.find((x) => x.id === id);
  if (l) return { x: (l.startX + l.endX) / 2, y: (l.startY + l.endY) / 2 };
  return null;
}

export function boundsOf(g: G, ids: Set<string>): Bounds | null {
  let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity, any = false;
  const add = (x: number, y: number) => { any = true; minX = Math.min(minX, x); maxX = Math.max(maxX, x); minY = Math.min(minY, y); maxY = Math.max(maxY, y); };
  g.players.forEach((p) => ids.has(p.id) && add(p.x, p.y));
  g.equipment.forEach((p) => ids.has(p.id) && add(p.x, p.y));
  g.labels.forEach((p) => ids.has(p.id) && add(p.x, p.y));
  g.lines.forEach((l) => {
    if (!ids.has(l.id)) return;
    add(l.startX, l.startY); add(l.endX, l.endY);
    if (l.controlX !== undefined && l.controlY !== undefined) add(l.controlX, l.controlY);
  });
  g.zones.forEach((z) => { if (ids.has(z.id)) { add(z.x, z.y); add(z.x + z.width, z.y + z.height); } });
  return any ? { minX, minY, maxX, maxY, cx: (minX + maxX) / 2, cy: (minY + maxY) / 2 } : null;
}

// ---- move ----

export function move(g: G, ids: Set<string>, dx: number, dy: number): G {
  if (!ids.size) return g;
  const movingPlayers = new Set(g.players.filter((p) => ids.has(p.id)).map((p) => p.id));
  const follow = g.equipment.filter((e) => isBall(e) && e.attachedToPlayerId && movingPlayers.has(e.attachedToPlayerId)).map((e) => e.id);
  const all = new Set([...ids, ...follow]);
  const b = boundsOf(g, all);
  if (!b) return g;
  const cdx = clamp(dx, -b.minX, WORLD - b.maxX), cdy = clamp(dy, -b.minY, WORLD - b.maxY);
  return {
    ...g,
    players: g.players.map((p) => (all.has(p.id) ? { ...p, x: p.x + cdx, y: p.y + cdy } : p)),
    equipment: g.equipment.map((e) => {
      if (!all.has(e.id)) return e;
      if (isBall(e) && ids.has(e.id) && !(e.attachedToPlayerId && movingPlayers.has(e.attachedToPlayerId))) {
        return { ...e, x: e.x + cdx, y: e.y + cdy, attachedToPlayerId: undefined };
      }
      return { ...e, x: e.x + cdx, y: e.y + cdy };
    }),
    labels: g.labels.map((t) => (all.has(t.id) ? { ...t, x: t.x + cdx, y: t.y + cdy } : t)),
    lines: g.lines.map((l) => (!all.has(l.id) ? l : {
      ...l, startX: l.startX + cdx, startY: l.startY + cdy, endX: l.endX + cdx, endY: l.endY + cdy,
      controlX: l.controlX === undefined ? undefined : l.controlX + cdx, controlY: l.controlY === undefined ? undefined : l.controlY + cdy,
    })),
    zones: g.zones.map((z) => (all.has(z.id) && !z.isLocked ? { ...z, x: z.x + cdx, y: z.y + cdy } : z)),
  };
}

export function setPosition(g: G, id: string, x: number, y: number): G {
  const a = anchorOf(g, id);
  return a ? move(g, new Set([id]), x - a.x, y - a.y) : g;
}

export { curveMid };

export function moveLineHandle(g: G, lineId: string, handle: LineHandle, x: number, y: number): G {
  return {
    ...g,
    lines: g.lines.map((l) => {
      if (l.id !== lineId) return l;
      if (handle === 'START') return { ...l, startX: coord(x), startY: coord(y) };
      if (handle === 'END') return { ...l, endX: coord(x), endY: coord(y) };
      const mx = (l.startX + l.endX) / 2, my = (l.startY + l.endY) / 2;
      if (Math.hypot(x - mx, y - my) < 6) return { ...l, controlX: undefined, controlY: undefined };
      return { ...l, controlX: coord(2 * x - mx), controlY: coord(2 * y - my) };
    }),
  };
}

export function resizeZone(g: G, zoneId: string, corner: number, x: number, y: number): G {
  return {
    ...g,
    zones: g.zones.map((z) => {
      if (z.id !== zoneId) return z;
      const fixedX = corner === 0 || corner === 3 ? z.x + z.width : z.x;
      const fixedY = corner === 0 || corner === 1 ? z.y + z.height : z.y;
      const nx = coord(x), ny = coord(y);
      return { ...z, x: Math.min(nx, fixedX), y: Math.min(ny, fixedY), width: Math.max(Math.abs(nx - fixedX), 4), height: Math.max(Math.abs(ny - fixedY), 4) };
    }),
  };
}

// ---- delete / clear / duplicate ----

export function normalizeUnits(g: G): G {
  const counts = new Map<string, number>();
  g.players.forEach((p) => p.linkedUnitId && counts.set(p.linkedUnitId, (counts.get(p.linkedUnitId) ?? 0) + 1));
  if ([...counts.values()].every((n) => n >= 2)) return g;
  return { ...g, players: g.players.map((p) => (p.linkedUnitId && (counts.get(p.linkedUnitId) ?? 0) < 2 ? { ...p, linkedUnitId: undefined } : p)) };
}

export function del(g: G, ids: Set<string>): G {
  if (!ids.size) return g;
  const removed = new Set(g.players.filter((p) => ids.has(p.id)).map((p) => p.id));
  return normalizeUnits({
    ...g,
    players: g.players.filter((p) => !ids.has(p.id)),
    equipment: g.equipment.filter((e) => !ids.has(e.id)).map((e) => (e.attachedToPlayerId && removed.has(e.attachedToPlayerId) ? { ...e, attachedToPlayerId: undefined } : e)),
    lines: g.lines.filter((x) => !ids.has(x.id)),
    zones: g.zones.filter((x) => !ids.has(x.id)),
    labels: g.labels.filter((x) => !ids.has(x.id)),
  });
}

export const clear = (g: G): G => ({ ...g, players: [], equipment: [], lines: [], zones: [], labels: [] });

export function duplicate(g: G, ids: Set<string>): [G, Set<string>] {
  const b = ids.size ? boundsOf(g, ids) : null;
  if (!b) return [g, new Set()];
  const dx = b.maxX + CLONE_OFFSET <= WORLD ? CLONE_OFFSET : -CLONE_OFFSET;
  const dy = b.maxY + CLONE_OFFSET <= WORLD ? CLONE_OFFSET : -CLONE_OFFSET;
  const idMap = new Map<string, string>(), unitMap = new Map<string, string>();
  let work = g;
  const out = new Set<string>();
  for (const p of g.players.filter((x) => ids.has(x.id))) {
    let unit: string | undefined;
    if (p.linkedUnitId) { if (!unitMap.has(p.linkedUnitId)) unitMap.set(p.linkedUnitId, newId('u')); unit = unitMap.get(p.linkedUnitId); }
    const c: Player = { ...p, id: newId('p'), x: coord(p.x + dx), y: coord(p.y + dy), label: nextPlayerLabel(work, p.team), linkedUnitId: unit };
    idMap.set(p.id, c.id); out.add(c.id);
    work = { ...work, players: [...work.players, c] };
  }
  for (const e of g.equipment.filter((x) => ids.has(x.id))) {
    const c: Equipment = { ...e, id: newId('e'), x: coord(e.x + dx), y: coord(e.y + dy), attachedToPlayerId: e.attachedToPlayerId ? idMap.get(e.attachedToPlayerId) : undefined };
    out.add(c.id); work = { ...work, equipment: [...work.equipment, c] };
  }
  for (const l of g.lines.filter((x) => ids.has(x.id))) {
    const c: Line = {
      ...l, id: newId('l'), startX: coord(l.startX + dx), startY: coord(l.startY + dy), endX: coord(l.endX + dx), endY: coord(l.endY + dy),
      controlX: l.controlX === undefined ? undefined : coord(l.controlX + dx), controlY: l.controlY === undefined ? undefined : coord(l.controlY + dy), sequenceNumber: undefined,
    };
    out.add(c.id); work = { ...work, lines: [...work.lines, c] };
  }
  for (const z of g.zones.filter((x) => ids.has(x.id))) {
    const c: Zone = { ...z, id: newId('z'), x: coord(z.x + dx), y: coord(z.y + dy), isLocked: false };
    out.add(c.id); work = { ...work, zones: [...work.zones, c] };
  }
  for (const t of g.labels.filter((x) => ids.has(x.id))) {
    const c: Label = { ...t, id: newId('t'), x: coord(t.x + dx), y: coord(t.y + dy) };
    out.add(c.id); work = { ...work, labels: [...work.labels, c] };
  }
  return [normalizeUnits(work), out];
}

// ---- units / balls ----

export function linkUnit(g: G, ids: Set<string>): G {
  const unit = newId('u');
  return { ...g, players: g.players.map((p) => (ids.has(p.id) ? { ...p, linkedUnitId: unit } : p)) };
}
export const unlink = (g: G, ids: Set<string>): G =>
  normalizeUnits({ ...g, players: g.players.map((p) => (ids.has(p.id) ? { ...p, linkedUnitId: undefined } : p)) });

export function nearestPlayer(g: G, x: number, y: number, radius: number, exclude: Set<string> = new Set()): Player | null {
  let best: Player | null = null, bd = Infinity;
  for (const p of g.players) {
    if (exclude.has(p.id)) continue;
    const d = Math.hypot(p.x - x, p.y - y);
    if (d <= radius && d < bd) { bd = d; best = p; }
  }
  return best;
}

export function settleBall(g: G, ballId: string, radius: number, feetDx: number, feetDy: number): G {
  const ball = g.equipment.find((e) => e.id === ballId && isBall(e));
  if (!ball) return g;
  const p = nearestPlayer(g, ball.x, ball.y, radius);
  return {
    ...g,
    equipment: g.equipment.map((e) => {
      if (e.id !== ballId) return e;
      if (!p) return { ...e, attachedToPlayerId: undefined };
      return { ...e, x: coord(p.x + feetDx), y: coord(p.y + feetDy), attachedToPlayerId: p.id };
    }),
  };
}

// ---- rotate / mirror / orientation / scale / style ----

export function rotate(g: G, ids: Set<string>, degrees: number): G {
  const b = ids.size ? boundsOf(g, ids) : null;
  if (!b) return g;
  const multi = ids.size > 1;
  const rad = (degrees * Math.PI) / 180, c = Math.cos(rad), s = Math.sin(rad);
  const rx = (x: number, y: number, px: number, py: number) => px + (x - px) * c - (y - py) * s;
  const ry = (x: number, y: number, px: number, py: number) => py + (x - px) * s + (y - py) * c;
  const px = b.cx, py = b.cy;
  const pos = <T extends { x: number; y: number }>(it: T) =>
    multi ? { x: coord(rx(it.x, it.y, px, py)), y: coord(ry(it.x, it.y, px, py)) } : { x: coord(it.x), y: coord(it.y) };
  return {
    ...g,
    players: g.players.map((p) => (!ids.has(p.id) ? p : { ...p, ...pos(p), facingAngle: wrap((p.facingAngle ?? 0) + degrees) })),
    equipment: g.equipment.map((e) => (!ids.has(e.id) ? e : { ...e, ...pos(e), rotation: wrap((e.rotation ?? 0) + degrees) })),
    labels: g.labels.map((t) => (!ids.has(t.id) ? t : { ...t, ...pos(t), rotation: wrap((t.rotation ?? 0) + degrees) })),
    lines: g.lines.map((l) => {
      if (!ids.has(l.id)) return l;
      const lx = multi ? px : (l.startX + l.endX) / 2, ly = multi ? py : (l.startY + l.endY) / 2;
      const hasC = l.controlX !== undefined && l.controlY !== undefined;
      return {
        ...l,
        startX: coord(rx(l.startX, l.startY, lx, ly)), startY: coord(ry(l.startX, l.startY, lx, ly)),
        endX: coord(rx(l.endX, l.endY, lx, ly)), endY: coord(ry(l.endX, l.endY, lx, ly)),
        controlX: hasC ? coord(rx(l.controlX!, l.controlY!, lx, ly)) : undefined,
        controlY: hasC ? coord(ry(l.controlX!, l.controlY!, lx, ly)) : undefined,
      };
    }),
    zones: !multi ? g.zones : g.zones.map((z) => {
      if (!ids.has(z.id) || z.isLocked) return z;
      const zx = z.x + z.width / 2, zy = z.y + z.height / 2;
      return { ...z, x: coord(rx(zx, zy, px, py) - z.width / 2), y: coord(ry(zx, zy, px, py) - z.height / 2) };
    }),
  };
}

function mirror(g: G, flipX: boolean): G {
  const mx = (v: number) => (flipX ? WORLD - v : v);
  const my = (v: number) => (flipX ? v : WORLD - v);
  const ang = (a: number) => wrap(flipX ? -a : 180 - a);
  return {
    ...g,
    players: g.players.map((p) => ({ ...p, x: mx(p.x), y: my(p.y), facingAngle: p.facingAngle === undefined ? undefined : ang(p.facingAngle) })),
    equipment: g.equipment.map((e) => ({ ...e, x: mx(e.x), y: my(e.y), rotation: ang(e.rotation ?? 0) })),
    labels: g.labels.map((t) => ({ ...t, x: mx(t.x), y: my(t.y), rotation: wrap(-(t.rotation ?? 0)) })),
    lines: g.lines.map((l) => ({
      ...l, startX: mx(l.startX), startY: my(l.startY), endX: mx(l.endX), endY: my(l.endY),
      controlX: l.controlX === undefined ? undefined : mx(l.controlX), controlY: l.controlY === undefined ? undefined : my(l.controlY),
    })),
    zones: g.zones.map((z) => (flipX ? { ...z, x: WORLD - z.x - z.width } : { ...z, y: WORLD - z.y - z.height })),
  };
}
export const mirrorX = (g: G) => mirror(g, true);
export const mirrorY = (g: G) => mirror(g, false);

export function togglePitchOrientation(g: G): G {
  const toH = !g.isHorizontalPitch;
  const nx = (x: number, y: number) => (toH ? y : WORLD - y);
  const ny = (x: number, y: number) => (toH ? WORLD - x : x);
  const turn = toH ? -90 : 90;
  return {
    ...g,
    isHorizontalPitch: toH,
    players: g.players.map((p) => ({ ...p, x: nx(p.x, p.y), y: ny(p.x, p.y), facingAngle: p.facingAngle === undefined ? undefined : wrap(p.facingAngle + turn) })),
    equipment: g.equipment.map((e) => ({ ...e, x: nx(e.x, e.y), y: ny(e.x, e.y), rotation: wrap((e.rotation ?? 0) + turn) })),
    labels: g.labels.map((t) => ({ ...t, x: nx(t.x, t.y), y: ny(t.x, t.y) })),
    lines: g.lines.map((l) => {
      const hasC = l.controlX !== undefined && l.controlY !== undefined;
      return {
        ...l, startX: nx(l.startX, l.startY), startY: ny(l.startX, l.startY), endX: nx(l.endX, l.endY), endY: ny(l.endX, l.endY),
        controlX: hasC ? nx(l.controlX!, l.controlY!) : undefined, controlY: hasC ? ny(l.controlX!, l.controlY!) : undefined,
      };
    }),
    zones: g.zones.map((z) => {
      const cx = z.x + z.width / 2, cy = z.y + z.height / 2;
      const ncx = nx(cx, cy), ncy = ny(cx, cy);
      return { ...z, x: ncx - z.height / 2, y: ncy - z.width / 2, width: z.height, height: z.width };
    }),
  };
}

export const scale = (g: G, ids: Set<string>, f: number): G => ({
  ...g,
  players: g.players.map((p) => (ids.has(p.id) ? { ...p, scale: clamp((p.scale ?? 1) * f, 0.3, 3) } : p)),
  equipment: g.equipment.map((e) => (ids.has(e.id) ? { ...e, scale: clamp((e.scale ?? 1) * f, 0.3, 3) } : e)),
  lines: g.lines.map((l) => (ids.has(l.id) ? { ...l, strokeWidth: clamp((l.strokeWidth ?? 4) * f, 1, 20) } : l)),
});

export const setColor = (g: G, ids: Set<string>, hex: string): G => ({
  ...g,
  equipment: g.equipment.map((e) => (ids.has(e.id) && !isBall(e) ? { ...e, colorHex: hex } : e)),
  lines: g.lines.map((l) => (ids.has(l.id) ? { ...l, colorHex: hex } : l)),
  zones: g.zones.map((z) => (ids.has(z.id) ? { ...z, colorHex: hex } : z)),
  labels: g.labels.map((t) => (ids.has(t.id) ? { ...t, colorHex: hex } : t)),
});

export const setLineStyle = (g: G, ids: Set<string>, style: LineStyle): G =>
  ({ ...g, lines: g.lines.map((l) => (ids.has(l.id) ? { ...l, style } : l)) });

/**
 * The selection pill's style row. "Line" and "Dashed" (plain = true) set the style and take the arrowhead off; a
 * choice from the arrow group (Pass ... Counter) puts the arrowhead back on a line that was plain, so the row always
 * shows what a line really is. Dribble, shot and counter lines that already have no arrowhead keep it off.
 */
export const setLineKind = (g: G, ids: Set<string>, style: LineStyle, plain: boolean): G => ({
  ...g,
  lines: g.lines.map((l) => {
    if (!ids.has(l.id)) return l;
    if (plain) return { ...l, style, hasArrow: false };
    const { hasArrow: _h, ...rest } = l;
    return isPlain(l) ? { ...rest, style } : { ...l, style };
  }),
});

export function cycleLineStyle(g: G, lineId: string): G {
  const l = g.lines.find((x) => x.id === lineId);
  if (!l) return g;
  return setLineStyle(g, new Set([lineId]), LINE_STYLES[(LINE_STYLES.indexOf(l.style) + 1) % LINE_STYLES.length]);
}

export const toggleArrow = (g: G, ids: Set<string>): G =>
  ({ ...g, lines: g.lines.map((l) => (ids.has(l.id) ? { ...l, hasArrow: !(l.hasArrow ?? true) } : l)) });

export function toggleSequence(g: G, ids: Set<string>): G {
  let next = Math.max(0, ...g.lines.map((l) => l.sequenceNumber ?? 0));
  return {
    ...g,
    lines: g.lines.map((l) => {
      if (!ids.has(l.id)) return l;
      if (l.sequenceNumber !== undefined) return { ...l, sequenceNumber: undefined };
      next = Math.min(99, next + 1);
      return { ...l, sequenceNumber: next };
    }),
  };
}

export const toggleLock = (g: G, ids: Set<string>): G =>
  ({ ...g, zones: g.zones.map((z) => (ids.has(z.id) ? { ...z, isLocked: !z.isLocked } : z)) });

export function zoneToFront(g: G, id: string): G {
  const top = Math.max(0, ...g.zones.map((z) => z.zIndex ?? 0)) + 1;
  return { ...g, zones: g.zones.map((z) => (z.id === id ? { ...z, zIndex: top } : z)) };
}
export function zoneToBack(g: G, id: string): G {
  const bottom = Math.min(0, ...g.zones.map((z) => z.zIndex ?? 0)) - 1;
  return { ...g, zones: g.zones.map((z) => (z.id === id ? { ...z, zIndex: bottom } : z)) };
}

export const setLabelText = (g: G, id: string, text: string): G =>
  ({ ...g, labels: g.labels.map((t) => (t.id === id ? { ...t, text: text.slice(0, 200) } : t)) });

export function togglePlayerFlag(g: G, ids: Set<string>, coverShadow: boolean): G {
  const targets = g.players.filter((p) => ids.has(p.id));
  if (!targets.length) return g;
  const on = !(coverShadow ? targets.every((p) => p.showCoverShadow) : targets.every((p) => p.showGkAngleArc));
  return { ...g, players: g.players.map((p) => (!ids.has(p.id) ? p : coverShadow ? { ...p, showCoverShadow: on } : { ...p, showGkAngleArc: on })) };
}

export function setTeam(g: G, ids: Set<string>, team: Team): G {
  let work = g;
  for (const p of g.players.filter((x) => ids.has(x.id) && x.team !== team)) {
    const label = nextPlayerLabel(work, team);
    work = { ...work, players: work.players.map((x) => (x.id === p.id ? { ...x, team, label } : x)) };
  }
  return work;
}

export function setKit(g: G, team: Team, hex: string): G {
  const k = (kit: Kit | undefined): Kit => ({ ...(kit ?? { primaryColorHex: hex }), primaryColorHex: hex });
  switch (team) {
    case 'HOME': return { ...g, homeKit: k(g.homeKit) };
    case 'AWAY': return { ...g, awayKit: k(g.awayKit) };
    case 'NEUTRAL': return { ...g, neutralKit: k(g.neutralKit) };
    case 'GOALKEEPER': return { ...g, homeKit: { ...(g.homeKit ?? { primaryColorHex: Palette.HOME }), gkColorHex: hex } };
  }
}

export const setPitch = (g: G, preset: PitchPreset): G => ({ ...g, pitch: preset, unitsPerYard: fitUnitsPerYard(specOf(preset)) });

export function lassoSelect(g: G, x0: number, y0: number, x1: number, y1: number): Set<string> {
  const minX = Math.min(x0, x1), maxX = Math.max(x0, x1), minY = Math.min(y0, y1), maxY = Math.max(y0, y1);
  const inside = (x: number, y: number) => x >= minX && x <= maxX && y >= minY && y <= maxY;
  const out = new Set<string>();
  g.players.forEach((p) => inside(p.x, p.y) && out.add(p.id));
  g.equipment.forEach((e) => inside(e.x, e.y) && out.add(e.id));
  g.labels.forEach((t) => inside(t.x, t.y) && out.add(t.id));
  g.lines.forEach((l) => inside(l.startX, l.startY) && inside(l.endX, l.endY) && out.add(l.id));
  g.zones.forEach((z) => !z.isLocked && inside(z.x + z.width / 2, z.y + z.height / 2) && out.add(z.id));
  return out;
}

/** Colour a player is drawn in (kit, else team default). */
export function teamColor(g: G, team: Team): string {
  switch (team) {
    case 'HOME': return g.homeKit?.primaryColorHex ?? Palette.HOME;
    case 'AWAY': return g.awayKit?.primaryColorHex ?? Palette.AWAY;
    case 'NEUTRAL': return g.neutralKit?.primaryColorHex ?? Palette.NEUTRAL;
    case 'GOALKEEPER': return g.homeKit?.gkColorHex ?? Palette.GOALKEEPER;
  }
}

// ---- pitch preset change that keeps real-world size (GraphicOps.switchPreset / offPitchCount / fitIntoPitch) ----

/** Every world position (and zone size) scaled by [f] about (cx, cy). Icon art sizes are untouched. */
export function scaleAbout(g: G, f: number, cx = WORLD / 2, cy = WORLD / 2): G {
  const sx = (x: number) => cx + (x - cx) * f, sy = (y: number) => cy + (y - cy) * f;
  return {
    ...g,
    players: g.players.map((p) => ({ ...p, x: sx(p.x), y: sy(p.y) })),
    equipment: g.equipment.map((e) => ({ ...e, x: sx(e.x), y: sy(e.y) })),
    labels: g.labels.map((t) => ({ ...t, x: sx(t.x), y: sy(t.y) })),
    lines: g.lines.map((l) => ({
      ...l, startX: sx(l.startX), startY: sy(l.startY), endX: sx(l.endX), endY: sy(l.endY),
      controlX: l.controlX === undefined ? undefined : sx(l.controlX), controlY: l.controlY === undefined ? undefined : sy(l.controlY),
    })),
    zones: g.zones.map((z) => ({ ...z, x: sx(z.x), y: sy(z.y), width: z.width * f, height: z.height * f })),
  };
}

/**
 * Switches preset keeping real-world sizes: world coordinates scale by newUnitsPerYard / oldUnitsPerYard about the
 * pitch centre, so a 15 x 15 yd square stays 15 x 15 yd. Items may end up off the new pitch (see offPitchCount).
 */
export function switchPreset(g: G, preset: PitchPreset): G {
  if (preset === g.pitch) return g;
  const oldUpy = PitchLayout.of(g).upy;
  const out = setPitch(g, preset);
  const newUpy = PitchLayout.of(out).upy;
  return Math.abs(newUpy - oldUpy) < 1e-4 ? out : scaleAbout(out, newUpy / oldUpy);
}

/** World points that must sit on the pitch: item anchors, line ends and bends, zone corners. */
function anchors(g: G): [string, Pt][] {
  const out: [string, Pt][] = [];
  g.players.forEach((p) => out.push([p.id, { x: p.x, y: p.y }]));
  g.equipment.forEach((e) => out.push([e.id, { x: e.x, y: e.y }]));
  g.labels.forEach((t) => out.push([t.id, { x: t.x, y: t.y }]));
  g.lines.forEach((l) => {
    out.push([l.id, { x: l.startX, y: l.startY }], [l.id, { x: l.endX, y: l.endY }]);
    if (l.controlX !== undefined && l.controlY !== undefined) out.push([l.id, { x: l.controlX, y: l.controlY }]);
  });
  g.zones.forEach((z) => out.push([z.id, { x: z.x, y: z.y }], [z.id, { x: z.x + z.width, y: z.y + z.height }]));
  return out;
}

/** How many items reach outside the pitch by more than slackYd. */
export function offPitchCount(g: G, slackYd = GESTURES.OFF_PITCH_SLACK_YD): number {
  const l = PitchLayout.of(g), m = slackYd * l.upy;
  const ids = new Set<string>();
  for (const [id, p] of anchors(g)) if (p.x < l.left - m || p.x > l.right + m || p.y < l.top - m || p.y > l.bottom + m) ids.add(id);
  return ids.size;
}

/** Scales the whole drill down about the pitch centre, keeping proportions, until everything is on the pitch. */
export function fitIntoPitch(g: G, insetYd = GESTURES.FIT_INSET_YD): G {
  const l = PitchLayout.of(g);
  const pts = anchors(g).map((a) => a[1]);
  if (!pts.length) return g;
  const c = WORLD / 2;
  const halfW = (l.right - l.left) / 2 - insetYd * l.upy, halfH = (l.bottom - l.top) / 2 - insetYd * l.upy;
  const dx = Math.max(...pts.map((p) => Math.abs(p.x - c))), dy = Math.max(...pts.map((p) => Math.abs(p.y - c)));
  const f = Math.min(dx > halfW ? halfW / dx : 1, dy > halfH ? halfH / dy : 1);
  return f >= 1 ? g : scaleAbout(g, f);
}
