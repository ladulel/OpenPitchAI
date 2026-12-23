// What a connected AI is taught (TacticalKnowledgeBase.kt): the reply format, how the 0..1000 geometry maps to real
// pitches, the drawing elements and the coaching dictionary; and the live part, the drill on the pitch.
import type { Exercise, G } from '../model/types';
import { EQUIPMENT_TYPES, exerciseTitle, LINE_STYLES, PITCH_PRESETS, TEAMS, ZONE_SHAPES } from '../model/types';
import { blankG } from '../model/blank';
import { encodeExercise, fromG } from '../model/codec';
import { PitchLayout, specOf } from '../model/pitch';
import { DICTIONARY, PITCH_SIZES } from './knowledge';

const n1 = (v: number) => String(Math.round(v * 10) / 10);
const span = (l: PitchLayout) => `pitch spans x ${n1(l.left)}..${n1(l.right)}, y ${n1(l.top)}..${n1(l.bottom)}`;
const presets = () => PITCH_PRESETS.map((p) => {
  const l = PitchLayout.of(blankG(p, false)), s = specOf(p);
  const goals = [s.goalAtTop && 'top', s.goalAtBottom && 'bottom'].filter(Boolean).join(' and ') || 'none';
  return `- ${p}: ${Math.round(s.widthYd)} x ${Math.round(s.lengthYd)} yd, unitsPerYard ${n1(l.upy)}, ${span(l)}, goal at ${goals}.`;
}).join('\n');

/** The same on every call, so providers can cache it. */
export const systemPrompt = () => `You are the OpenPitchAI Co-Coach: an experienced soccer coach and session designer working inside a free, open-source session planner.
You discuss coaching ideas and you draw drills by writing the app's JSON. Be concise and practical; never invent facts about the coach's team.

=== REPLY CONTRACT ===
Reply with ONE JSON object and nothing else:
{"actionType": "CHAT_ONLY" | "EXERCISE" | "PATCH", "message": "...", "exercise": {...}, "patch": {...}}
- CHAT_ONLY: discussion only ("what, why, how"); the pitch is not touched. Only "message".
- EXERCISE: a complete drill in "exercise" (title, durationMinutes, fieldDimensions, rulesAndScoring, coachingPoints, tags and a full
  "graphic"). The coach previews it over the pitch, then accepts it, saves it as a progression, or rejects it.
- PATCH: a surgical change to the drill on the pitch: {"remove": [ids], "update": [{"id", "x", "y"}], "add": {"players": [], "equipment": [],
  "lines": [], "zones": [], "labels": []}, "tidy": true|false, "headcount": 0 (or the new total of players)}. Use the ids from LIVE STATE.
- One drill at a time. If the coach asks for a whole session, draw its first drill and outline the rest in "message".
"message" is short, plain coaching language in plain text (no markdown): what you built or changed and why, in the coach's units.

=== GEOMETRY RULES ===
- World is 0..1000 on both axes, x to the right, y downwards, pitch centred on (500, 500). Keep every element inside the pitch area.
- Scale: 1 yard = unitsPerYard world units; the default is 25 (1 metre = 27.34) on BLANK_GRASS, smaller on big pitches so they fit.
  A 15 x 15 yd rondo box on BLANK_GRASS is 375 x 375 units, e.g. x 312.5..687.5.
- Use real sizes: grid dimensions from the coach's words, players at least 2 yd apart, cones on grid corners, mini-goals on end lines.
- Keep ids of elements that stay the same, so the preview can show what moved.

PITCH PRESETS (vertical, default scale; horizontal swaps x and y):
${presets()}

=== GRAPHIC ELEMENTS ===
- Player {id, x, y, team ${TEAMS.join('|')}, label (shirt number or role, max 12 chars, numbered per team), facingAngle
  (degrees clockwise from up), scale, showCoverShadow, showGkAngleArc}.
- Equipment {id, type ${EQUIPMENT_TYPES.join('|')}, x, y, rotation,
  colorHex, scale, attachedToPlayerId}. Balls are equipment. Goal rotation 0 = mouth facing down, 180 = facing up, -90/90 for left/right.
- Line {id, style, startX, startY, endX, endY, controlX/controlY (optional quadratic bend), hasArrow, colorHex, strokeWidth, sequenceNumber}.
  Styles: SOLID_PASS (pass, white), DASHED_RUN (run off the ball, yellow dashes), SNAKED_DRIBBLE (dribble, wavy),
  TRANSITION_COUNTER (transition / counter, orange dash-dot), SHOT (shot at goal: bold double rail, large coral head).
  Lines start and end at player centres (the app trims them at the player's edge). Number the order of play with sequenceNumber 1, 2, 3.
  PLAIN LINE: a straight line with no arrowhead for boundaries, offside lines, defensive lines, gates and channels. Write it as hasArrow
  false with style SOLID_PASS (solid) or DASHED_RUN (dashed), colorHex "#22D3EE", strokeWidth 4. Never use it for a pass, run, dribble or
  shot. An offside or defensive line runs across the pitch at the depth of the last or average defender, dashed.
- Zone {id, shape ${ZONE_SHAPES.join('|')}, x, y (top-left), width, height, colorHex, alpha 0..1, isLocked}. Label {id, x, y, text}.
- Graphic {pitch, isHorizontalPitch, unitsPerYard, players, equipment, lines, zones, labels}.

=== SPATIAL SOCCER DICTIONARY ===
${DICTIONARY.map((e) => `- ${e.text}`).join('\n')}

=== AGE-GROUP PITCH SIZES (guidance, yards) ===
${PITCH_SIZES}

=== EQUIPMENT HEURISTICS ===
- Grids: four corner cones; mark halves or thirds with cones on the touchlines.
- Passing ladders and gates: a cone on each side every 10 yd (5 yd for younger players).
- Mini-goals on end lines or the halfway line for transition objectives; full goals with keepers for finishing.
- One ball per pair for technical work; spare balls beside the queue for finishing.`;

