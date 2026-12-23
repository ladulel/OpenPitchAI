// Reads AI output defensively (AgentProtocol.kt). Nothing from a model is trusted: the JSON is found inside prose or
// code fences, every element is read on its own (one bad player does not sink the drill), then numbers are clamped and
// references repaired. What comes out is only ever shown as a suggestion.
import type { Equipment, Exercise, G, Kit, Label, Line, PitchPreset, Player, Zone } from '../model/types';
import { PITCH_PRESETS } from '../model/types';
import { fromG, readLoose, sanitizeExercise, sanitizeGraphic, toG } from '../model/codec';
import { newId } from '../model/ids';
import * as Ops from '../model/ops';
import { fitUnitsPerYard, specOf } from '../model/pitch';
import { tidy } from '../model/tidy';
import { rebalanceHeadcount } from './headcount';
import type { Details } from './ghostdiff';

type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => typeof v === 'object' && v !== null && !Array.isArray(v);
const arr = (v: unknown): unknown[] => (Array.isArray(v) ? v : []);

type Added = Pick<G, 'players' | 'equipment' | 'lines' | 'zones' | 'labels'>;
export interface Patch {
  remove: string[];
  moves: { id: string; x: number; y: number }[];
  add: Added;
  pitch?: PitchPreset;
  horizontal?: boolean;
  tidy: boolean;
  /** Re-balance to this many players; 0 leaves the count alone. */
  headcount: number;
}
export interface Reply {
  kind: 'CHAT_ONLY' | 'EXERCISE' | 'PATCH';
  message: string;
  exercise?: { details: Details; graphic: G };
  patch?: Patch;
  /** Elements left out because they did not fit the format. */
  dropped: number;
}

/** The first complete top-level JSON object in [raw], or null. Handles fences, prose and braces inside strings. */
export function extractJson(raw: string): Obj | null {
  for (let start = raw.indexOf('{'); start >= 0; start = raw.indexOf('{', start + 1)) {
    let depth = 0, inString = false, escape = false;
    for (let i = start; i < raw.length; i++) {
      const c = raw[i];
      if (inString) { if (escape) escape = false; else if (c === '\\') escape = true; else if (c === '"') inString = false; continue; }
      if (c === '"') inString = true; else if (c === '{') depth++;
      else if (c === '}' && --depth === 0) {
        try { return JSON.parse(raw.slice(start, i + 1)) as Obj; } catch { break; }
      }
    }
    if (depth > 0) return null; // cut off: nothing further in can be the whole reply
  }
  return null;
}

const ENUMS = new Set(['team', 'type', 'style', 'shape', 'pitch', 'displayUnit', 'intensityLoad']);
const upper = (s: string) => s.trim().toUpperCase().replace(/[- ]/g, '_');
/** "home" -> "HOME", "solid pass" -> "SOLID_PASS", anywhere in the tree. */
function normalizeEnums(v: unknown, key = ''): unknown {
  if (Array.isArray(v)) return v.map((x) => normalizeEnums(x, key));
  if (isObj(v)) return Object.fromEntries(Object.entries(v).map(([k, x]) => [k, normalizeEnums(x, k)]));
  return typeof v === 'string' && ENUMS.has(key) ? upper(v) : v;
}

