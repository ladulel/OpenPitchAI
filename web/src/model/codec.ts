/**
 * Reads and writes .openpitchai files exactly like app/.../Codec.kt (kotlinx.serialization with
 * ignoreUnknownKeys=false, encodeDefaults=false, explicitNulls=false):
 *  - unknown keys are rejected, enums must match, required fields must be present, Int fields must be integers;
 *  - on write, fields equal to their Kotlin default are omitted, nulls are omitted, ids and
 *    graphic.isHorizontalPitch are always written, and keys follow the Kotlin declaration order.
 */
import type { Exercise, G, Graphic, OpenPitchFile, Pack, Session } from './types';
import { EQUIPMENT_TYPES, INTENSITY_LOADS, LINE_STYLES, PITCH_PRESETS, TEAMS, ZONE_SHAPES } from './types';

export class CodecError extends Error {}

type Kind =
  | { t: 'str' } | { t: 'int' } | { t: 'num' } | { t: 'bool' }
  | { t: 'enum'; values: readonly string[] }
  | { t: 'obj'; spec: Spec }
  | { t: 'list'; of: Kind };

interface Field {
  name: string;
  kind: Kind;
  required?: boolean;
  /** Kotlin default: omitted on write when equal. `[]` means an empty list. */
  def?: unknown;
  /** @EncodeDefault: always written. */
  always?: boolean;
}
type Spec = { name: string; fields: Field[] };

const str: Kind = { t: 'str' };
const int: Kind = { t: 'int' };
const num: Kind = { t: 'num' };
const bool: Kind = { t: 'bool' };
const en = (values: readonly string[]): Kind => ({ t: 'enum', values });
const obj = (spec: Spec): Kind => ({ t: 'obj', spec });
const list = (of: Kind): Kind => ({ t: 'list', of });

const TriggerSpec: Spec = { name: 'Trigger', fields: [
  { name: 'ifCondition', kind: str, required: true }, { name: 'thenAction', kind: str, required: true }] };
const KitSpec: Spec = { name: 'Kit', fields: [
  { name: 'name', kind: str }, { name: 'primaryColorHex', kind: str, required: true },
  { name: 'secondaryColorHex', kind: str }, { name: 'gkColorHex', kind: str }] };
const PlayerSpec: Spec = { name: 'Player', fields: [
  { name: 'id', kind: str, required: true, always: true }, { name: 'x', kind: num, required: true }, { name: 'y', kind: num, required: true },
  { name: 'team', kind: en(TEAMS), required: true }, { name: 'label', kind: str, required: true },
  { name: 'facingAngle', kind: num }, { name: 'scale', kind: num, def: 1 }, { name: 'linkedUnitId', kind: str },
  { name: 'showCoverShadow', kind: bool, def: false }, { name: 'showGkAngleArc', kind: bool, def: false }, { name: 'squadPlayerId', kind: str }] };
const EquipmentSpec: Spec = { name: 'Equipment', fields: [
  { name: 'id', kind: str, required: true, always: true }, { name: 'type', kind: en(EQUIPMENT_TYPES), required: true },
  { name: 'x', kind: num, required: true }, { name: 'y', kind: num, required: true }, { name: 'rotation', kind: num, def: 0 },
  { name: 'colorHex', kind: str }, { name: 'scale', kind: num, def: 1 }, { name: 'attachedToPlayerId', kind: str }] };
const LineSpec: Spec = { name: 'Line', fields: [
  { name: 'id', kind: str, required: true, always: true }, { name: 'style', kind: en(LINE_STYLES), required: true },
  { name: 'startX', kind: num, required: true }, { name: 'startY', kind: num, required: true },
  { name: 'endX', kind: num, required: true }, { name: 'endY', kind: num, required: true },
  { name: 'controlX', kind: num }, { name: 'controlY', kind: num }, { name: 'hasArrow', kind: bool, def: true },
  { name: 'colorHex', kind: str }, { name: 'strokeWidth', kind: num, def: 4 }, { name: 'sequenceNumber', kind: int }] };
