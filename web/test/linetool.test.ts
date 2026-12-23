// Port of LineToolTest.kt (Android): the plain Line tool (no arrowhead) and angle snapping for every line tool.
import { describe, expect, it } from 'vitest';
import Ajv2020 from 'ajv/dist/2020';
import addFormats from 'ajv-formats';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { EditorController, sameTool } from '../src/editor/controller';
import { blankG } from '../src/model/blank';
import { snapLine } from '../src/model/linesnap';
import { LINES } from '../src/model/tokens';
import * as Ops from '../src/model/ops';
import { tidy } from '../src/model/tidy';
import { decode, encodeExercise, fromG, toG } from '../src/model/codec';
import { DockMemory, LINE_CHOICES, PLAIN_DASHED, PLAIN_SOLID, slotOf, toolLabel } from '../src/ui/editor/Dock';
import type { Exercise } from '../src/model/types';

const controller = () => new EditorController(blankG('BLANK_GRASS'));
const deg = (d: number) => (d * Math.PI) / 180;

describe('snapping math (LineToolTest.snapsLevelUprightAndDiagonalWithinFourDegrees ...)', () => {
  it('uses the tokens: 4 degrees, steps of 45', () => {
    expect(LINES.SNAP_DEG).toBe(4);
    expect(LINES.SNAP_STEP_DEG).toBe(45);
    expect(LINES.SNAP_GUIDE_DASH).toEqual([4, 5]);
    expect(LINES.SNAP_GUIDE_EXTEND).toBe(48);
  });

  it('snaps level, upright and diagonal within four degrees, keeping the length', () => {
    // 3 degrees below level -> exactly level, same length.
    const level = snapLine(100, 100, 100 + 200 * 0.99863, 100 + 200 * 0.05234)!;
    expect(level.y).toBeCloseTo(100, 4);
    expect(level.x).toBeCloseTo(300, 1);
    expect(level.axisDeg).toBe(0);
    // 2 degrees off upright, drawn upwards.
    const up = snapLine(500, 500, 500 + 100 * 0.0349, 500 - 100 * 0.99939)!;
    expect(up.x).toBeCloseTo(500, 4);
    expect(up.y).toBeCloseTo(400, 1);
    expect(up.axisDeg).toBe(90);
    // 44 degrees -> 45, with the length kept.
    const d = snapLine(0, 0, 100, 96.5688)!;
    expect(d.x).toBeCloseTo(d.y, 3);
    expect(Math.hypot(d.x, d.y)).toBeCloseTo(Math.hypot(100, 96.5688), 2);
    expect(d.axisDeg).toBe(45);
    // The other diagonal (down-left, 135 degrees).
    const e = snapLine(0, 0, -100, 97)!;
    expect(-e.x).toBeCloseTo(e.y, 3);
    expect(e.axisDeg).toBe(135);
  });

  it('a snapped level line has the very same y at both ends, an upright one the same x', () => {
    expect(snapLine(10, 123.456, 210, 123.456 + 6)!.y).toBe(123.456);
    expect(snapLine(77.7, 10, 77.7 + 5, 210)!.x).toBe(77.7);
  });

  it('a deliberate diagonal is left alone', () => {
    for (const d of [10, 20, 30, 40, 50, 60, 70, 80, 100, 125, 170, -35, -100]) {
      const r = deg(d);
      expect(snapLine(0, 0, 150 * Math.cos(r), 150 * Math.sin(r)), `${d} degrees must stay as drawn`).toBeNull();
    }
    // Just outside the window on either side of level and 45.
    for (const d of [4.5, -4.5, 40.4, 49.6]) {
      const r = deg(d);
      expect(snapLine(0, 0, 150 * Math.cos(r), 150 * Math.sin(r)), `${d}`).toBeNull();
    }
    expect(snapLine(5, 5, 5, 5), 'no length, nothing to snap').toBeNull();
  });

  it('is symmetric across every direction', () => {
    for (let target = 0; target < 360; target += 45) {
      for (const off of [-3.9, 0, 3.9]) {
        const r = deg(target + off);
        const s = snapLine(10, 10, 10 + 80 * Math.cos(r), 10 + 80 * Math.sin(r));
        expect(s, `${target} + ${off}`).not.toBeNull();
        expect(Math.hypot(s!.x - 10, s!.y - 10)).toBeCloseTo(80, 2);
        expect(s!.axisDeg).toBe(target % 180);
      }
    }
  });
});

