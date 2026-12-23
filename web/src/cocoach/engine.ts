// Port of DrillParser.kt, the offline Co-Coach engine: plain English in, real geometry out. No key, no network.
// It builds rondos, possession boxes, grids, passing ladders, small-sided games, build-outs, attacking and finishing
// drills in yards or metres, and edits the drill on the pitch. test/cocoach.test.ts holds it to Android's own answers.
import type { EquipmentType, G, Line, LineStyle, MeasurementUnit, PitchPreset, Team } from '../model/types';
import { UNIT_SHORT } from '../model/types';
import { blankG } from '../model/blank';
import { PitchLayout, specOf, type Pt } from '../model/pitch';
import * as Ops from '../model/ops';
import { bounds, enforceSpacing, tidy, tidyChanged, tidySummary, type SpacingReport } from '../model/tidy';
import { fromG, sanitizeGraphic, toG } from '../model/codec';
import { addPlayers, rebalanceHeadcount, removeFromTeam } from './headcount';
import { answer } from './knowledge';
import type { Details } from './ghostdiff';

export const SOURCE = 'Offline engine';

/** CHAT_ONLY talks, EXERCISE is a whole new drill, PATCH changes the drill on the pitch. */
export type Outcome =
  | { kind: 'CHAT_ONLY'; message: string; note?: string; source?: string }
  /** [source] names the AI that answered; empty means this engine. */
  | { kind: 'EXERCISE' | 'PATCH'; message: string; note?: string; source?: string; graphic: G; details: Details };

const chat = (message: string): Outcome => ({ kind: 'CHAT_ONLY', message });
const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));
const sanitize = (g: G): G => toG(sanitizeGraphic(fromG(g)));

/** Answers a prompt about the drill on the pitch ([live]; an empty one still sets the units, orientation and kits). */
export function respond(prompt: string, live: G): Outcome {
  const text = normalize(prompt);
  if (!text) return chat('Describe a drill ("5v2 rondo in a 15x15 yard square") or ask for a change ("tidy the cones").');
  if (Ops.itemCount(live) > 0) {
    const e = edit(text, live);
    if (e) {
      const [graphic, rep] = settle(live, e[0]);
      return { kind: 'PATCH', message: e[1], note: rep.note, graphic, details: {} };
    }
  }
  const asks = /^(what|why|how|when|which|who|should|can|could|is|are|does|do|explain|tell me|define)\b/.test(text) || text.endsWith('?');
  if (!asks || /\b(draw|set up|make|create|build me|put)\b/.test(text)) {
    const b = build(text, live);
    if (b) return b;
  }
  const a = answer(prompt);
  if (a) return chat(a);
  return chat('I\'m the offline engine, so I can draw and adjust drills but not hold an open conversation. ' +
    'Try "5v2 rondo in a 15x15 yard square", "10x30 passing ladder with cones every 10 yards", ' +
    '"8v6 half-pitch build-out with two mini-goals at midfield", "tidy" or "rebalance for 14 players".');
}

/** Spacing.settle: only what the change added or moved is spread or rerouted; the coach's own layout stays put. */
export function settle(base: G, g: G): [G, SpacingReport] {
  const upy = PitchLayout.of(g).upy;
  const was = new Map(base.players.map((p) => [p.id, p])), old = new Map(base.lines.map((l) => [l.id, l]));
  const movable = g.players.filter((p) => { const o = was.get(p.id); return !o || Math.hypot(o.x - p.x, o.y - p.y) > 0.5 * upy; });
  // To a hundredth: scaling about the centre can shift a coordinate that stays put by a rounding error.
  const at = (v?: number) => (v === undefined ? null : Math.round(v * 100));
  const key = (l: Line) => JSON.stringify([l.style, at(l.startX), at(l.startY), at(l.endX), at(l.endY), at(l.controlX), at(l.controlY), l.hasArrow ?? true, l.colorHex ?? null, l.strokeWidth ?? 4, l.sequenceNumber ?? null]);
  const lines = new Set(g.lines.filter((l) => { const o = old.get(l.id); return !o || key(o) !== key(l); }).map((l) => l.id));
  if (!movable.length && !lines.size) return [g, { spread: 0, rerouted: 0, crowded: false }];
  const touches = (x: number, y: number) => movable.some((p) => Math.hypot(p.x - x, p.y - y) < 1.2 * upy);
  g.lines.forEach((l) => { if (touches(l.startX, l.startY) || touches(l.endX, l.endY)) lines.add(l.id); });
  return enforceSpacing(g, new Set(movable.map((p) => p.id)), lines);
}

// ---------------------------------------------------------------- text

const NUMBER_WORDS: [string, number][] = [
  ['twelve', 12], ['eleven', 11], ['ten', 10], ['nine', 9], ['eight', 8], ['seven', 7], ['six', 6],
  ['five', 5], ['four', 4], ['three', 3], ['two', 2], ['one', 1], ['a pair of', 2], ['a couple of', 2], ['a single', 1],
];
export function normalize(s: string): string {
  let t = s.toLowerCase().replaceAll('×', 'x').replace(/[–—]/g, '-').replaceAll('’', "'");
  for (const [w, n] of NUMBER_WORDS) t = t.replace(new RegExp(`\\b${w}\\b`, 'g'), String(n));
  return t.replace(/\s+/g, ' ').trim();
}

const UNIT = '(yards?|yds?|yd|y|metres?|meters?|mtrs?|m)?(?![a-z])';
const VS = /\b(\d{1,2})\s*(?:v|vs\.?|versus|against|on)\s*(\d{1,2})(?:\s*\+\s*(\d{1,2}))?\b/;
const DIMS = new RegExp(`(\\d+(?:\\.\\d+)?)\\s*(?:x|by)\\s*(\\d+(?:\\.\\d+)?)\\s*${UNIT}`);
const EVERY = new RegExp(`every\\s*(\\d+(?:\\.\\d+)?)\\s*${UNIT}`);
const BY_AMOUNT = new RegExp(`by\\s*(\\d+(?:\\.\\d+)?)\\s*${UNIT}`);
const PLAYERS = /\b(\d{1,2})\s*(?:players|kids|athletes|outfield players)\b/;
const PLUS = /(?:\+|plus)\s*(\d{1,2})\s*(?:neutrals?|floaters?|jokers?)?|\b(\d{1,2})\s*(?:neutrals?|floaters?|jokers?)\b/;
const GOAL_COUNT = /\b(\d)\s*(?:mini|small|pop[- ]?up|target)?[- ]?(?:goals?)\b/;
const AGE = /\bu\s?(\d{1,2})\b/;
/** Keepers, typo-tolerant ("goalkepers", "goal keeper", "5v5+gks", "goalies"). */
const KEEPERS = /\b(gks?|goal[- ]?ke+p\w*|keepers?|goalies?|full[- ]size goals|big goals?)\b/;
const GOAL_TARGET = /\b(the (big )?goal|18|eighteen|(the |penalty )(box|area)|cent(er|re)[- ]?backs?|cbs?|defenders?)\b/;
const HALFWAY = /\b(half(way)?[- ]?line|halfway|midfield|half line|counter(s|ing)?[- ]?goals?)\b/;

/** The number in group [i] of a match, or undefined. */
const int = (m: RegExpMatchArray | null, i = 1): number | undefined => (m?.[i] ? parseInt(m[i], 10) : undefined);