const ZoneSpec: Spec = { name: 'Zone', fields: [
  { name: 'id', kind: str, required: true, always: true }, { name: 'shape', kind: en(ZONE_SHAPES), def: 'RECTANGLE' },
  { name: 'x', kind: num, required: true }, { name: 'y', kind: num, required: true },
  { name: 'width', kind: num, required: true }, { name: 'height', kind: num, required: true },
  { name: 'colorHex', kind: str }, { name: 'alpha', kind: num, def: 0.2 }, { name: 'isLocked', kind: bool, def: false }, { name: 'zIndex', kind: int, def: 0 }] };
const LabelSpec: Spec = { name: 'Label', fields: [
  { name: 'id', kind: str, required: true, always: true }, { name: 'x', kind: num, required: true }, { name: 'y', kind: num, required: true },
  { name: 'text', kind: str, required: true }, { name: 'colorHex', kind: str }, { name: 'rotation', kind: num, def: 0 }] };
const GraphicSpec: Spec = { name: 'Graphic', fields: [
  { name: 'pitch', kind: en(PITCH_PRESETS), required: true }, { name: 'isHorizontalPitch', kind: bool, def: true, always: true },
  { name: 'showVerticalChannels', kind: bool, def: false }, { name: 'showFieldThirds', kind: bool, def: false },
  { name: 'unitsPerYard', kind: num, def: 25 }, { name: 'displayUnit', kind: en(['YARDS', 'METERS']), def: 'YARDS' },
  { name: 'homeKit', kind: obj(KitSpec) }, { name: 'awayKit', kind: obj(KitSpec) }, { name: 'neutralKit', kind: obj(KitSpec) },
  { name: 'players', kind: list(obj(PlayerSpec)), def: [] }, { name: 'equipment', kind: list(obj(EquipmentSpec)), def: [] },
  { name: 'lines', kind: list(obj(LineSpec)), def: [] }, { name: 'zones', kind: list(obj(ZoneSpec)), def: [] },
  { name: 'labels', kind: list(obj(LabelSpec)), def: [] }] };
const SquadSpec: Spec = { name: 'SquadPlayer', fields: [
  { name: 'id', kind: str, required: true, always: true }, { name: 'name', kind: str, required: true }, { name: 'number', kind: str },
  { name: 'position', kind: str }, { name: 'benchOrder', kind: int }, { name: 'subMinute', kind: int }] };
const ExerciseSpec: Spec = { name: 'Exercise', fields: [
  { name: 'id', kind: str, required: true, always: true }, { name: 'title', kind: str }, { name: 'durationMinutes', kind: int },
  { name: 'sets', kind: int }, { name: 'repsOrInterval', kind: str }, { name: 'fieldDimensions', kind: str },
  { name: 'intensityLoad', kind: en(INTENSITY_LOADS) }, { name: 'setupNotes', kind: str }, { name: 'rulesAndScoring', kind: str },
  { name: 'coachingPoints', kind: list(str), def: [] }, { name: 'triggers', kind: list(obj(TriggerSpec)), def: [] },
  { name: 'tags', kind: list(str), def: [] }, { name: 'parentExerciseId', kind: str },
  { name: 'updatedAt', kind: str }, { name: 'authorId', kind: str },
  { name: 'graphic', kind: obj(GraphicSpec), required: true }] };
const SessionSpec: Spec = { name: 'Session', fields: [
  { name: 'id', kind: str, required: true, always: true }, { name: 'title', kind: str }, { name: 'date', kind: str },
  { name: 'ageGroup', kind: str }, { name: 'playerCount', kind: int }, { name: 'topicTags', kind: list(str), def: [] },
  { name: 'targetDurationMinutes', kind: int }, { name: 'intensity', kind: int }, { name: 'debriefNotes', kind: str },
  { name: 'isMatchdayLineup', kind: bool, def: false }, { name: 'squadRoster', kind: list(obj(SquadSpec)), def: [] },
  { name: 'updatedAt', kind: str }, { name: 'authorId', kind: str },
  { name: 'exercises', kind: list(obj(ExerciseSpec)), required: true }] };
const PackSpec: Spec = { name: 'Pack', fields: [
  { name: 'name', kind: str, required: true }, { name: 'author', kind: str }, { name: 'license', kind: str },
  { name: 'description', kind: str }, { name: 'exercises', kind: list(obj(ExerciseSpec)), required: true }] };