export function decodeReply(raw: string): Reply | null {
  const root = extractJson(raw);
  if (!root) return null;
  const str = (...keys: string[]) => keys.map((k) => root[k]).find((v): v is string => typeof v === 'string') ?? '';
  let dropped = 0;
  const elements = (o: Obj): Added => {
    const list = <T extends { id: string }>(key: string, what: Parameters<typeof readLoose>[0], max: number): T[] => arr(o[key]).flatMap((v, i) => {
      const src = isObj(v) ? { ...v, id: typeof v.id === 'string' || typeof v.id === 'number' ? String(v.id) : newId(what[0]) } as Obj : null;
      if (src && what === 'player' && (typeof src.label === 'number' || !src.label)) src.label = String(src.label || i + 1);
      const e = readLoose<T>(what, src);
      if (!e) dropped++;
      return e ? [e] : [];
    }).slice(0, max);
    return {
      players: list<Player>('players', 'player', 40), equipment: list<Equipment>('equipment', 'equipment', 120),
      lines: list<Line>('lines', 'line', 80), zones: list<Zone>('zones', 'zone', 30), labels: list<Label>('labels', 'label', 30),
    };
  };
  const ex = isObj(root.exercise) ? normalizeEnums(root.exercise) as Obj : null;
  const pa = isObj(root.patch) ? normalizeEnums(root.patch) as Obj : null;
  const preset = (v: unknown) => PITCH_PRESETS.find((p) => p === v);

  let exercise: Reply['exercise'], patch: Patch | undefined;
  if (ex) {
    const go = isObj(ex.graphic) ? ex.graphic : {}, pitch = preset(go.pitch) ?? 'HALF_PITCH';
    const shell = readLoose<G>('graphic', { ...go, pitch }, ['players', 'equipment', 'lines', 'zones', 'labels'])!;
    const g = toG({ ...shell, unitsPerYard: shell.unitsPerYard ?? fitUnitsPerYard(specOf(pitch)), ...elements(go) });
    const meta = readLoose<Exercise>('exercise', { ...ex, id: 'x', graphic: { pitch } })!;
    const { id: _id, parentExerciseId: _p, updatedAt: _u, authorId: _a, graphic: _g, ...details } = sanitizeExercise({
      ...meta, title: meta.title?.slice(0, 120),
      coachingPoints: meta.coachingPoints?.map((c) => c.slice(0, 300)).slice(0, 12), tags: meta.tags?.map((t) => t.slice(0, 32)).slice(0, 10),
    });
    exercise = { details, graphic: repair(g) };
  }
  if (pa) {
    const moves = arr(pa.update ?? pa.move ?? pa.moves).flatMap((m) => {
      const id = isObj(m) && typeof m.id === 'string' ? m.id : null, x = isObj(m) ? Number(m.x ?? NaN) : NaN, y = isObj(m) ? Number(m.y ?? NaN) : NaN;
      if (id === null || !Number.isFinite(x) || !Number.isFinite(y)) { dropped++; return []; }
      return [{ id, x, y }];
    });
    const n = Math.round(Number(pa.headcount));
    patch = {
      remove: arr(pa.remove).filter((v): v is string => typeof v === 'string'), moves, add: elements(isObj(pa.add) ? pa.add : {}),
      pitch: preset(pa.pitch), horizontal: typeof pa.isHorizontalPitch === 'boolean' ? pa.isHorizontalPitch : undefined,
      tidy: pa.tidy === true, headcount: n > 0 ? Math.min(n, 40) : 0,
    };
    const some = patch.remove.length || moves.length || Object.values(patch.add).some((l) => l.length) || patch.pitch || patch.horizontal !== undefined || patch.tidy || patch.headcount;
    if (!some) patch = undefined;
  }
  // The declared kind must be backed by its payload; otherwise it is what actually arrived.
  const declared = upper(str('actionType', 'mode', 'type'));
  const kind = declared === 'CHAT_ONLY' ? 'CHAT_ONLY' : declared === 'PATCH' && patch ? 'PATCH' : exercise ? 'EXERCISE' : patch ? 'PATCH' : 'CHAT_ONLY';
  return { kind, message: str('message', 'reply', 'assistantMessage', 'text').trim().slice(0, 4000), exercise: kind === 'EXERCISE' ? exercise : undefined, patch: kind === 'PATCH' ? patch : undefined, dropped };
}

