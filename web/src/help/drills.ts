// Small generated drills for the guide's pictures and the "Try it" samples. Android draws these with the offline
// Co-Coach engine; the web has no Co-Coach, so they are built here with the same pitch operations a coach uses.
import { blankG } from '../model/blank';
import * as Ops from '../model/ops';
import { PitchLayout } from '../model/pitch';
import type { G, LineStyle, PitchPreset, Team } from '../model/types';

/** Yard-based drawing on a pitch: (u, v) are yards from the pitch's top-left corner, in the drill's own orientation. */
class Draw {
  g: G;
  private lay: PitchLayout;
  readonly upy: number;
  constructor(preset: PitchPreset, horizontal: boolean) {
    this.g = blankG(preset, horizontal);
    this.lay = PitchLayout.of(this.g);
    this.upy = this.lay.upy;
  }
  x(u: number) { return this.lay.left + u * this.upy; }
  y(v: number) { return this.lay.top + v * this.upy; }
  /** The pitch centre in yards. */
  get cu() { return (this.lay.right - this.lay.left) / this.upy / 2; }
  get cv() { return (this.lay.bottom - this.lay.top) / this.upy / 2; }
  player(team: Team, u: number, v: number, label?: string) {
    const [g, id] = Ops.addPlayer(this.g, team, this.x(u), this.y(v));
    this.g = label ? Ops.setPlayerLabel(g, id, label) : g;
    return id;
  }
  cone(u: number, v: number) { this.g = Ops.addEquipment(this.g, 'CONE', this.x(u), this.y(v))[0]; }
  /** A ball next to a player, in yards from that player (it rests at their feet). */
  ballBy(playerId: string, du: number, dv: number) {
    const p = this.g.players.find((q) => q.id === playerId)!;
    this.g = Ops.addEquipment(this.g, 'BALL', p.x + du * this.upy, p.y + dv * this.upy)[0];
  }
  goal(type: 'GOAL_FULL' | 'GOAL_MINI', u: number, v: number, rotation = 0) { this.g = Ops.addEquipment(this.g, type, this.x(u), this.y(v), undefined, rotation)[0]; }
  zone(u0: number, v0: number, u1: number, v1: number) { this.g = Ops.addZone(this.g, 'RECTANGLE', this.x(u0), this.y(v0), this.x(u1), this.y(v1), '#FFFFFF')[0]; }
  label(u: number, v: number, text: string) { this.g = Ops.addLabel(this.g, this.x(u), this.y(v), text)[0]; }
  /** A line between two players, stopping a little short of both (the board does the trimming). */
  link(style: LineStyle, from: string, to: string, number = false) {
    const a = this.g.players.find((p) => p.id === from)!, b = this.g.players.find((p) => p.id === to)!;
    this.g = Ops.addLine(this.g, style, a.x, a.y, b.x, b.y, undefined, number)[0];
  }
  line(style: LineStyle, u0: number, v0: number, u1: number, v1: number, color?: string, arrow = true) {
    this.g = Ops.addLine(this.g, style, this.x(u0), this.y(v0), this.x(u1), this.y(v1), color, false, arrow)[0];
  }
}

/** n attackers round a square with defenders in the middle: "5v2 rondo in a 15x15 yard square". */
export function rondo(att: number, def: number, side: number): G {
  const d = new Draw('BLANK_GRASS', false);
  const cu = d.cu, cv = d.cv, h = side / 2;
  d.zone(cu - h, cv - h, cu + h, cv + h);
  for (const [du, dv] of [[-h, -h], [h, -h], [h, h], [-h, h]]) d.cone(cu + du, cv + dv);
  const ids: string[] = [];
  const r = h * 1.02;
  for (let i = 0; i < att; i++) {
    const a = -Math.PI / 2 + (i * 2 * Math.PI) / att;
    // Spread the attackers on the square's edge: push the circle out to the box.
    const k = Math.min(r / Math.max(Math.abs(Math.cos(a)), 0.001), r / Math.max(Math.abs(Math.sin(a)), 0.001)) * 0.86;
    ids.push(d.player('HOME', cu + Math.cos(a) * k, cv + Math.sin(a) * k));
  }
  for (let i = 0; i < def; i++) d.player('AWAY', cu + (i - (def - 1) / 2) * 3.2, cv + (i % 2 ? 1.6 : -1.6));
  d.link('SOLID_PASS', ids[0], ids[1], true);
  d.link('SOLID_PASS', ids[1], ids[2], true);
  d.ballBy(ids[0], 0.2, 1.1);
  return d.g;
}

/** "5v5 small-sided game 40x30 yards": two teams, a mini goal at each end, cones on the corners. */
export function smallSided(n: number, wYd: number, hYd: number): G {
  const d = new Draw('BLANK_GRASS', true);
  const cu = d.cu, cv = d.cv, hw = wYd / 2, hh = hYd / 2;
  d.zone(cu - hw, cv - hh, cu + hw, cv + hh);
  for (const [du, dv] of [[-hw, -hh], [hw, -hh], [hw, hh], [-hw, hh]]) d.cone(cu + du, cv + dv);
  d.goal('GOAL_MINI', cu - hw - 0.6, cv, -90);
  d.goal('GOAL_MINI', cu + hw + 0.6, cv, 90);
  const spread = (k: number) => (k - (n - 1) / 2) * (hYd / (n + 0.5));
  const ids: string[] = [];
  for (let k = 0; k < n; k++) ids.push(d.player('HOME', cu - hw * (k === 0 ? 0.78 : 0.2 + (k % 2) * 0.28), cv + spread(k)));
  for (let k = 0; k < n; k++) d.player('AWAY', cu + hw * (k === 0 ? 0.78 : 0.2 + (k % 2) * 0.28), cv + spread(k) * 0.95);
  d.link('SOLID_PASS', ids[2], ids[3]);
  d.line('DASHED_RUN', cu - 2, cv + spread(1), cu + 4, cv + spread(1) - 1);
  d.ballBy(ids[2], -1.1, 0.6);
  return d.g;
}