describe('the plain Line tool', () => {
  it('is stored as an ordinary line without an arrowhead', () => {
    const c = controller();
    c.addLine('SOLID_PASS', 300, 400, 700, 400, true);
    c.addLine('DASHED_RUN', 300, 500, 700, 500, true);
    c.addLine('SOLID_PASS', 300, 600, 700, 600);   // a pass keeps its arrowhead
    const [solid, dashed, pass] = c.graphic.lines;
    expect(solid.hasArrow).toBe(false); expect(dashed.hasArrow).toBe(false); expect(pass.hasArrow ?? true).toBe(true);
    expect(Ops.isPlain(solid)).toBe(true); expect(Ops.isPlain(dashed)).toBe(true); expect(Ops.isPlain(pass)).toBe(false);
    expect(solid.style).toBe('SOLID_PASS'); expect(dashed.style).toBe('DASHED_RUN');
    expect(solid.colorHex).toBe('#22D3EE');
    expect(Ops.PLAIN_LINE).toBe('#22D3EE');
    expect(solid.strokeWidth).toBe(Ops.defaultStroke('SOLID_PASS'));   // matches a pass
    expect(solid.sequenceNumber, 'no badge unless 1-2-3 is on').toBeUndefined();
    expect(pass.colorHex).toBe(Ops.lineDefaultColor('SOLID_PASS'));
    expect(Ops.PLAIN_LINE.toUpperCase()).not.toBe(Ops.lineDefaultColor('SOLID_PASS').toUpperCase());
  });

  it('a dribble, shot or counter without an arrowhead is not plain', () => {
    for (const style of ['SNAKED_DRIBBLE', 'SHOT', 'TRANSITION_COUNTER'] as const) {
      expect(Ops.isPlain({ id: 'x', style, startX: 0, startY: 0, endX: 1, endY: 1, hasArrow: false })).toBe(false);
    }
  });

  it('gets a badge only when numbering is on', () => {
    const c = controller();
    c.autoNumberLines = true;
    c.addLine('SOLID_PASS', 300, 400, 700, 400, true);
    expect(c.graphic.lines[0].sequenceNumber).toBe(1);
  });

  it('the Arrow toggle still works on both kinds', () => {
    const c = controller();
    c.addLine('SOLID_PASS', 300, 400, 700, 400, true);
    c.select(new Set([c.graphic.lines[0].id]));
    c.toggleArrow();
    expect(c.graphic.lines[0].hasArrow).toBe(true);
    expect(Ops.isPlain(c.graphic.lines[0])).toBe(false);
    c.toggleArrow();
    expect(c.graphic.lines[0].hasArrow).toBe(false);
    expect(Ops.isPlain(c.graphic.lines[0])).toBe(true);
    c.undo(); c.undo();
    expect(c.graphic.lines[0].hasArrow).toBe(false);
  });

  it('its colour is sticky and separate from the pass colour', () => {
    const c = controller();
    expect(c.lineColorFor('SOLID_PASS', true)).toBe('#22D3EE');
    c.addLine('SOLID_PASS', 300, 400, 700, 400, true);
    c.select(new Set([c.graphic.lines[0].id]));
    c.recolorSelection('#DC2626');
    expect(c.lineColorFor('SOLID_PASS', true)).toBe('#DC2626');
    expect(c.lineColorFor('DASHED_RUN', true)).toBe('#DC2626');
    expect(c.lineColorFor('SOLID_PASS'), 'the pass colour is untouched').toBe(Ops.lineDefaultColor('SOLID_PASS'));
    c.addLine('DASHED_RUN', 300, 500, 700, 500, true);
    expect(c.graphic.lines.at(-1)!.colorHex).toBe('#DC2626');
  });

  it('tool memory and the tray order match Android', () => {
    expect(slotOf(PLAIN_DASHED)).toBe('PASS');
    expect(slotOf({ t: 'line', style: 'DASHED_RUN' })).toBe('RUN');
    const mem = new DockMemory();
    mem.note(PLAIN_DASHED);
    expect(mem.toolFor('PASS')).toEqual(PLAIN_DASHED);
    expect(mem.label('PASS'), 'a dashed line is still labelled Line').toBe('Line');
    mem.note({ t: 'line', style: 'TRANSITION_COUNTER' });
    expect(mem.toolFor('PASS')).toEqual({ t: 'line', style: 'TRANSITION_COUNTER' });
    expect(mem.label('PASS')).toBe('Counter');
    mem.note({ t: 'line', style: 'DASHED_RUN' });   // the Run cell does not overwrite the Pass cell
    expect(mem.toolFor('PASS')).toEqual({ t: 'line', style: 'TRANSITION_COUNTER' });
    expect(LINE_CHOICES.map((c) => c.label)).toEqual(['Line', 'Dashed', 'Pass', 'Run', 'Dribble', 'Shot', 'Counter']);
    expect(LINE_CHOICES.map((c) => !!(c.tool as { plain?: boolean }).plain)).toEqual([true, true, false, false, false, false, false]);
    expect(toolLabel(PLAIN_SOLID)).toBe('Line');
    expect(toolLabel(PLAIN_DASHED)).toBe('Dashed line');
    expect(sameTool(PLAIN_SOLID, { t: 'line', style: 'SOLID_PASS', plain: true })).toBe(true);
    expect(sameTool(PLAIN_SOLID, { t: 'line', style: 'SOLID_PASS' })).toBe(false);
  });

  it('survives a file round trip with hasArrow false written, and validates against the schema', () => {
    const c = controller();
    c.addLine('SOLID_PASS', 300, 400, 700, 400, true);
    c.addLine('DASHED_RUN', 300, 500, 700, 500, true);
    const ex: Exercise = { id: 'ex-t', title: 'Lines', graphic: fromG(c.graphic) };
    const text = encodeExercise(ex);
    expect(text).toContain('"hasArrow":false');
    const back = toG(decode(text).exercise!.graphic);
    expect(back.lines.length).toBe(2);
    expect(back.lines.every((l) => l.hasArrow === false && Ops.isPlain(l))).toBe(true);
    const root = resolve(__dirname, '../..');
    const ajv = new Ajv2020({ allErrors: true, strict: false });
    addFormats(ajv);
    const check = ajv.compile(JSON.parse(readFileSync(resolve(root, 'schema/openpitchai.schema.json'), 'utf8')));
    expect(check(JSON.parse(text)), ajv.errorsText(check.errors)).toBe(true);
  });

  it('Tidy does not reattach a plain line to a player', () => {
    let g = blankG('BLANK_GRASS');
    g = Ops.addPlayer(g, 'HOME', 500, 500)[0];
    g = Ops.addLine(g, 'SOLID_PASS', 520, 500, 520, 700, Ops.PLAIN_LINE, false, false)[0];
    const out = tidy(g).graphic.lines[0];
    expect(out.startX).toBeCloseTo(520, 2); expect(out.endX).toBeCloseTo(520, 2);
    // A pass at the same place IS pulled to the player (the tidy still works for arrows).
    let h = Ops.addPlayer(blankG('BLANK_GRASS'), 'HOME', 500, 500)[0];
    h = Ops.addLine(h, 'SOLID_PASS', 520, 500, 520, 700)[0];
    const pass = tidy(h).graphic.lines[0];
    expect(pass.startX, 'the start of a pass follows its player').toBeCloseTo(500, 2);
  });
});

