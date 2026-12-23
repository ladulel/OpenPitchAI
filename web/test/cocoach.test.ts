// The web Co-Coach against Android's own answers (fixtures/cocoach-vectors.json, written by CoCoachVectorsTest.kt),
// plus the preview, accept and reject rules.
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { respond, type Outcome } from '../src/cocoach/engine';
import { diffChanged, diffSummary, fillEmptyDetails, ghostDiff } from '../src/cocoach/ghostdiff';
import { EditorController } from '../src/editor/controller';
import { decode, encodeExercise, toG, validate, fileOf, fromG } from '../src/model/codec';
import { blankG } from '../src/model/blank';
import type { Exercise, G, Team } from '../src/model/types';

interface Case { prompt: string; horizontal: boolean; base?: number; kind: string; message: string; note: string | null; exercise?: Exercise }
const V = JSON.parse(readFileSync(new URL('./fixtures/cocoach-vectors.json', import.meta.url), 'utf8')) as { bases: Exercise[]; cases: Case[] };

type Drawn = Exclude<Outcome, { kind: 'CHAT_ONLY' }>;
const draw = (prompt: string, on: G = blankG('HALF_PITCH', false)): Drawn => {
  const o = respond(prompt, on);
  if (o.kind === 'CHAT_ONLY') throw new Error(`"${prompt}" should draw, said: ${o.message}`);
  return o;
};
const count = (g: G, t: Team) => g.players.filter((p) => p.team === t).length;

/** A drill with random ids replaced by positions, so two drawings of it can be compared. */
function shape(g: G) {
  const owner = (id?: string) => (id ? g.players.findIndex((p) => p.id === id) : -1);
  const num = (v: number | undefined, d: number | null = null) => v ?? d;
  return {
    pitch: g.pitch, horizontal: g.isHorizontalPitch, unit: g.displayUnit, upy: g.unitsPerYard,
    players: g.players.map((p) => [p.team, p.label, p.x, p.y, num(p.facingAngle)]),
    equipment: g.equipment.map((e) => [e.type, e.colorHex ?? null, e.x, e.y, num(e.rotation, 0), owner(e.attachedToPlayerId)]),
    lines: g.lines.map((l) => [l.style, l.hasArrow ?? true, l.colorHex ?? null, num(l.sequenceNumber), l.startX, l.startY, l.endX, l.endY, num(l.controlX), num(l.controlY), num(l.strokeWidth, 4)]),
    zones: g.zones.map((z) => [z.shape ?? 'RECTANGLE', z.colorHex ?? null, z.x, z.y, z.width, z.height, num(z.alpha, 0.2), z.isLocked ?? false]),
    labels: g.labels.map((t) => [t.text, t.x, t.y]),
  };
}
/** Every number within a tenth of a world unit (well under a centimetre on the grass), everything else equal. */
function differences(a: unknown, b: unknown, path = ''): string[] {
  if (typeof a === 'number' && typeof b === 'number') {
    const angle = Math.abs(Math.abs(a - b) - 360) < 0.1; // -180 and 180 are the same direction
    return Math.abs(a - b) <= 0.1 || angle ? [] : [`${path}: ${a} vs ${b}`];
  }
  if (a && b && typeof a === 'object' && typeof b === 'object') {
    const ka = Object.keys(a), kb = Object.keys(b);
    if (ka.length !== kb.length) return [`${path}: ${ka.length} vs ${kb.length} items`];
    return ka.flatMap((k) => differences((a as any)[k], (b as any)[k], `${path}/${k}`));
  }
  return a === b ? [] : [`${path}: ${JSON.stringify(a)} vs ${JSON.stringify(b)}`];
}

/** Where the web differs on purpose. */
const WEB_ONLY = new Set(['add an attacker']); // Android reads only digits here
const said = (m: string) => m.replace(' Connect an agent for open questions.', ''); // there is no agent to connect on the web

describe('the same words draw the same drill as on Android', () => {
  for (const c of V.cases.filter((x) => !WEB_ONLY.has(x.prompt))) {
    it(`${c.base === undefined ? '' : `[on ${V.bases[c.base].fieldDimensions}] `}${c.prompt || '(empty)'}${c.horizontal ? ' (horizontal)' : ''}`, () => {
      const live = c.base === undefined ? blankG('HALF_PITCH', c.horizontal) : toG(V.bases[c.base].graphic);
      const o = respond(c.prompt, live);
      expect([o.kind, o.message]).toEqual([c.kind, said(c.message)]);
      if (o.kind === 'CHAT_ONLY') return;
      expect(o.note ?? null).toBe(c.note);
      expect(differences(shape(o.graphic), shape(toG(c.exercise!.graphic))).join('\n')).toBe('');
      if (o.kind === 'EXERCISE') {
        // Android writes empty lists out; the web leaves them away.
        const theirs = Object.fromEntries(Object.entries(c.exercise!).filter(([k, v]) => k !== 'id' && k !== 'graphic' && !(Array.isArray(v) && !v.length)));
        expect(o.details).toEqual(theirs);
      }
      // What it draws is a valid file that survives a save and a load.
      const file: Exercise = { id: 'ex1', ...o.details, graphic: fromG(o.graphic) };
      expect(validate(fileOf.exercise(file))).toEqual([]);
      expect(decode(encodeExercise(file)).exercise!.graphic).toEqual(JSON.parse(JSON.stringify(file.graphic)));
    });
  }
});