const FileSpec: Spec = { name: 'OpenPitchFile', fields: [
  { name: 'app', kind: str, required: true, always: true }, { name: 'schemaVersion', kind: int, required: true, always: true },
  { name: 'kind', kind: en(['session', 'exercise', 'pack']), required: true },
  { name: 'session', kind: obj(SessionSpec) }, { name: 'exercise', kind: obj(ExerciseSpec) }, { name: 'pack', kind: obj(PackSpec) }] };

// ---- decode ----

function read(kind: Kind, v: unknown, at: string): unknown {
  switch (kind.t) {
    case 'str':
      if (typeof v !== 'string') throw new CodecError(`${at}: expected a string`);
      return v;
    case 'int':
      if (typeof v !== 'number' || !Number.isInteger(v)) throw new CodecError(`${at}: expected an integer`);
      return v;
    case 'num':
      if (typeof v !== 'number' || !Number.isFinite(v)) throw new CodecError(`${at}: expected a number`);
      return v;
    case 'bool':
      if (typeof v !== 'boolean') throw new CodecError(`${at}: expected true or false`);
      return v;
    case 'enum':
      if (typeof v !== 'string' || !kind.values.includes(v)) throw new CodecError(`${at}: unknown value ${JSON.stringify(v)}`);
      return v;
    case 'list':
      if (!Array.isArray(v)) throw new CodecError(`${at}: expected a list`);
      return v.map((x, i) => read(kind.of, x, `${at}[${i}]`));
    case 'obj':
      return readObj(kind.spec, v, at);
  }
}

function readObj(spec: Spec, v: unknown, at: string): Record<string, unknown> {
  if (typeof v !== 'object' || v === null || Array.isArray(v)) throw new CodecError(`${at}: expected an object`);
  const src = v as Record<string, unknown>;
  const known = new Set(spec.fields.map((f) => f.name));
  for (const k of Object.keys(src)) {
    if (!known.has(k)) throw new CodecError(`Unknown key '${k}' in ${spec.name} at ${at}`);
  }
  const out: Record<string, unknown> = {};
  for (const f of spec.fields) {
    const x = src[f.name];
    if (x === undefined || x === null) {
      if (f.required) throw new CodecError(`${at}.${f.name} is required`);
      continue;
    }
    out[f.name] = read(f.kind, x, `${at}.${f.name}`);
  }
  return out;
}

const LOOSE = { player: PlayerSpec, equipment: EquipmentSpec, line: LineSpec, zone: ZoneSpec, label: LabelSpec, kit: KitSpec, exercise: ExerciseSpec, graphic: GraphicSpec };

/**
 * Reads one element that did not come from a file (an AI reply): unknown and unusable fields are left out, numbers may
 * arrive as text, and null means a required field is missing or wrong.
 */
export function readLoose<T>(what: keyof typeof LOOSE, v: unknown, skip: string[] = []): T | null {
  if (typeof v !== 'object' || v === null || Array.isArray(v)) return null;
  const src = v as Record<string, unknown>, out: Record<string, unknown> = {};
  for (const f of LOOSE[what].fields) {
    if (skip.includes(f.name)) continue;
    let x = src[f.name];
    if ((f.kind.t === 'num' || f.kind.t === 'int') && typeof x === 'string' && x.trim()) x = Number(x);
    if (f.kind.t === 'int' && typeof x === 'number' && Number.isFinite(x)) x = Math.round(x);
    if (f.kind.t === 'list' && Array.isArray(x)) { const of = f.kind.of; x = x.filter((i) => { try { read(of, i, ''); return true; } catch { return false; } }); }
    try { if (x !== undefined && x !== null) { out[f.name] = read(f.kind, x, f.name); continue; } } catch { /* left out */ }
    if (f.required) return null;
  }
  return out as T;
}