/** Applies [p] to the drill as one change; the result is clamped and repaired like any other AI output. */
export function applyPatch(g: G, p: Patch): G {
  let out = g;
  if (p.pitch && p.pitch !== out.pitch) { out = Ops.switchPreset(out, p.pitch); if (Ops.offPitchCount(out) > 0) out = Ops.fitIntoPitch(out); }
  if (p.horizontal !== undefined && p.horizontal !== out.isHorizontalPitch) out = Ops.togglePitchOrientation(out);
  if (p.remove.length) out = Ops.del(out, new Set(p.remove));
  for (const m of p.moves) if (Ops.kindOf(out, m.id)) out = Ops.setPosition(out, m.id, m.x, m.y);
  const taken = new Set([out.players, out.equipment, out.lines, out.zones, out.labels].flatMap((l) => l.map((x) => x.id)));
  // A clashing id gets a new one, and a ball added for a new player follows that player to its new id.
  const renamed = new Map<string, string>();
  const fresh = <T extends { id: string }>(x: T, prefix: string): T => {
    const id = taken.has(x.id) ? newId(prefix) : x.id;
    if (id !== x.id && prefix === 'p') renamed.set(x.id, id);
    taken.add(id);
    return { ...x, id };
  };
  for (const n of p.add.players) {
    // New players keep per-team numbering when the AI repeats a number.
    const clash = out.players.some((o) => o.team === n.team && o.label === n.label);
    out = { ...out, players: [...out.players, { ...fresh(n, 'p'), label: clash ? Ops.nextPlayerLabel(out, n.team) : n.label }] };
  }
  out = {
    ...out,
    equipment: [...out.equipment, ...p.add.equipment.map((e) => ({ ...fresh(e, 'e'), attachedToPlayerId: e.attachedToPlayerId && (renamed.get(e.attachedToPlayerId) ?? e.attachedToPlayerId) }))],
    lines: [...out.lines, ...p.add.lines.map((l) => fresh(l, 'l'))],
    zones: [...out.zones, ...p.add.zones.map((z) => fresh(z, 'z'))],
    labels: [...out.labels, ...p.add.labels.map((t) => fresh(t, 't'))],
  };
  if (p.headcount) out = rebalanceHeadcount(out, p.headcount);
  if (p.tidy) out = tidy(out).graphic;
  return repair(out);
}

const HEX = /^#[0-9A-Fa-f]{6}$/;

/** Clamps numbers and fixes what validate() would flag: duplicate ids, dangling ball attachments, bad colours, long labels. */
export function repair(input: G): G {
  const g = toG(sanitizeGraphic(fromG(input))), seen = new Set<string>();
  const uniq = (id: string, prefix: string) => { const ok = id.trim() && id.length <= 64 && !seen.has(id) ? id : newId(prefix); seen.add(ok); return ok; };
  const col = (c?: string) => (c && HEX.test(c) ? c : undefined);
  const kit = (k?: Kit): Kit | undefined => (k && HEX.test(k.primaryColorHex) ? { ...k, secondaryColorHex: col(k.secondaryColorHex), gkColorHex: col(k.gkColorHex), name: k.name?.slice(0, 40) } : undefined);
  const players = g.players.map((p) => ({ ...p, id: uniq(p.id, 'p'), label: p.label.trim().slice(0, 12) || '?' })), ids = new Set(players.map((p) => p.id));
  return {
    ...g, homeKit: kit(g.homeKit), awayKit: kit(g.awayKit), neutralKit: kit(g.neutralKit), players,
    equipment: g.equipment.map((e) => ({ ...e, id: uniq(e.id, 'e'), colorHex: col(e.colorHex), attachedToPlayerId: e.attachedToPlayerId && ids.has(e.attachedToPlayerId) ? e.attachedToPlayerId : undefined })),
    lines: g.lines.map((l) => ({ ...l, id: uniq(l.id, 'l'), colorHex: col(l.colorHex) })),
    zones: g.zones.map((z) => ({ ...z, id: uniq(z.id, 'z'), colorHex: col(z.colorHex) })),
    labels: g.labels.map((t) => ({ ...t, id: uniq(t.id, 't'), colorHex: col(t.colorHex), text: t.text.slice(0, 200) })),
  };
}