const isMetres = (word: string | undefined, text: string, fallback: MeasurementUnit) =>
  word ? word.startsWith('m') : /\b(metres?|meters?)\b/.test(text) ? true : /\b(yards?|yds?)\b/.test(text) ? false : fallback === 'METERS';
const toYd = (v: number, metres: boolean) => (metres ? v / 0.9144 : v);
/** A length in the coach's units, to the nearest half. (toFixed absorbs yard-metre-yard rounding.) */
const fmt = (yd: number, metres: boolean) => String(Math.round(Number(((metres ? yd * 0.9144 : yd) * 2).toFixed(4))) / 2);

interface Dims { a: number; b: number; metres: boolean }
function dims(text: string, fallback: MeasurementUnit): Dims | null {
  const m = text.match(DIMS);
  if (!m) return null;
  const a = parseFloat(m[1]), b = parseFloat(m[2]);
  // "4x4" with no unit and small numbers is a game size, not a grid.
  if (!m[3] && a <= 11 && b <= 11 && a === b && !/\b(grid|square|box|area)\b/.test(text) && !VS.test(text)) return null;
  const metres = isMetres(m[3], text, fallback);
  return { a: clamp(toYd(a, metres), 3, 110), b: clamp(toYd(b, metres), 3, 110), metres };
}

// ---------------------------------------------------------------- building

interface Built { g: G; details: Details; message: string }

function build(text: string, base: G): Outcome | null {
  const vs = text.match(VS), d = dims(text, base.displayUnit);
  const metres = d?.metres ?? isMetres(undefined, text, base.displayUnit);
  let out: Built;
  // "build-out", "build up", "building out", "from the back"; a bare "build a 1v1" is not a build-out.
  if (/\b(build[- ]?(out|up)|building (out|up)|play(ing)? out|from the back)\b/.test(text) && !text.includes('ladder')) out = buildOut(text, vs);
  else if (vs && /\battack(s|ing|ers?)?\b/.test(text) && (GOAL_TARGET.test(text) || KEEPERS.test(text))) out = attackGoal(text, vs);
  else if (/\b(finish(ing)?|shoot(ing)?|shots?|cross(es|ing)?|strikers?)\b/.test(text)) out = finishing(text, vs);
  else if (/\b(rondo|keep[- ]?away|piggy in the middle|possession)\b/.test(text)) out = rondo(text, vs, d, metres);
  else if (/\b(ladder|passing pattern|gates|pattern|lanes)\b/.test(text) || EVERY.test(text)) out = ladder(text, d, metres);
  else if (/\b(ssg|small[- ]sided|scrimmage|game|match|goals?|end ?zones?)\b/.test(text) || vs) out = smallSidedGame(text, vs, d, metres);
  else if (d || /\b(grid|square|box)\b/.test(text)) out = plainGrid(text, d, metres);
  else return null;
  let g: G = {
    ...out.g, displayUnit: metres ? 'METERS' : 'YARDS', homeKit: base.homeKit, awayKit: base.awayKit, neutralKit: base.neutralKit,
    // The coach's overlay choice carries over to a freshly drawn drill.
    showFieldThirds: base.showFieldThirds, showVerticalChannels: base.showVerticalChannels,
  };
  if (base.isHorizontalPitch) g = Ops.togglePitchOrientation(g);
  // No stacked markers, no arrow through a player, and a note when it is tight.
  const [graphic, rep] = enforceSpacing(sanitize(g));
  return { kind: 'EXERCISE', message: out.message, note: rep.note, graphic, details: out.details };
}

/** Pitch-space sketchpad: u across the width, v down the length from the top goal line, both in yards. */
class Sketch {
  g: G;
  private layout: PitchLayout;
  readonly widthYd: number;
  readonly lengthYd: number;
  private pos = new Map<string, Pt>();
  constructor(preset: PitchPreset) {
    this.g = blankG(preset, false);
    this.layout = PitchLayout.of(this.g);
    this.widthYd = this.layout.spec.widthYd; this.lengthYd = this.layout.spec.lengthYd;
  }
  private wx(u: number) { return this.layout.left + u * this.layout.upy; }
  private wy(v: number) { return this.layout.top + v * this.layout.upy; }
  at(id: string): Pt { return this.pos.get(id)!; }

  /** A player, facing (faceU, faceV) when given. */
  player(team: Team, u: number, v: number, faceU?: number, faceV?: number): string {
    const [g, id] = Ops.addPlayer(this.g, team, this.wx(u), this.wy(v));
    const facingAngle = faceU === undefined || faceV === undefined ? undefined : Ops.wrap((Math.atan2(faceU - u, v - faceV) * 180) / Math.PI);
    this.g = { ...g, players: g.players.map((p) => (p.id === id ? { ...p, facingAngle } : p)) };
    this.pos.set(id, { x: u, y: v });
    return id;
  }
  equip(type: EquipmentType, u: number, v: number, colorHex?: string) {
    const rot = type === 'GOAL_FULL' || type === 'GOAL_MINI' ? Ops.goalRotationFor(false, this.wx(u), this.wy(v)) : 0;
    this.g = Ops.addEquipment(this.g, type, this.wx(u), this.wy(v), colorHex, rot)[0];
  }
  cones(...at: [number, number][]) { at.forEach(([u, v]) => this.equip('CONE', u, v, Ops.Palette.CONE)); }
  /** A ball at a player's feet, attached so it follows them (the offset the editor uses at fit zoom). */
  ball(playerId: string) {
    const p = this.at(playerId);
    const [g, id] = Ops.addEquipment(this.g, 'BALL', this.wx(p.x) + 26, this.wy(p.y) + 18);
    this.g = { ...g, equipment: g.equipment.map((e) => (e.id === id ? { ...e, attachedToPlayerId: playerId } : e)) };
  }
  line(style: LineStyle, u0: number, v0: number, u1: number, v1: number, sequenceNumber?: number) {
    const [g, id] = Ops.addLine(this.g, style, this.wx(u0), this.wy(v0), this.wx(u1), this.wy(v1));
    this.g = { ...g, lines: g.lines.map((l) => (l.id === id ? { ...l, sequenceNumber } : l)) };
  }
  pass(from: string, to: string, seq?: number) { const a = this.at(from), b = this.at(to); this.line('SOLID_PASS', a.x, a.y, b.x, b.y, seq); }
  zone(u0: number, v0: number, u1: number, v1: number, color: string, alpha: number) {
    const [g, id] = Ops.addZone(this.g, 'RECTANGLE', this.wx(u0), this.wy(v0), this.wx(u1), this.wy(v1), color);
    this.g = { ...g, zones: g.zones.map((z) => (z.id === id ? { ...z, alpha, isLocked: true } : z)) };
  }
  label(u: number, v: number, text: string) { this.g = Ops.addLabel(this.g, this.wx(u), this.wy(v), text)[0]; }
}

const WHITE = '#FFFFFF';