/** "8v6 half-pitch build-out": a goalkeeper and a back line building against a press. */
export function buildOut(): G {
  const d = new Draw('HALF_PITCH', false);
  const cu = d.cu;
  d.goal('GOAL_FULL', cu, 0.4, 0);
  const gk = d.player('GOALKEEPER', cu, 4.5);
  const back = [-15, -5, 5, 15].map((du) => d.player('HOME', cu + du, 15 + Math.abs(du) * -0.1));
  const mid = [-9, 0, 9].map((du) => d.player('HOME', cu + du, 28));
  for (const [du, dv] of [[-12, 24], [-4, 22], [4, 22], [12, 24], [-7, 35], [7, 35]]) d.player('AWAY', cu + du, dv);
  d.link('SOLID_PASS', gk, back[1], true);
  d.link('SOLID_PASS', back[1], back[2], true);
  d.link('SOLID_PASS', back[2], mid[2], true);
  d.line('DASHED_RUN', cu - 15, 17, cu - 17, 27);
  d.ballBy(gk, 1.6, 0.4);
  return d.g;
}

/** "10x30 passing ladder with cones every 10 yards". */
export function ladder(): G {
  const d = new Draw('BLANK_GRASS', false);
  const cu = d.cu, cv = d.cv;
  for (const v of [-15, -5, 5, 15]) { d.cone(cu - 5, cv + v); d.cone(cu + 5, cv + v); }
  const ids = [[-5, -15], [5, -5], [-5, 5], [5, 15]].map(([du, dv]) => d.player('HOME', cu + du, cv + dv));
  ids.push(d.player('HOME', cu - 5, cv - 5), d.player('HOME', cu + 5, cv - 15));
  d.link('SOLID_PASS', ids[0], ids[4], true);
  d.link('SOLID_PASS', ids[4], ids[1], true);
  d.link('SOLID_PASS', ids[1], ids[2], true);
  d.link('SOLID_PASS', ids[2], ids[3], true);
  return d.g;
}

/**
 * Tidy's showcase (Android HelpSamples.messy): a half pitch with five cones almost in a row, a back four almost
 * level, and a pass whose arrow stops just short of its player.
 */
export function messy(): G {
  const d = new Draw('HALF_PITCH', false);
  const coneU = [10, 20, 29, 39, 49], coneV = [10, 11.2, 9.3, 10.8, 10.1];
  coneU.forEach((u, i) => d.cone(u, coneV[i]));
  const backU = [12, 26, 40, 54], backV = [30, 31.1, 29.2, 30.6];
  backU.forEach((u, i) => d.player('HOME', u, backV[i]));
  d.player('AWAY', 30, 46);
  d.player('AWAY', 48, 50);
  const a = d.g.players[d.g.players.length - 1];
  d.g = Ops.addLine(d.g, 'SOLID_PASS', d.x(40), d.y(33), a.x - 2.4 * d.upy, a.y - 0.4 * d.upy)[0];
  d.player('GOALKEEPER', 33, 62);
  return d.g;
}

/** A plain cyan Line under the drill: the Drawing picture's marking (a boundary, as in Android's HelpArt). */
export function withBoundary(g: G): G {
  const f = focusOf(g);
  if (!f) return g;
  return Ops.addLine(g, 'SOLID_PASS', f.minX - 20, f.maxY + 26, f.maxX + 20, f.maxY + 26, Ops.PLAIN_LINE, false, false)[0];
}

export interface Focus { minX: number; minY: number; maxX: number; maxY: number; cx: number; cy: number }
/** The area the drill itself covers (players, gear, lines, zones, labels) in world units, or null for an empty pitch. */
export function focusOf(g: G): Focus | null {
  const xs: number[] = [], ys: number[] = [];
  g.players.forEach((p) => { xs.push(p.x); ys.push(p.y); });
  g.equipment.forEach((e) => { xs.push(e.x); ys.push(e.y); });
  g.lines.forEach((l) => { xs.push(l.startX, l.endX); ys.push(l.startY, l.endY); });
  g.zones.forEach((z) => { xs.push(z.x, z.x + z.width); ys.push(z.y, z.y + z.height); });
  g.labels.forEach((l) => { xs.push(l.x); ys.push(l.y); });
  if (!xs.length) return null;
  const minX = Math.min(...xs), maxX = Math.max(...xs), minY = Math.min(...ys), maxY = Math.max(...ys);
  return { minX, minY, maxX, maxY, cx: (minX + maxX) / 2, cy: (minY + maxY) / 2 };
}

export const emptyPitch = (preset: PitchPreset, horizontal: boolean): G => blankG(preset, horizontal);