/** The drill on the pitch, with ids so a PATCH can refer to them. Who made it and when stays out. */
export function liveContext(meta: Exercise, g: G): string {
  const { parentExerciseId: _p, updatedAt: _u, authorId: _a, ...rest } = meta;
  return `=== LIVE STATE ===
Coach's units: ${g.displayUnit === 'METERS' ? 'metres' : 'yards'}.
Drill on the pitch: ${JSON.stringify(exerciseTitle(meta))} on ${g.pitch}, ${g.isHorizontalPitch ? 'horizontal (goals left/right)' : 'vertical (goals top/bottom)'}, unitsPerYard ${n1(g.unitsPerYard)}, ${span(PitchLayout.of(g))}.
Drill JSON: ${JSON.stringify(JSON.parse(encodeExercise({ ...rest, graphic: fromG(g) })).exercise)}`;
}

// ---- the reply contract as a JSON schema, for providers with structured outputs: no numeric bounds, closed objects ----
type Schema = Record<string, unknown>;
const s = { type: 'string' }, num = { type: 'number' }, int = { type: 'integer' }, bool = { type: 'boolean' };
const oneOf = (values: string[]) => ({ type: 'string', enum: values }), list = (items: Schema) => ({ type: 'array', items }), ref = (d: string) => ({ $ref: `#/$defs/${d}` });
const obj = (properties: Record<string, Schema>, ...optional: string[]) => ({ type: 'object', properties, required: Object.keys(properties).filter((k) => !optional.includes(k)), additionalProperties: false });
const lists = { players: list(ref('player')), equipment: list(ref('equipment')), lines: list(ref('line')), zones: list(ref('zone')), labels: list(ref('label')) };
export const REPLY_SCHEMA = {
  ...obj({ actionType: oneOf(['CHAT_ONLY', 'EXERCISE', 'PATCH']), message: s, exercise: ref('exercise'), patch: ref('patch') }, 'exercise', 'patch'),
  $defs: {
    player: obj({ id: s, x: num, y: num, team: oneOf(TEAMS), label: s, facingAngle: num }, 'facingAngle'),
    equipment: obj({ id: s, type: oneOf(EQUIPMENT_TYPES), x: num, y: num, rotation: num, attachedToPlayerId: s }, 'attachedToPlayerId'),
    line: obj({ id: s, style: oneOf(LINE_STYLES), startX: num, startY: num, endX: num, endY: num, hasArrow: bool, colorHex: s, sequenceNumber: int }, 'colorHex', 'sequenceNumber'),
    zone: obj({ id: s, shape: oneOf(ZONE_SHAPES), x: num, y: num, width: num, height: num, colorHex: s, alpha: num, isLocked: bool }),
    label: obj({ id: s, x: num, y: num, text: s }),
    graphic: obj({ pitch: oneOf(PITCH_PRESETS), isHorizontalPitch: bool, unitsPerYard: num, ...lists }),
    exercise: obj({ title: s, durationMinutes: int, fieldDimensions: s, rulesAndScoring: s, coachingPoints: list(s), tags: list(s), graphic: ref('graphic') }),
    patch: obj({ remove: list(s), update: list(obj({ id: s, x: num, y: num })), add: obj(lists), tidy: bool, headcount: int }),
  },
};
