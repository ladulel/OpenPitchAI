// Port of PresetSwitchTest.kt (Android): switching presets keeps real-world size; off-pitch items can be fitted back;
// "Turn to fit" is offered only when the gain is worth it.
import { describe, expect, it } from 'vitest';
import { blankG } from '../src/model/blank';
import { PitchLayout } from '../src/model/pitch';
import * as Ops from '../src/model/ops';
import { shouldOfferTurnToFit, turnToFitGain } from '../src/editor/controller';
import { GESTURES } from '../src/model/tokens';
import type { G } from '../src/model/types';
import { NO_INSETS } from '../src/model/pitch';

function drill(preset: G['pitch'] = 'HALF_PITCH'): G {
  const g = blankG(preset);
  const u = PitchLayout.of(g).upy, c = 500;
  return {
    ...g,
    players: [
      { id: 'a', x: c - 7.5 * u, y: c - 7.5 * u, team: 'HOME', label: '1' },
      { id: 'b', x: c + 7.5 * u, y: c + 7.5 * u, team: 'AWAY', label: '1' },
    ],
    equipment: [{ id: 'e', type: 'CONE', x: c + 7.5 * u, y: c - 7.5 * u }],
    lines: [{ id: 'l', style: 'SOLID_PASS', startX: c - 7.5 * u, startY: c - 7.5 * u, endX: c + 7.5 * u, endY: c + 7.5 * u, controlX: c + 3 * u, controlY: c - 4 * u }],
    zones: [{ id: 'z', x: c - 7.5 * u, y: c - 7.5 * u, width: 15 * u, height: 15 * u }],
    labels: [{ id: 't', x: c, y: c - 9 * u, text: '15 x 15 yd' }],
  } as G;
}
const yd = (g: G, x0: number, y0: number, x1: number, y1: number) => Math.hypot(x1 - x0, y1 - y0) / PitchLayout.of(g).upy;

describe('preset switch keeps real-world size', () => {
  it('a square keeps its yards on a bigger pitch', () => {
    const half = drill();
    const full = Ops.switchPreset(half, 'FULL_11V11');
    expect(full.pitch).toBe('FULL_11V11');
    const u = PitchLayout.of(full).upy, z = full.zones[0];
    expect(z.width / u).toBeCloseTo(15, 2);
    expect(z.height / u).toBeCloseTo(15, 2);
    const [a, b] = full.players, [a0, b0] = half.players;
    expect(yd(full, a.x, a.y, b.x, b.y)).toBeCloseTo(yd(half, a0.x, a0.y, b0.x, b0.y), 2);
    const l0 = half.lines[0], l1 = full.lines[0];
    expect(yd(full, 500, 500, l1.controlX!, l1.controlY!)).toBeCloseTo(yd(half, 500, 500, l0.controlX!, l0.controlY!), 2);
    expect(full.players[0].scale).toBe(half.players[0].scale); // icon art size untouched
  });
  it('a round trip restores coordinates', () => {
    const half = drill();
    const back = Ops.switchPreset(Ops.switchPreset(half, 'FULL_11V11'), 'HALF_PITCH');
    const close = (a: number, b: number) => expect(a).toBeCloseTo(b, 2);
    half.players.forEach((p, i) => { close(p.x, back.players[i].x); close(p.y, back.players[i].y); });
    half.equipment.forEach((p, i) => { close(p.x, back.equipment[i].x); close(p.y, back.equipment[i].y); });
    half.labels.forEach((p, i) => { close(p.x, back.labels[i].x); close(p.y, back.labels[i].y); });
    half.lines.forEach((p, i) => { const q = back.lines[i]; close(p.startX, q.startX); close(p.endY, q.endY); close(p.controlX!, q.controlX!); close(p.controlY!, q.controlY!); });
    half.zones.forEach((p, i) => { const q = back.zones[i]; close(p.x, q.x); close(p.y, q.y); close(p.width, q.width); close(p.height, q.height); });
  });
  it('same preset is a no-op', () => {
    const g = drill();
    expect(Ops.switchPreset(g, 'HALF_PITCH')).toBe(g);
  });
  it('off-pitch items are counted and can be fitted', () => {
    const g = blankG('FULL_11V11'), l = PitchLayout.of(g);
    const wide: G = { ...g, players: [
      { id: 'a', x: l.left + 5 * l.upy, y: 500, team: 'HOME', label: '1' },
      { id: 'b', x: l.right - 5 * l.upy, y: 500, team: 'HOME', label: '2' },
      { id: 'c', x: 500, y: 500, team: 'AWAY', label: '1' },
    ] };
    expect(Ops.offPitchCount(wide)).toBe(0);
    const box = Ops.switchPreset(wide, 'PENALTY_BOX');
    expect(Ops.offPitchCount(box)).toBe(2);
    const fitted = Ops.fitIntoPitch(box);
    expect(Ops.offPitchCount(fitted)).toBe(0);
    const p = fitted.players;
    expect(p[2].x).toBeCloseTo(500, 2);
    expect(Math.abs(p[0].x - 500)).toBeCloseTo(Math.abs(p[1].x - 500), 0);
  });
});