/** The drill's box on the preset that fits it best: its sketch, top-left corner, and size (length along the pitch). */
function place(text: string, a: number, b: number) {
  const w0 = Math.min(a, b), l0 = Math.max(a, b);
  const asked: PitchPreset | null = /\bhalf[- ]?(pitch|field)\b/.test(text) ? 'HALF_PITCH' : /\bfull[- ]?(pitch|field)\b/.test(text) ? 'FULL_11V11' : null;
  const fits = (p: PitchPreset) => { const s = specOf(p); return w0 <= s.widthYd - 2 && l0 <= s.lengthYd - 2; };
  const preset = asked && fits(asked) ? asked : l0 <= 36 ? 'BLANK_GRASS' : w0 <= 68 && l0 <= 53 ? 'HALF_PITCH' : 'FULL_11V11';
  const s = new Sketch(preset);
  const w = Math.min(w0, s.widthYd - 2), l = Math.min(l0, s.lengthYd - 2);
  const u0 = (s.widthYd - w) / 2, v0 = (s.lengthYd - l) / 2;
  return { s, w, l, u0, v0, cu: u0 + w / 2, cv: v0 + l / 2 };
}
const sizeText = (w: number, l: number, metres: boolean) => `${fmt(w, metres)} x ${fmt(l, metres)} ${metres ? 'm' : 'yd'}`;
const corners = (u0: number, v0: number, w: number, l: number): [number, number][] => [[u0, v0], [u0 + w, v0], [u0 + w, v0 + l], [u0, v0 + l]];
const neutralsIn = (text: string, vs: RegExpMatchArray | null) => { const m = text.match(PLUS); return clamp(int(vs, 3) ?? int(m, 1) ?? int(m, 2) ?? 0, 0, 4); };
const players = (n: number) => (n === 1 ? '1 player' : `${n} players`);
const defendersText = (n: number) => (n === 1 ? '1 defender' : `${n} defenders`);

// ---- rondo / possession box ----

function rondo(text: string, vs: RegExpMatchArray | null, d: Dims | null, metres: boolean): Built {
  const att = clamp(int(vs) ?? 4, 2, 11);
  const def = clamp(int(vs, 2) ?? (att >= 5 ? 2 : 1), 0, 11);
  const neutrals = neutralsIn(text, vs);
  const possession = def >= 3 && att >= 3;
  const raw = possession ? clamp(Math.sqrt((att + def + neutrals) * 45), 18, 40) : att <= 3 ? 10 : att === 4 ? 12 : att === 5 ? 15 : att === 6 ? 18 : 20;
  const side = Math.max(10, Math.round(raw / 5) * 5);
  const { s, w, l, u0, v0, cu, cv } = place(text, d?.a ?? side, d?.b ?? side);
  s.zone(u0, v0, u0 + w, v0 + l, WHITE, 0.08);
  s.cones(...corners(u0, v0, w, l));

  const attackers: string[] = [], defenders: string[] = [];
  if (!possession) {
    // Attackers evenly round the outside, starting where they end up furthest from the corners (a player on a cone
    // reads badly), and nearest the middle of the bottom side when that is as good.
    const per = 2 * (w + l), step = per / att;
    const cornerAt = [w / 2, w / 2 + l, 1.5 * w + l, 1.5 * w + 2 * l];
    const clearance = (offset: number) => Math.min(...Array.from({ length: att }, (_, i) => {
      const at = (offset + (per * i) / att) % per;
      return Math.min(...cornerAt.map((c) => Math.min(Math.abs(at - c), per - Math.abs(at - c))));
    }));
    let offset = 0, best = -Infinity, bestNear = Infinity;
    for (let k = 0; k <= 40; k++) {
      const o = (k * step) / 40, c = Math.round(Math.fround(clearance(o) * 2)), near = Math.min(o, step - o);
      if (c > best || (c === best && near < bestNear - 1e-4)) { offset = o; best = c; bestNear = near; }
    }
    const gap = Math.min(2, Math.min(w, l) / 5);
    for (let i = 0; i < att; i++) {
      const [u, v] = perimeterPoint(u0, v0, w, l, offset + (per * i) / att, gap);
      attackers.push(s.player('HOME', u, v, cu, cv));
    }
    const r = clamp(Math.min(w, l) * 0.18, 2, 5);
    const ring = (deg: number, radius: number): [number, number] => [cu + radius * Math.cos((deg * Math.PI) / 180), cv + radius * Math.sin((deg * Math.PI) / 180)];
    for (let i = 0; i < def; i++) {
      const [u, v] = def === 1 && !neutrals ? [cu, cv + 0.5] : ring(90 + (360 * i) / def + (def === 2 ? 90 : 0), r);
      defenders.push(s.player('AWAY', u, v, cu, v0 + l));
    }
    if (neutrals) s.player('NEUTRAL', cu, cv);
    for (let i = 1; i < neutrals; i++) s.player('NEUTRAL', ...ring(45 + (360 * i) / neutrals, r * 1.8));
  } else {
    // One shared grid, teams interleaved like a chessboard, so nobody stands on anybody.
    const spots = spread(att + def, u0 + w * 0.18, v0 + l * 0.18, u0 + w * 0.82, v0 + l * 0.82);
    spots.forEach((p, k) => {
      const a = attackers.length, dd = defenders.length;
      const home = a >= att ? false : dd >= def ? true : k % 2 === 0 || def * (k + 1) <= dd * (att + def);
      (home ? attackers : defenders).push(s.player(home ? 'HOME' : 'AWAY', p.x, p.y));
    });
    // Neutrals on the two end lines, then the sides.
    ([[cu, v0 + l], [cu, v0], [u0, cv], [u0 + w, cv]] as const).slice(0, neutrals).forEach(([u, v]) => s.player('NEUTRAL', u, v, cu, cv));
  }
  const carrier = attackers[0], b = s.at(carrier);
  s.ball(carrier);
  s.pass(carrier, attackers[1], 1);
  if (attackers.length >= 3 && !possession) {
    const next = attackers[Math.floor(attackers.length / 2) + 1];
    s.pass(attackers[1], next && next !== attackers[1] ? next : attackers[attackers.length - 1], 2);
  }
  // The nearest defender presses the ball.
  const dist = (id: string) => Math.hypot(s.at(id).x - b.x, s.at(id).y - b.y);
  const presser = defenders.reduce<string | null>((m, id) => (m === null || dist(id) < dist(m) - 1e-4 ? id : m), null);
  if (presser && dist(presser) > 3) {
    const a = s.at(presser), k = (dist(presser) - 2.2) / dist(presser);
    s.line('DASHED_RUN', a.x, a.y, a.x + (b.x - a.x) * k, a.y + (b.y - a.y) * k);
  }
  const size = sizeText(w, l, metres);
  if (v0 >= 2.5) s.label(cu, v0 - 1.3, size);

  const counts = `${att}v${def}${neutrals ? `+${neutrals}` : ''}`;
  const details: Details = possession ? {
    title: `${counts} Possession Box · ${size}`, durationMinutes: 16, sets: 4, repsOrInterval: '3 min work / 1 min rest', fieldDimensions: size, intensityLoad: 'MEDIUM_TACTICAL',
    rulesAndScoring: `Keep possession; ${neutrals ? 'neutrals play for the team on the ball, ' : ''}8 passes scores a point. Win it and keep it to score.`,
    coachingPoints: ['Make the pitch big when you have it, small when you lose it', 'Third-man combinations to escape pressure', 'Five-second counter-press on loss'],
    tags: ['Possession', 'Positional play'],
  } : {
    title: `${counts} Rondo · ${size}`, durationMinutes: 12, sets: 4, repsOrInterval: '2 min work / 1 min rest', fieldDimensions: size, intensityLoad: 'LOW_TECHNICAL',
    rulesAndScoring: 'Two-touch on the outside. The defender who wins the ball swaps with the attacker who lost it; a pass through the middle (split pass) scores.',
    coachingPoints: ['Open body shape: see two passing options before the ball arrives', 'Pass to the far foot, away from the defender', 'Defenders press as a pair: one presses, one cuts the split pass'],
    tags: ['Rondo', 'Possession', 'Warm-up'],
  };
  const message = possession
    ? `${counts} possession box, ${size}: both teams inside${neutrals ? ', neutrals on the ends' : ''}. Ball starts with blue #1.`
    : `${counts} rondo in a ${size} box: ${att} attackers on the outside, ${defendersText(def)} pressing inside. Ball starts with #1; arrows show the first pass and the press.`;
  return { g: s.g, details, message };
}