/** Parses and checks header and payload; unknown fields are rejected. Range checks: see validate(). */
export function decode(text: string): OpenPitchFile {
  let json: unknown;
  try { json = JSON.parse(text); } catch { throw new CodecError('Not a JSON file'); }
  const file = readObj(FileSpec, json, '$') as unknown as OpenPitchFile;
  if (file.app !== 'OpenPitchAI') throw new CodecError(`Not an OpenPitchAI file (app='${file.app}')`);
  if (file.schemaVersion !== 1) throw new CodecError(`Unsupported schemaVersion ${file.schemaVersion}`);
  const ok = file.kind === 'session' ? !!file.session : file.kind === 'exercise' ? !!file.exercise : !!file.pack;
  if (!ok) throw new CodecError(`kind='${file.kind}' but that payload is missing`);
  return file;
}

export const decodeFromJson = (json: unknown) => decode(JSON.stringify(json));

// ---- encode ----

const isDefault = (f: Field, v: unknown) =>
  Array.isArray(f.def) ? Array.isArray(v) && v.length === 0 : f.def !== undefined && v === f.def;

function write(kind: Kind, v: unknown): unknown {
  if (kind.t === 'obj') return writeObj(kind.spec, v as Record<string, unknown>);
  if (kind.t === 'list') return (v as unknown[]).map((x) => write(kind.of, x));
  return v;
}

function writeObj(spec: Spec, v: Record<string, unknown>): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const f of spec.fields) {
    let x = v[f.name];
    if ((x === undefined || x === null) && f.always && f.def !== undefined) x = f.def;
    if (x === undefined || x === null) continue;
    if (!f.always && isDefault(f, x)) continue;
    out[f.name] = write(f.kind, x);
  }
  return out;
}

export function encodeFile(file: OpenPitchFile, pretty = false): string {
  const v = writeObj(FileSpec, { ...file, app: 'OpenPitchAI', schemaVersion: 1 } as unknown as Record<string, unknown>);
  return pretty ? JSON.stringify(v, null, 2) : JSON.stringify(v);
}

export const fileOf = {
  session: (session: Session): OpenPitchFile => ({ app: 'OpenPitchAI', schemaVersion: 1, kind: 'session', session }),
  exercise: (exercise: Exercise): OpenPitchFile => ({ app: 'OpenPitchAI', schemaVersion: 1, kind: 'exercise', exercise }),
  pack: (pack: Pack): OpenPitchFile => ({ app: 'OpenPitchAI', schemaVersion: 1, kind: 'pack', pack }),
};

export const encodeSession = (s: Session, pretty = false) => encodeFile(fileOf.session(s), pretty);
export const encodeExercise = (e: Exercise, pretty = false) => encodeFile(fileOf.exercise(e), pretty);

/** Plain, normalized JSON value of a file (what encode writes), for hashing and comparisons. */
export const normalized = (file: OpenPitchFile) => JSON.parse(encodeFile(file));

// ---- editor form: Kotlin defaults applied ----

export function toG(g: Graphic): G {
  return {
    pitch: g.pitch,
    isHorizontalPitch: g.isHorizontalPitch ?? true,
    showVerticalChannels: g.showVerticalChannels ?? false,
    showFieldThirds: g.showFieldThirds ?? false,
    unitsPerYard: g.unitsPerYard ?? 25,
    displayUnit: g.displayUnit ?? 'YARDS',
    homeKit: g.homeKit, awayKit: g.awayKit, neutralKit: g.neutralKit,
    players: g.players ?? [], equipment: g.equipment ?? [], lines: g.lines ?? [], zones: g.zones ?? [], labels: g.labels ?? [],
  };
}

/** Back to the file form, dropping defaulted and undefined fields (deep). */
export function fromG(g: G): Graphic {
  return writeObj(GraphicSpec, g as unknown as Record<string, unknown>) as unknown as Graphic;
}

// ---- sanitize (Codec.sanitize): clamp numbers into the ranges the schema allows ----

const finiteOr = (v: number | undefined, d: number) => (v === undefined || !Number.isFinite(v) ? d : v);
const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));
const coord = (v: number) => clamp(finiteOr(v, 500), 0, 1000);
const angle = (v: number) => clamp(finiteOr(v, 0), -360, 360);