describe('edits', () => {
  it('reads "an attacker" and "a defender" as one', () => {
    const rondo = draw('5v2 rondo').graphic;
    expect(count(draw('add an attacker', rondo).graphic, 'HOME')).toBe(6);
    expect(count(draw('add a defender', rondo).graphic, 'AWAY')).toBe(3);
    expect(count(draw('remove a defender', rondo).graphic, 'AWAY')).toBe(1);
  });
  it('keeps the coach\'s kits, overlays and orientation on a new drill', () => {
    const live: G = { ...blankG('HALF_PITCH', true), homeKit: { primaryColorHex: '#DC2626' }, showFieldThirds: true };
    const g = draw('4v2 rondo', live).graphic;
    expect([g.homeKit?.primaryColorHex, g.showFieldThirds, g.isHorizontalPitch]).toEqual(['#DC2626', true, true]);
  });
  it('never throws, whatever is typed', () => {
    const rondo = draw('5v2 rondo').graphic;
    for (const t of ['0v0', '99v99', '0x0 grid', '1x500 grid', 'v v v', 'add 0 players', 'remove 99 players', '0 players only', 'by by by', '((((', '\\b', '😀', 'a'.repeat(500), 'every 0 yards ladder', 'narrow by 999', 'make it make it', 'gates', '11v0 rondo', '1v0 game', '2v0 attacking the goal'])
      for (const g of [blankG('HALF_PITCH', true), rondo]) {
        const o = respond(t, g);
        expect(o.message.length).toBeGreaterThan(0);
        if (o.kind !== 'CHAT_ONLY') expect(validate(fileOf.exercise({ id: 'x', graphic: fromG(o.graphic) }))).toEqual([]);
      }
  });
});

describe('the preview (GhostDiffTest.kt)', () => {
  it('tells added, moved and removed apart', () => {
    const base = draw('5v2 rondo in a 15x15 yard square').graphic;
    const grow = draw('add 2 defenders and narrow the grid by 5 yards', base), d = ghostDiff(base, grow.graphic, grow);
    expect([d.added.size, d.removedCount, d.movedFrom.size > 0]).toEqual([2, 0, true]);
    expect(diffSummary(d)).toMatch(/^2 added · \d+ moved$/);
    const fewer = draw('remove 1 defender', base);
    expect(ghostDiff(base, fewer.graphic, fewer).removed.players.length).toBe(1);
    const same = ghostDiff(base, base, grow);
    expect([diffChanged(same), diffSummary(same)]).toEqual([false, 'No changes']);
  });
  it('accept is one undo step; reject changes nothing', () => {
    const blank = blankG('HALF_PITCH', false), c = new EditorController(blank);
    c.setViewport(400, 600, 1);
    c.showDiff(draw('5v2 rondo in a 15x15 yard square'));
    expect([c.layout().spec.preset, c.graphic === blank]).toEqual(['BLANK_GRASS', true]);
    c.rejectDiff();
    expect([c.diff, c.graphic === blank, c.canUndo]).toEqual([null, true, false]);
    c.showDiff(draw('5v2 rondo in a 15x15 yard square'));
    c.acceptDiff();
    expect([c.graphic.players.length, c.diff]).toEqual([7, null]);
    c.undo();
    expect([c.graphic === blank, c.canUndo]).toEqual([true, false]);
  });
  it('an edit or an undo drops a suggestion made for the drill as it was', () => {
    const c = new EditorController(blankG());
    c.placeAt({ t: 'player', team: 'HOME' }, 500, 500);
    c.showDiff(draw('mirror', c.graphic));
    c.undo();
    expect(c.diff).toBeNull();
  });
  it('an accepted drill fills in only what the coach left empty', () => {
    const o = draw('5v2 rondo');
    const e = fillEmptyDetails({ id: 'a', title: 'Tuesday', tags: [], graphic: fromG(blankG()) }, o.details);
    expect([e.id, e.title, e.durationMinutes, e.tags]).toEqual(['a', 'Tuesday', 12, ['Rondo', 'Possession', 'Warm-up']]);
  });
});