/** Point [dist] yards along the box outline from the middle of the bottom side, heading right, kept off the corners. */
function perimeterPoint(u0: number, v0: number, w: number, l: number, dist: number, cornerGap: number): [number, number] {
  const legs = [w / 2, l, w, l, w / 2];
  let d = dist % (2 * (w + l)), i = 0;
  while (i < legs.length && d > legs[i] + 1e-5) { d -= legs[i]; i++; }
  const gap = (len: number, from: boolean, to: boolean) => {
    let x = d;
    if (from && x < cornerGap) x = cornerGap;
    if (to && len - x < cornerGap) x = len - cornerGap;
    return x;
  };
  switch (i) {
    case 0: return [u0 + w / 2 + gap(w / 2, false, true), v0 + l];
    case 1: return [u0 + w, v0 + l - gap(l, true, true)];
    case 2: return [u0 + w - gap(w, true, true), v0];
    case 3: return [u0, v0 + gap(l, true, true)];
    default: return [u0 + gap(w / 2, true, false), v0 + l];
  }
}

/** [n] points spread over a box in rows. */
function spread(n: number, minX: number, minY: number, maxX: number, maxY: number): Pt[] {
  if (n <= 0) return [];
  const rows = Math.ceil(Math.sqrt(n)), perRow = Math.ceil(n / rows);
  const out: Pt[] = [];
  for (let r = 0; out.length < n; r++) {
    const k = Math.min(perRow, n - out.length);
    for (let c = 0; c < k; c++) out.push({ x: minX + ((maxX - minX) * (c + 0.5)) / k, y: minY + ((maxY - minY) * (r + 0.5)) / rows });
  }
  return out;
}

// ---- passing ladder ----

function ladder(text: string, d: Dims | null, metres: boolean): Built {
  const every = text.match(EVERY);
  const { s, w, l, u0, v0, cu } = place(text, d?.a ?? 10, d?.b ?? 30);
  const lYd = Math.max(d?.a ?? 10, d?.b ?? 30);
  const step = every ? clamp(toYd(parseFloat(every[1]), isMetres(every[2], text, metres ? 'METERS' : 'YARDS')), 2, lYd) : lYd / 3;
  const gates = clamp(Math.floor(l / step + 0.01) + 1, 2, 10);
  const gv = Array.from({ length: gates }, (_, i) => v0 + l - i * step);
  if (Math.abs(gv[gv.length - 1] - v0) > 0.5 && gv.length < 10) gv.push(v0);
  // Alternate tinted segments make the gates easy to read.
  for (let i = 0; i < gv.length - 1; i++) s.zone(u0, gv[i + 1], u0 + w, gv[i], i % 2 ? '#FACC15' : WHITE, 0.1);
  gv.forEach((v) => s.cones([u0, v], [u0 + w, v]));

  const asked = int(text.match(PLAYERS));
  const total = asked === undefined ? gv.length + 2 : clamp(asked, 2, 16);
  const ids = gv.slice(0, total).map((v) => s.player('HOME', cu, v, cu, v - 1));
  // The rest queue behind the first gate, or beside it when there is no room behind.
  const room = s.lengthYd - (v0 + l);
  for (let k = 1; k <= total - ids.length; k++) {
    if (room >= 2 * k + 0.5) s.player('HOME', cu, v0 + l + 2 * k, cu, v0); else s.player('HOME', cu - 2 * k, v0 + l, cu, v0);
  }
  s.ball(ids[0]);
  for (let i = 0; i < ids.length - 1; i++) s.pass(ids[i], ids[i + 1], i + 1);
  const a = s.at(ids[0]), b = s.at(ids[1]);
  s.line('DASHED_RUN', a.x + 1.2, a.y - 0.5, b.x + 1.2, b.y + 1);
  const size = sizeText(w, l, metres), unit = metres ? 'm' : 'yd';
  if (v0 >= 2.5) s.label(cu, v0 - 1.3, size);
  return {
    g: s.g,
    details: {
      title: `${fmt(w, metres)}x${fmt(l, metres)} Passing Ladder`, durationMinutes: 12, sets: 4, repsOrInterval: '2 min work / 45 s rest',
      fieldDimensions: `${size} (gates every ${fmt(step, metres)} ${unit})`, intensityLoad: 'LOW_TECHNICAL',
      rulesAndScoring: 'Pass through each gate and follow your pass to the next station. Two-touch: receive across the body, pass with the back foot.',
      coachingPoints: ['Open hips on the half-turn to receive across the body', "Firm pass into the partner's back foot", 'Follow the pass at speed to the next station'],
      tags: ['Passing', 'Warm-up', 'Technical'],
    },
    message: `${size} passing ladder: ${gv.length} gates ${fmt(step, metres)} ${unit} apart, ${players(total)}. Numbered passes run up the ladder; the dashed run is "follow your pass".`,
  };
}

// ---- small-sided game ----