export function sanitizeGraphic(g: Graphic): Graphic {
  const G = toG(g);
  return fromG({
    ...G,
    unitsPerYard: clamp(finiteOr(G.unitsPerYard, 25), 4, 100),
    players: G.players.map((p) => ({ ...p, x: coord(p.x), y: coord(p.y), facingAngle: p.facingAngle === undefined ? undefined : angle(p.facingAngle), scale: clamp(finiteOr(p.scale ?? 1, 1), 0.3, 3) })),
    equipment: G.equipment.map((e) => ({ ...e, x: coord(e.x), y: coord(e.y), rotation: angle(e.rotation ?? 0), scale: clamp(finiteOr(e.scale ?? 1, 1), 0.3, 3) })),
    lines: G.lines.map((l) => ({
      ...l, startX: coord(l.startX), startY: coord(l.startY), endX: coord(l.endX), endY: coord(l.endY),
      controlX: l.controlX === undefined ? undefined : coord(l.controlX), controlY: l.controlY === undefined ? undefined : coord(l.controlY),
      strokeWidth: clamp(finiteOr(l.strokeWidth ?? 4, 4), 1, 20), sequenceNumber: l.sequenceNumber === undefined ? undefined : clamp(l.sequenceNumber, 1, 99),
    })),
    zones: G.zones.map((z) => ({ ...z, x: coord(z.x), y: coord(z.y), width: clamp(finiteOr(z.width, 1), 1, 1000), height: clamp(finiteOr(z.height, 1), 1, 1000), alpha: clamp(finiteOr(z.alpha ?? 0.2, 0.2), 0, 1) })),
    labels: G.labels.map((t) => ({ ...t, x: coord(t.x), y: coord(t.y), rotation: angle(t.rotation ?? 0) })),
  });
}

export function sanitizeExercise(e: Exercise): Exercise {
  return {
    ...e,
    durationMinutes: e.durationMinutes === undefined ? undefined : clamp(e.durationMinutes, 1, 300),
    sets: e.sets === undefined ? undefined : clamp(e.sets, 1, 50),
    graphic: sanitizeGraphic(e.graphic),
  };
}

export function sanitizeSession(s: Session): Session {
  return {
    ...s,
    playerCount: s.playerCount === undefined ? undefined : clamp(s.playerCount, 1, 40),
    targetDurationMinutes: s.targetDurationMinutes === undefined ? undefined : clamp(s.targetDurationMinutes, 1, 300),
    intensity: s.intensity === undefined ? undefined : clamp(s.intensity, 0, 10),
    exercises: s.exercises.map(sanitizeExercise),
  };
}

// ---- validate (Codec.validate): problems sanitize does not repair ----

const HEX = /^#[0-9A-Fa-f]{6}$/;

export function validate(file: OpenPitchFile): string[] {
  const out: string[] = [];
  const check = (e: Exercise) => {
    const at = `exercise '${e.id}'`;
    if (e.id.length === 0 || e.id.length > 64) out.push(`${at}: id must be 1..64 chars`);
    const g = toG(e.graphic);
    const ids = [...g.players, ...g.equipment, ...g.lines, ...g.zones, ...g.labels].map((x) => x.id);
    const seen = new Set<string>();
    for (const id of ids) { if (seen.has(id)) out.push(`${at}: duplicate element id '${id}'`); seen.add(id); }
    const playerIds = new Set(g.players.map((p) => p.id));
    for (const eq of g.equipment) if (eq.attachedToPlayerId && !playerIds.has(eq.attachedToPlayerId)) out.push(`${at}: ${eq.id} attached to unknown player '${eq.attachedToPlayerId}'`);
    const colours = [
      ...g.equipment.map((x) => x.colorHex), ...g.lines.map((x) => x.colorHex), ...g.zones.map((x) => x.colorHex), ...g.labels.map((x) => x.colorHex),
      ...[g.homeKit, g.awayKit, g.neutralKit].flatMap((k) => (k ? [k.primaryColorHex, k.secondaryColorHex, k.gkColorHex] : [])),
    ].filter((c): c is string => !!c);
    for (const c of colours) if (!HEX.test(c)) out.push(`${at}: bad colour '${c}'`);
    for (const p of g.players) if (p.label.length > 12) out.push(`${at}: player label too long '${p.label}'`);
  };
  file.session?.exercises.forEach(check);
  if (file.exercise) check(file.exercise);
  file.pack?.exercises.forEach(check);
  return out;
}