describe('the selection pill shows the real plain style', () => {
  it('Line / Dashed set the style and drop the arrowhead; the arrow styles put it back on a plain line', () => {
    let g = blankG('BLANK_GRASS');
    g = Ops.addLine(g, 'SOLID_PASS', 0, 0, 100, 0, Ops.PLAIN_LINE, false, false)[0];
    const id = g.lines[0].id;
    const ids = new Set([id]);
    const dashed = Ops.setLineKind(g, ids, 'DASHED_RUN', true).lines[0];
    expect(dashed.style).toBe('DASHED_RUN'); expect(dashed.hasArrow).toBe(false);
    const run = Ops.setLineKind(Ops.setLineKind(g, ids, 'DASHED_RUN', true), ids, 'DASHED_RUN', false).lines[0];
    expect(run.style).toBe('DASHED_RUN'); expect(run.hasArrow ?? true).toBe(true);
    // A dribble that someone switched to have no arrowhead keeps it off when another arrow style is chosen.
    let d = Ops.addLine(blankG('BLANK_GRASS'), 'SNAKED_DRIBBLE', 0, 0, 100, 0, undefined, false, true)[0];
    d = Ops.toggleArrow(d, new Set([d.lines[0].id]));
    expect(Ops.setLineKind(d, new Set([d.lines[0].id]), 'SHOT', false).lines[0].hasArrow).toBe(false);
  });
});