function smallSidedGame(text: string, vs: RegExpMatchArray | null, d: Dims | null, metres: boolean): Built {
  const home = clamp(int(vs) ?? 4, 1, 11), away = clamp(int(vs, 2) ?? home, 0, 11), neutrals = neutralsIn(text, vs);
  const keepers = KEEPERS.test(text), endZones = /\bend ?zones?\b/.test(text), age = int(text.match(AGE));
  const outfield = home + away + neutrals;
  const perPlayer = (outfield <= 8 ? 80 : outfield <= 14 ? 100 : outfield <= 18 ? 120 : 150) * (age === undefined ? 1 : age <= 8 ? 0.6 : age <= 10 ? 0.8 : 1);
  const autoW = clamp(Math.round(Math.sqrt((outfield * perPlayer) / 1.4) / 5) * 5, 15, 70);
  const autoL = clamp(Math.round(Math.fround((autoW * 1.4) / 5)) * 5, 20, 110);
  const { s, w, l, u0, v0, cu, cv } = place(text, d?.a ?? autoW, d?.b ?? autoL);
  s.zone(u0, v0, u0 + w, v0 + l, WHITE, 0.06);
  s.cones(...corners(u0, v0, w, l), [u0, cv], [u0 + w, cv]);
  let goals: string;
  if (endZones) {
    const depth = clamp(l * 0.12, 3, 8);
    s.zone(u0, v0, u0 + w, v0 + depth, '#2563EB', 0.14);
    s.zone(u0, v0 + l - depth, u0 + w, v0 + l, '#FACC15', 0.14);
    goals = 'end zones';
  } else if (keepers) {
    s.equip('GOAL_FULL', cu, v0); s.equip('GOAL_FULL', cu, v0 + l);
    goals = 'goals with keepers';
  } else {
    const asked = int(text.match(GOAL_COUNT));
    const n = asked === undefined ? 1 : clamp(/\b(each|per)\b/.test(text) ? asked : Math.floor((asked + 1) / 2), 1, 3);
    for (const end of [v0, v0 + l]) for (let i = 0; i < n; i++) s.equip('GOAL_MINI', u0 + (w * (i + 1)) / (n + 1), end);
    goals = n === 1 ? 'a mini-goal at each end' : `${n} mini-goals at each end`;
  }
  // Home attacks the top goal from the bottom half; away mirrors it.
  const mine = formation(s, 'HOME', home, u0, w, v0 + l, v0, l, false);
  formation(s, 'AWAY', away, u0, w, v0, v0 + l, l, true);
  if (keepers) { s.player('GOALKEEPER', cu, v0 + l - 1.2, cu, v0); s.player('GOALKEEPER', cu, v0 + 1.2, cu, v0 + l); }
  ([[u0, cv], [u0 + w, cv], [cu + 2, cv], [u0 + (w * 4) / (neutrals + 1), cv]] as const).slice(0, neutrals).forEach(([u, v]) => s.player('NEUTRAL', u, v, cu, cv));

  s.ball(mine[0]);
  if (mine.length > 1) s.pass(mine[0], mine[Math.min(2, mine.length - 1)], 1);
  if (mine.length > 2) { const p = s.at(mine[mine.length - 1]); s.line('DASHED_RUN', p.x, p.y, (p.x + cu) / 2, Math.max(v0 + 2, p.y - l * 0.18), 2); }
  const size = sizeText(w, l, metres), counts = `${home}v${away}${neutrals ? `+${neutrals}` : ''}`;
  return {
    g: s.g,
    details: {
      title: `${counts} Small-Sided Game`, durationMinutes: 20, sets: 4, repsOrInterval: '4 min games / 1 min rest', fieldDimensions: size, intensityLoad: 'HIGH_CONDITIONING',
      rulesAndScoring: endZones ? 'Score by receiving a pass, under control, inside the end zone.'
        : keepers ? 'Normal rules, kick-ins instead of throw-ins. Keepers restart quickly to trigger transitions.'
          : `Score in any mini-goal. Kick-ins or dribble-ins from the sideline${neutrals ? '; neutrals play for the team in possession' : ''}.`,
      coachingPoints: ['Width and depth when we have the ball', 'First look forward when you win it', 'Press together: the nearest player goes, the next covers'],
      tags: ['Small-sided game', 'Transition'],
    },
    message: `${counts} small-sided game, ${size}, ${goals}.${d ? '' : ` Sized at about ${Math.round(perPlayer)} sq yd per outfield player.`} Blue attacks the top goal.`,
  };
}

const ROWS = [[], [1], [1, 1], [2, 1], [1, 2, 1], [2, 2, 1], [3, 2, 1], [3, 3, 1], [4, 3, 1], [4, 3, 2], [4, 4, 2], [4, 3, 3, 1]];
/** Lines a team up in rows from its own goal: defence first, then midfield, then forwards. */
function formation(s: Sketch, team: Team, n: number, u0: number, w: number, ownGoal: number, towards: number, l: number, stagger: boolean): string[] {
  const rows = ROWS[n], dir = towards < ownGoal ? -1 : 1;
  const first = ownGoal + dir * l * 0.16, last = ownGoal + dir * l * 0.44;
  return rows.flatMap((k, r) => {
    const v = rows.length === 1 ? (first + last) / 2 : first + ((last - first) * r) / (rows.length - 1);
    return Array.from({ length: k }, (_, i) => {
      const shift = !stagger ? 0 : k > 1 ? (0.2 / (k + 1)) * (i % 2 ? -1 : 1) : 0.06;
      const frac = (i + 1) / (k + 1) + shift;
      return s.player(team, u0 + w * clamp(frac, 0.08, 0.92), v, u0 + w * frac, towards);
    });
  });
}

// ---- build-out from the back ----

/** [n] mini-goals along the far (halfway) line. */
const farMinis = (s: Sketch, n: number) => { for (let i = 0; i < n; i++) s.equip('GOAL_MINI', (s.widthYd * (i + 1)) / (n + 1), s.lengthYd - 0.6); };
const minisText = (n: number) => `${n} mini-goal${n === 1 ? '' : 's'}`;

function buildOut(text: string, vs: RegExpMatchArray | null): Built {
  const home = clamp(int(vs) ?? 8, 2, 11), away = clamp(int(vs, 2) ?? 6, 0, 11);
  const s = new Sketch('HALF_PITCH'), gu = s.widthYd / 2;
  // Builders in the order they join the shape (CBs split wide, DM drops between), then full-backs, midfield, wingers, striker.
  const roles = [[21, 13], [49, 13], [35, 22], [5, 24], [65, 24], [22, 33], [48, 33], [35, 42], [7, 44], [63, 44], [35, 50]];
  const press = [[35, 15], [25, 20], [45, 20], [35, 30], [17, 30], [53, 30], [35, 39], [12, 38], [58, 38], [28, 46], [42, 46]];
  const gk = s.player('GOALKEEPER', gu, 2.5, gu, 30);
  const builders = roles.slice(0, home - 1).map(([u, v]) => s.player('HOME', u, v, u, v + 10));
  const pressers = press.slice(0, away).map(([u, v]) => s.player('AWAY', u, v, gu, 5));
  const asked = int(text.match(GOAL_COUNT));
  const minis = asked !== undefined ? clamp(asked, 1, 4) : /\bmini[- ]?goals?\b/.test(text) || !/\b(end ?zone|gates?)\b/.test(text) ? 2 : 0;
  farMinis(s, minis);
  if (!minis) s.zone(0.5, s.lengthYd - 6, s.widthYd - 0.5, s.lengthYd - 0.5, '#FACC15', 0.14);
  s.ball(gk);
  if (builders[0]) s.pass(gk, builders[0], 1);
  if (builders.length >= 3) s.pass(builders[0], builders[2], 2);
  if (builders[3]) { const p = s.at(builders[3]); s.line('DASHED_RUN', p.x, p.y, p.x + 1, p.y + 11, 3); }
  if (pressers[0]) { const p = s.at(pressers[0]); s.line('DASHED_RUN', p.x, p.y, 27, 14); }
  return {
    g: s.g,
    details: {
      title: `${home}v${away} Build-Out from the Back`, durationMinutes: 20, sets: 4, repsOrInterval: '5 min / 1 min rest', fieldDimensions: 'Half pitch (70 x 55 yd)', intensityLoad: 'MEDIUM_TACTICAL',
      rulesAndScoring: 'Every rep starts with the keeper. Builders score by passing or dribbling through a mini-goal on the halfway line; the pressing team scores in the big goal.',
      coachingPoints: ['Centre-backs split to the edges of the box', 'DM drops between the CBs when two press (Salida Lavolpiana)', 'Find the third man to play through the first line of pressure'],
      tags: ['Build-up', 'Playing out from the back', 'Pressing'],
    },
    message: `${home}v${away} build-out on a half pitch: keeper plus ${home - 1} builders against ${away} pressers, ` +
      `${minis ? `${minisText(minis)} on the halfway line. ` : 'a target zone at halfway. '}Arrows show the first two passes and the full-back's run.`,
  };
}

// ---- attacking the big goal ----