describe('Turn to fit', () => {
  it('is offered only when the gain is worth it', () => {
    const drawn = drill();
    const a = { ...drawn, isHorizontalPitch: false }, b = { ...drawn, isHorizontalPitch: true };
    const la = PitchLayout.of(a);
    const aTall = la.bottom - la.top > la.right - la.left;
    const tall = aTall ? a : b, wide = aTall ? b : a;
    expect(turnToFitGain(tall, 2000, 900)).toBeGreaterThanOrEqual(GESTURES.TURN_TO_FIT_MIN_AREA_GAIN);
    expect(shouldOfferTurnToFit(tall, 2000, 900, NO_INSETS, false)).toBe(true);
    expect(turnToFitGain(wide, 2000, 900)).toBeLessThan(1);
    expect(shouldOfferTurnToFit(wide, 2000, 900, NO_INSETS, false)).toBe(false);
    expect(shouldOfferTurnToFit(tall, 2000, 900, NO_INSETS, true)).toBe(false);
    expect(shouldOfferTurnToFit(tall, 2000, 900, NO_INSETS, false, true)).toBe(false);
    expect(shouldOfferTurnToFit(blankG('HALF_PITCH', false), 2000, 900, NO_INSETS, false)).toBe(false);
    expect(turnToFitGain(tall, 1000, 980)).toBeLessThan(GESTURES.TURN_TO_FIT_MIN_AREA_GAIN);
    expect(shouldOfferTurnToFit(tall, 1000, 980, NO_INSETS, false)).toBe(false);
  });
});

describe('the shipped ladder example', () => {
  it('the ladder fits on a penalty box at real size; the 11v11 shape does not', async () => {
    const { readFileSync } = await import('node:fs');
    const { join } = await import('node:path');
    const { decode, toG } = await import('../src/model/codec');
    const ex = decode(readFileSync(join(__dirname, '../../schema/examples/passing-ladder-10x30.openpitchai'), 'utf8')).exercise!;
    const g = toG(ex.graphic);
    expect(Ops.offPitchCount(g)).toBe(0);
    const box = Ops.switchPreset(g, 'PENALTY_BOX');
    const back = Ops.switchPreset(box, g.pitch);
    expect(back.players[0].x).toBeCloseTo(g.players[0].x, 2);
    expect(Ops.offPitchCount(box)).toBe(0); // a 10 x 30 yd ladder fits: no notice
    const session = decode(readFileSync(join(__dirname, '../../schema/examples/session-with-rondo-and-full-pitch.openpitchai'), 'utf8')).session!;
    const full = toG(session.exercises[1].graphic);
    const onBox = Ops.switchPreset(full, 'PENALTY_BOX');
    expect(Ops.offPitchCount(onBox)).toBeGreaterThan(0);
    expect(Ops.offPitchCount(Ops.fitIntoPitch(onBox))).toBe(0);
  });
});