/** Attackers against defenders and a keeper at the big goal: the penalty box for small games, else a half pitch. */
function attackGoal(text: string, vs: RegExpMatchArray): Built {
  const att = clamp(int(vs) ?? 1, 1, 11), def = clamp(int(vs, 2) ?? 1, 0, 10);
  const counters = HALFWAY.test(text) || /\bmini[- ]?goals?\b/.test(text);
  const big = att + def > 6 || counters;
  const s = new Sketch(big ? 'HALF_PITCH' : 'PENALTY_BOX'), gu = s.widthYd / 2;
  s.player('GOALKEEPER', gu, 1.2, gu, 20);
  // Spots as (yards from the middle, yards from the goal line): defenders goal side, attackers facing them.
  const defSpots = big ? [[-5, 16], [5, 16], [-15, 17], [15, 17], [0, 25], [-10, 27], [10, 27], [-22, 26], [22, 26], [0, 34]] : [[0, 17], [-6, 16], [6, 16], [-12, 15], [12, 15]];
  const attSpots = big ? [[0, 36], [-8, 22], [8, 22], [-20, 23], [20, 23], [-12, 33], [12, 33], [-26, 32], [26, 32], [0, 44], [-5, 29]]
    : [[0, 25.5], [-9, 23], [9, 23], [-16, 21], [16, 21], [-4, 27]];
  const defenders = defSpots.slice(0, def).map(([u, v]) => s.player('AWAY', gu + u, v, gu, 40));
  const attackers = attSpots.slice(0, att).map(([u, v]) => s.player('HOME', gu + u, v, gu, 0));
  const c = s.at(attackers[0]);
  s.ball(attackers[0]);
  if (att === 1 || !defenders.length) {
    // Take the defender on: dribble past the front foot, then shoot across the keeper.
    s.line('SNAKED_DRIBBLE', c.x, c.y - 1, gu - 4.5, 13.5, 1);
    s.line('SHOT', gu - 4.5, 13.5, gu + 3.2, 0.3, 2);
  } else {
    const p = s.at(attackers[1]);
    s.pass(attackers[0], attackers[1], 1);
    s.line('SHOT', p.x, p.y, gu + 3.2 * (p.x < gu ? 1 : -1), 0.3, 2);
    if (attackers[2]) { const q = s.at(attackers[2]); s.line('DASHED_RUN', q.x, q.y, q.x + (gu - q.x) * 0.5, 9, 2); }
  }
  const minis = counters ? clamp(int(text.match(GOAL_COUNT)) ?? 2, 1, 4) : 0;
  farMinis(s, minis);
  const counts = `${att}v${def}`, duel = att === 1 && def === 1;
  return {
    g: s.g,
    details: {
      title: duel ? '1v1 Attacker against a Centre-Back' : `${counts} Attacking the Goal`, durationMinutes: 20, sets: 4, repsOrInterval: duel ? '6 reps each, rotate roles' : '4 min / 1 min rest',
      fieldDimensions: big ? 'Half pitch (70 x 55 yd)' : 'Penalty area and the D (54 x 28 yd)', intensityLoad: 'HIGH_CONDITIONING',
      rulesAndScoring: 'Attackers score in the big goal. If the keeper or a defender wins it, they score by ' +
        `${minis ? 'passing or dribbling into a mini-goal on the halfway line.' : 'dribbling over the start line.'}${duel ? ' The attacker has 8 seconds to finish.' : ''}`,
      coachingPoints: duel ? ["Attack the defender's front foot at speed", 'Change of pace after the move, not before', 'Finish early: low, across the keeper']
        : ['Stretch the back line: width and a runner in behind', 'Play forward early, combine around the box', "Defenders: delay, cover, don't dive in"],
      tags: ['Attacking', 'Finishing', duel ? '1v1' : 'Transition'],
    },
    message: `${counts} ${big ? 'on a half pitch' : 'at the edge of the box'}: ${att === 1 ? 'an attacker' : `${att} attackers`} against ` +
      `${def === 1 ? 'a defender' : `${def} defenders`} and a keeper, attacking the big goal${minis ? `; ${minis} counter mini-goal${minis === 1 ? '' : 's'} on the halfway line.` : '.'}`,
  };
}

// ---- finishing ----

function finishing(text: string, vs: RegExpMatchArray | null): Built {
  const crossing = /\bcross(es|ing)?\b/.test(text);
  const attackers = clamp(int(text.match(PLAYERS)) ?? int(text.match(/(\d{1,2})\s*(?:attackers|strikers|shooters)/)) ?? int(vs) ?? 4, 1, 10);
  const defenders = clamp(int(text.match(/(\d{1,2})\s*defenders?/)) ?? int(vs, 2) ?? 0, 0, 4);
  const s = new Sketch('PENALTY_BOX'), gu = s.widthYd / 2;
  s.player('GOALKEEPER', gu, 1.2, gu, 20);
  if (/\bmannequins?\b/.test(text)) { s.equip('MANNEQUIN', gu - 3, 13); s.equip('MANNEQUIN', gu + 3, 13); }
  [[-2.5, 10], [3, 10.5], [-7, 12], [7, 12]].slice(0, defenders).forEach(([u, v]) => s.player('AWAY', gu + u, v, gu, 25));
  const shared: Details = { durationMinutes: 15, sets: 3, repsOrInterval: '4 min / 1 min rest', fieldDimensions: 'Penalty area (44 x 18 yd)', intensityLoad: 'MEDIUM_TACTICAL', tags: ['Finishing', 'Shooting'] };
  if (crossing) {
    const winger = s.player('HOME', 6, 9, gu, 9);
    s.player('HOME', gu - 4, 21, gu - 3, 6);
    if (attackers >= 3) s.player('HOME', gu + 4, 22, gu + 4, 8);
    for (let k = 1; k <= attackers - 3; k++) s.player('HOME', gu - 4 - 2 * k, 24, gu, 6);
    s.ball(winger);
    s.line('DASHED_RUN', gu - 4, 21, gu - 3, 6.5, 1);
    if (attackers >= 3) s.line('DASHED_RUN', gu + 4, 22, gu + 4, 8.5, 1);
    s.line('SOLID_PASS', 6, 9, gu - 3, 6.5, 2);
    s.line('SHOT', gu - 3, 6.5, gu + 1.5, 0.3, 3);
    [4, 5.2, 6.4].forEach((u) => s.equip('BALL', u, 11.5));
    return {
      g: s.g,
      details: {
        ...shared, title: 'Crossing and Finishing',
        rulesAndScoring: 'Winger crosses on the first or second touch; runners attack the near and far post. One point for a shot on target, three for a goal.',
        coachingPoints: ["Time the run: arrive, don't wait", 'Near post attacks the front, far post holds the back', 'Cross early into the space between keeper and defenders'],
      },
      message: `Crossing and finishing in the box: a winger crosses, runners attack near and far post${defenders ? ` against ${defendersText(defenders)}` : ''}.`,
    };
  }
  const server = s.player('NEUTRAL', gu + 2, 19.5, gu, 26);
  const first = s.player('HOME', gu - 6, 25, gu + 2, 19.5);
  for (let k = 1; k < attackers; k++) s.player('HOME', gu - 6 - 2 * k, 25, gu, 10);
  s.ball(first);
  s.pass(first, server, 1);
  s.line('SOLID_PASS', gu + 2, 19.5, gu - 2.5, 17, 2);
  s.line('DASHED_RUN', gu - 6, 25, gu - 2.5, 17.5, 2);
  s.line('SHOT', gu - 2.5, 17, gu + 3.2, 0.3, 3);
  [1, 0.2, 1.6].forEach((back) => s.equip('BALL', Math.max(1, gu - 6 - 2 * attackers - back), 26.8));
  return {
    g: s.g,
    details: {
      ...shared, title: 'Lay-off and Finish',
      rulesAndScoring: "Pass into the server, run onto the lay-off and finish first time. Join the back of the queue. Keeper's save restarts with the next player.",
      coachingPoints: ['Shape the body before the ball arrives', 'Low and hard across the keeper to the far post', 'Follow in for rebounds'],
    },
    message: `Finishing at the edge of the box: pass into the server, run onto the lay-off, shoot first time. ${players(attackers)} in the queue${defenders ? `, ${defenders} defending` : ''}.`,
  };
}

// ---- plain grid ----

function plainGrid(text: string, d: Dims | null, metres: boolean): Built {
  const { s, w, l, u0, v0, cu } = place(text, d?.a ?? 20, d?.b ?? 20);
  s.zone(u0, v0, u0 + w, v0 + l, WHITE, 0.08);
  s.cones(...corners(u0, v0, w, l));
  const asked = int(text.match(PLAYERS)), n = asked === undefined ? 0 : clamp(asked, 1, 24);
  const dribbling = /\bdribbl/.test(text);
  spread(n, u0 + w * 0.15, v0 + l * 0.15, u0 + w * 0.85, v0 + l * 0.85).forEach((p) => { const id = s.player('HOME', p.x, p.y); if (dribbling) s.ball(id); });
  const size = sizeText(w, l, metres);
  if (v0 >= 2.5) s.label(cu, v0 - 1.3, size);
  return {
    g: s.g,
    details: { title: `${size} Grid`, durationMinutes: 10, fieldDimensions: size, intensityLoad: 'LOW_TECHNICAL', tags: dribbling ? ['Grid', 'Dribbling'] : ['Grid'] },
    message: `A ${size} grid with corner cones${n ? ` and ${players(n)}${dribbling ? ', each with a ball' : ''}` : ''}.`,
  };
}

// ---------------------------------------------------------------- editing the drill on the pitch

type Edit = [G, string];

/** Applies every clause of an edit ("add 2 defenders and narrow the grid by 5 yards"); null if any clause is not an edit. */
function edit(text: string, live: G): Edit | null {
  const clauses = text.split(/\s*(?:,|;|\band then\b|\bthen\b|\band\b)\s*/).map((c) => c.trim()).filter(Boolean);
  if (!clauses.length) return null;
  let g = live;
  const said: string[] = [];
  for (const c of clauses) {
    const r = editClause(c, g);
    if (!r) return null;
    g = r[0]; said.push(r[1]);
  }
  return [g, said.join(' ')];
}

/** "add an offside line", "draw a dashed line across", "put in a defensive line": a plain line, no arrowhead. */
const PLAIN_LINE_ASK = new RegExp(
  '^(?:please )?(?:add|draw|put|mark|show|create|set)\\s+(?:in\\s+)?(?:an?\\s+|the\\s+)?(?:(dashed|dotted|solid|straight|plain)\\s+)?' +
  '(?:(offside|defensive|defending|defence|defense|back|halfway|half-way|half)\\s+)?(?:(dashed|dotted|solid)\\s+)?line\\b(?!\\s*(?:up|of|from|between|to)\\b)');
const ADD = /^(?:add|bring in|put in|include)\s+(\d{1,2})?\s*(?:more\s+|extra\s+)?(defenders?|attackers?|players?|neutrals?|floaters?|jokers?)\b/;
const REMOVE = /^(?:remove|take (?:away|off|out)|drop|delete|lose)\s+(\d{1,2})?\s*(defenders?|attackers?|players?|neutrals?|floaters?|jokers?)\b/;
const RESIZE = /\b(narrow|widen|shrink|enlarge|lengthen|shorten|make (?:it|the grid|the box|the area)? ?(bigger|smaller|wider|narrower|longer|shorter))\b/;
/** Resize words: what is said back, and the change across and along the pitch. */
const RESIZE_WORDS: Record<string, [string, number, number]> = {
  narrow: ['Narrowed', -1, 0], narrower: ['Narrowed', -1, 0], widen: ['Widened', 1, 0], wider: ['Widened', 1, 0],
  shorten: ['Shortened', 0, -1], shorter: ['Shortened', 0, -1], lengthen: ['Lengthened', 0, 1], longer: ['Lengthened', 0, 1],
  shrink: ['Shrank', -1, -1], smaller: ['Shrank', -1, -1], enlarge: ['Enlarged', 1, 1], bigger: ['Enlarged', 1, 1],
};
const plural = (n: number, word: string) => `${n} ${word.replace(/s+$/, '')}${n === 1 ? '' : 's'}`;

function editClause(raw: string, g: G): Edit | null {
  const pl = raw.match(PLAIN_LINE_ASK);
  if (pl) return addPlainLine(g, pl[1] ?? pl[3] ?? '', pl[2] ?? '');
  // "add an attacker", "remove a defender": Android reads only digits here, but this is how people type it.
  const c = raw.replace(/^((?:add|bring in|put in|include|remove|take (?:away|off|out)|drop|delete|lose) )an? (?=(?:more |extra )?(?:defender|attacker|player|neutral|floater|joker))/, '$1');
  if (/^(please )?(tidy|clean( it)? up|clean|straighten|align|fix|neaten|line up)\b/.test(c) && !/\d+\s*players/.test(c)) {
    const r = tidy(g);
    return [r.graphic, tidyChanged(r) ? tidySummary(r) : 'Layout already tidy.'];
  }
  // Headcount
  const head = c.match(/(\d{1,2})\s*players\b/);
  if (head && /\b(rebalance|re-balance|balance|reduce|increase|instead|only|now|make it|for|to|with|cut|go)\b/.test(c) && !/^(add|remove)/.test(c)) {
    const n = clamp(int(head)!, 1, 40), out = rebalanceHeadcount(g, n);
    const count = (t: Team) => out.players.filter((p) => p.team === t).length;
    const nn = count('NEUTRAL'), k = count('GOALKEEPER');
    return [out, `Re-balanced from ${g.players.length} to ${n} players (${count('HOME')}v${count('AWAY')}${nn ? `+${nn}` : ''}${k ? ` plus ${k === 1 ? 'a keeper' : `${k} keepers`}` : ''}).`];
  }
  const add = c.match(ADD);
  if (add) {
    const n = clamp(int(add) ?? 1, 1, 11), team = teamFor(add[2], g);
    return [addPlayers(g, team ? [[team, n]] : [['HOME', Math.floor((n + 1) / 2)], ['AWAY', Math.floor(n / 2)]]), `Added ${plural(n, add[2])} in the most open space.`];
  }
  const rem = c.match(REMOVE);
  if (rem) {
    const n = clamp(int(rem) ?? 1, 1, 11), team = teamFor(rem[2], g);
    const out = team ? removeFromTeam(g, team, n) : rebalanceHeadcount(g, g.players.length - n);
    return [out, `Removed ${plural(g.players.length - out.players.length, rem[2])}.`];
  }
  const size = c.match(RESIZE);
  if (size) {
    const [said, across, along] = RESIZE_WORDS[size[2] ?? size[1]];
    const by = c.match(BY_AMOUNT);
    const amount = by ? toYd(parseFloat(by[1]), isMetres(by[2], c, g.displayUnit)) : 5;
    const out = resizeGrid(g, across * amount, along * amount);
    return out && [out, `${said} the area by ${fmt(amount, g.displayUnit === 'METERS')} ${UNIT_SHORT[g.displayUnit]}.`];
  }
  if (/^(mirror|flip)\b/.test(c)) {
    return /\b(top|bottom|vertical(ly)?|upside|up and down|ends)\b/.test(c) ? [Ops.mirrorY(g), 'Mirrored top to bottom.'] : [Ops.mirrorX(g), 'Mirrored left to right.'];
  }
  if (/^(rotate|turn)\b.*\b(pitch|field|horizontal|vertical|sideways|90)\b/.test(c) || /^make (it|the pitch) (horizontal|vertical)/.test(c)) {
    const wantH = /horizontal|sideways/.test(c) ? true : c.includes('vertical') ? false : !g.isHorizontalPitch;
    const word = wantH ? 'horizontal' : 'vertical';
    return wantH === g.isHorizontalPitch ? [g, `The pitch is already ${word}.`] : [Ops.togglePitchOrientation(g), `Turned the pitch ${word}.`];
  }
  return null;
}

/**
 * A plain line across the drill: an offside or defensive line sits with the defending team and is dashed; a halfway or
 * generic line sits across the middle and is solid unless asked.
 */
function addPlainLine(g: G, styleWord: string, kind: string): Edit {
  const lay = PitchLayout.of(g), h = g.isHorizontalPitch;
  const along = (p: Pt) => (h ? p.x : p.y), across = (p: Pt) => (h ? p.y : p.x);
  const [lo, hi] = h ? [lay.left, lay.right] : [lay.top, lay.bottom], [edge0, edge1] = h ? [lay.top, lay.bottom] : [lay.left, lay.right];
  const mid = (lo + hi) / 2;
  const team = (t: Team) => g.players.filter((p) => p.team === t);
  const line = (team('AWAY').length ? team('AWAY') : team('HOME')).map(along);
  const mean = line.reduce((a, b) => a + b, 0) / line.length;
  const defensive = /^(defen[sc]|defending|back)/.test(kind);
  let pos = mid;
  if (line.length && kind === 'offside') pos = mean < mid ? Math.min(...line) : Math.max(...line);
  else if (line.length && defensive) pos = mean;
  pos = clamp(pos, lo, hi);
  const xs = [...g.players.map(across), ...g.equipment.map(across), ...g.zones.flatMap((z) => [across(z), across({ x: z.x + z.width, y: z.y + z.height })])];
  const a0 = xs.length >= 2 ? Math.max(edge0, Math.min(...xs) - 4 * lay.upy) : edge0, a1 = xs.length >= 2 ? Math.min(edge1, Math.max(...xs) + 4 * lay.upy) : edge1;
  const dashed = /^(dashed|dotted)$/.test(styleWord) || (!styleWord && (kind === 'offside' || defensive));
  const ends = (h ? [pos, a0, pos, a1] : [a0, pos, a1, pos]) as [number, number, number, number];
  const out = Ops.addLine(g, dashed ? 'DASHED_RUN' : 'SOLID_PASS', ...ends, Ops.PLAIN_LINE, false, false)[0];
  const name = kind === 'offside' ? 'offside ' : defensive ? 'defensive ' : kind ? 'halfway ' : '';
  return [out, `Added a ${dashed ? 'dashed ' : ''}${name}line across the drill. Drag its ends to move it.`];
}

function teamFor(word: string, g: G): Team | null {
  if (word.startsWith('defender')) return g.players.some((p) => p.team === 'AWAY') || !g.players.some((p) => p.team === 'HOME') ? 'AWAY' : 'HOME';
  if (word.startsWith('attacker')) return 'HOME';
  return word.startsWith('player') ? null : 'NEUTRAL';
}

/**
 * Changes the drill area by yards across and along the pitch: the biggest zone, or the cones' box, grows or shrinks
 * about its centre and everything inside moves with it. Null when the drill has no area.
 */
export function resizeGrid(g: G, acrossYd: number, alongYd: number): G | null {
  const lay = PitchLayout.of(g), upy = lay.upy;
  const zone = g.zones.reduce<G['zones'][number] | null>((best, z) => (!best || z.width * z.height > best.width * best.height ? z : best), null);
  const marks = g.equipment.filter((e) => e.type === 'CONE' || e.type === 'DISC_MARKER'), mx = marks.map((m) => m.x), my = marks.map((m) => m.y);
  const box = zone && zone.width > 3 * upy && zone.height > 3 * upy ? bounds(zone.x, zone.y, zone.x + zone.width, zone.y + zone.height)
    : marks.length >= 3 ? bounds(Math.min(...mx), Math.min(...my), Math.max(...mx), Math.max(...my)) : null;
  if (!box) return null;
  const h = g.isHorizontalPitch, w0 = box.maxX - box.minX, h0 = box.maxY - box.minY;
  const nw = clamp(w0 + (h ? alongYd : acrossYd) * upy, 3 * upy, lay.right - lay.left), nh = clamp(h0 + (h ? acrossYd : alongYd) * upy, 3 * upy, lay.bottom - lay.top);
  const cx = clamp(box.cx, lay.left + nw / 2, lay.right - nw / 2), cy = clamp(box.cy, lay.top + nh / 2, lay.bottom - nh / 2);
  const sx = w0 > 0 ? nw / w0 : 1, sy = h0 > 0 ? nh / h0 : 1, margin = 3 * upy;
  const inside = (x: number, y: number) => x >= box.minX - margin && x <= box.maxX + margin && y >= box.minY - margin && y <= box.maxY + margin;
  const nx = (x: number) => cx + (x - box.cx) * sx, ny = (y: number) => cy + (y - box.cy) * sy;
  const shift = <T extends Pt>(p: T): T => (inside(p.x, p.y) ? { ...p, x: nx(p.x), y: ny(p.y) } : p);
  const owners = new Map(g.players.map((p) => [p.id, p]));
  // A size label inside the area ("15 x 15 yd") is rewritten to the new size.
  const metres = g.displayUnit === 'METERS', short = (world: number) => Math.round(Number(((world / upy) * (metres ? 0.9144 : 1)).toFixed(3)));
  const newSize = `${short(h ? nh : nw)} x ${short(h ? nw : nh)} ${UNIT_SHORT[g.displayUnit]}`;
  return sanitize({
    ...g,
    players: g.players.map(shift),
    equipment: g.equipment.map((e) => {
      const o = e.attachedToPlayerId ? owners.get(e.attachedToPlayerId) : undefined;
      if (!o || !inside(o.x, o.y)) return shift(e);
      return { ...e, x: e.x + nx(o.x) - o.x, y: e.y + ny(o.y) - o.y };
    }),
    lines: g.lines.map((l) => (!inside(l.startX, l.startY) && !inside(l.endX, l.endY) ? l : {
      ...l, startX: nx(l.startX), startY: ny(l.startY), endX: nx(l.endX), endY: ny(l.endY),
      controlX: l.controlX === undefined ? undefined : nx(l.controlX), controlY: l.controlY === undefined ? undefined : ny(l.controlY),
    })),
    zones: g.zones.map((z) => (inside(z.x + z.width / 2, z.y + z.height / 2) ? { ...z, x: nx(z.x), y: ny(z.y), width: z.width * sx, height: z.height * sy } : z)),
    labels: g.labels.map(shift).map((t) => (/^\d+(\.\d+)?\s*x\s*\d+(\.\d+)?\s*(yd|m|yards|metres|meters)$/.test(t.text.trim().toLowerCase()) ? { ...t, text: newSize } : t)),
  });
}
