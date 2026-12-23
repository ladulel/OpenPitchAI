// Port of PitchGeometry.kt, the Sizing/HitTester parts of HitTest.kt and Declutter.kt.
import type { Equipment, G, Line, PitchPreset, Player, Zone } from './types';
import { DENSITY, ITEM, LINES, PITCH_MARGIN } from './tokens';

export { ITEM, LINES };

export interface PitchSpec {
  preset: PitchPreset; widthYd: number; lengthYd: number;
  goalAtTop?: boolean; goalAtBottom?: boolean;
  penaltyW?: number; penaltyD?: number; goalAreaW?: number; goalAreaD?: number; spotYd?: number; arcR?: number;
  goalW?: number; centreCircleR?: number; openFarEnd?: boolean; halfwayLineAtFarEnd?: boolean; showsLines?: boolean;
}

const BOX = { penaltyW: 44, penaltyD: 18, goalAreaW: 20, goalAreaD: 6, spotYd: 12, arcR: 10, goalW: 8 };

const SPECS: Record<PitchPreset, PitchSpec> = {
  FULL_11V11: { preset: 'FULL_11V11', widthYd: 70, lengthYd: 110, goalAtTop: true, goalAtBottom: true, ...BOX, centreCircleR: 10 },
  HALF_PITCH: { preset: 'HALF_PITCH', widthYd: 70, lengthYd: 55, goalAtTop: true, ...BOX, centreCircleR: 10, halfwayLineAtFarEnd: true },
  BUILD_UP_THIRD: { preset: 'BUILD_UP_THIRD', widthYd: 70, lengthYd: 40, goalAtBottom: true, ...BOX, openFarEnd: true },
  SET_PIECE_BOX: { preset: 'SET_PIECE_BOX', widthYd: 70, lengthYd: 36, goalAtTop: true, ...BOX, openFarEnd: true },
  NINE_V_NINE: { preset: 'NINE_V_NINE', widthYd: 60, lengthYd: 80, goalAtTop: true, goalAtBottom: true, penaltyW: 30, penaltyD: 12, goalAreaW: 14, goalAreaD: 5, spotYd: 9, arcR: 8, goalW: 6, centreCircleR: 8 },
  SEVEN_V_SEVEN: { preset: 'SEVEN_V_SEVEN', widthYd: 45, lengthYd: 60, goalAtTop: true, goalAtBottom: true, penaltyW: 24, penaltyD: 10, spotYd: 8, arcR: 6, goalW: 6, centreCircleR: 6 },
  PENALTY_BOX: { preset: 'PENALTY_BOX', widthYd: 54, lengthYd: 28, goalAtTop: true, ...BOX, openFarEnd: true },
  BLANK_GRASS: { preset: 'BLANK_GRASS', widthYd: 40, lengthYd: 40, showsLines: false },
};

export const specOf = (p: PitchPreset): PitchSpec => SPECS[p];
export const fitUnitsPerYard = (s: PitchSpec) => 1000 / Math.max(s.widthYd, s.lengthYd);

export class PitchLayout {
  readonly upy: number; readonly left: number; readonly top: number; readonly right: number; readonly bottom: number;
  constructor(readonly spec: PitchSpec, readonly horizontal: boolean, unitsPerYard: number) {
    this.upy = Math.min(unitsPerYard, fitUnitsPerYard(spec));
    const w = spec.widthYd * this.upy, l = spec.lengthYd * this.upy;
    this.left = 500 - (horizontal ? l : w) / 2;
    this.top = 500 - (horizontal ? w : l) / 2;
    this.right = 500 + (horizontal ? l : w) / 2;
    this.bottom = 500 + (horizontal ? w : l) / 2;
  }
  worldX(u: number, v: number) { return this.left + (this.horizontal ? v : u) * this.upy; }
  worldY(u: number, v: number) { return this.top + (this.horizontal ? u : v) * this.upy; }
  static of(g: G) { return new PitchLayout(specOf(g.pitch), g.isHorizontalPitch, g.unitsPerYard); }
}

export interface Insets { left: number; top: number; right: number; bottom: number }
export const NO_INSETS: Insets = { left: 0, top: 0, right: 0, bottom: 0 };

export const MARGIN = PITCH_MARGIN;
export const MIN_ZOOM = 1;
export const MAX_ZOOM = 4;
const REF_W = DENSITY.REF_W, REF_H = DENSITY.REF_H;

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));

export class ViewTransform {
  constructor(readonly k: number, readonly cx: number, readonly cy: number, readonly vw: number, readonly vh: number,
    readonly zoom = 1, readonly refPpy = 0) {}
  sx(wx: number) { return (wx - this.cx) * this.k + this.vw / 2; }
  sy(wy: number) { return (wy - this.cy) * this.k + this.vh / 2; }
  wx(sx: number) { return (sx - this.vw / 2) / this.k + this.cx; }
  wy(sy: number) { return (sy - this.vh / 2) / this.k + this.cy; }
  worldLen(px: number) { return px / this.k; }

  static fitScale(l: PitchLayout, vw: number, vh: number) {
    const w = l.right - l.left + 2 * MARGIN, h = l.bottom - l.top + 2 * MARGIN;
    return vw <= 0 || vh <= 0 ? 1 : Math.min(vw / w, vh / h);
  }

  static build(l: PitchLayout, vw: number, vh: number, zoom: number, centerX: number, centerY: number, insets: Insets = NO_INSETS) {
    const z = clamp(zoom, MIN_ZOOM, MAX_ZOOM);
    const aw = Math.max(vw - insets.left - insets.right, vw * 0.4);
    const ah = Math.max(vh - insets.top - insets.bottom, vh * 0.4);
    const k = ViewTransform.fitScale(l, aw, ah) * z;
    const ref = l.upy * ViewTransform.fitScale(l, REF_W, REF_H);
    if (z <= 1.001) {
      const pw = (l.right - l.left + 2 * MARGIN) * k, ph = (l.bottom - l.top + 2 * MARGIN) * k;
      const sx = centred(vw, pw, insets.left, insets.right), sy = centred(vh, ph, insets.top, insets.bottom);
      return new ViewTransform(k, 500 - (sx - vw / 2) / k, 500 - (sy - vh / 2) / k, vw, vh, z, ref);
    }
    return new ViewTransform(k, clampCenter(centerX, vw / k), clampCenter(centerY, vh / k), vw, vh, z, ref);
  }
}

export function centred(span: number, size: number, lo: number, hi: number) {
  const free = span - lo - hi;
  if (size >= free) return lo + free / 2;
  return clamp(span / 2, lo + size / 2, span - hi - size / 2);
}

function clampCenter(c: number, visibleSpan: number) {
  const half = visibleSpan / 2, lo = half - MARGIN, hi = 1000 + MARGIN - half;
  return lo >= hi ? 500 : clamp(c, lo, hi);
}

/** Portrait: goal at the top. Landscape: the pitch's long side runs across. */
export const defaultHorizontal = (portrait: boolean, spec?: PitchSpec) => (portrait ? false : !spec || spec.lengthYd > spec.widthYd);

// ---- Sizing ----

export const isBall = (e: Equipment) => e.type === 'BALL';

/**
 * On-screen sizes of canvas items in CSS px. `dp` is the CSS-px size of one Android dp (1, a bit more on big screens).
 * `itemSize` is the display-only Item size setting (Small / Medium / Large multiplier): it scales the item art,
 * never the touch floor (minTouch stays 24dp, a 48dp target).
 */
/** Big pitches get smaller art (HitTest.kt pitchArtScale): sqrt(refPpy / pitchRefPpy) clamped to pitchShrinkMin..1. */
export const pitchArtScale = (refPpy: number) => (refPpy <= 0 ? 1 : clamp(Math.sqrt(refPpy / ITEM.PITCH_REF_PPY), ITEM.PITCH_SHRINK_MIN, 1));

export class Sizing {
  readonly fitShrink: number; readonly pitchShrink: number; readonly iconScale: number; readonly minTouch: number;
  constructor(readonly tr: ViewTransform, readonly dp: number, readonly upy: number, readonly itemSize = 1) {
    this.fitShrink = tr.refPpy <= 0 || dp <= 0 ? 1 : clamp((upy * tr.k / tr.zoom / dp) / tr.refPpy, ITEM.FIT_SHRINK_MIN, 1);
    this.pitchShrink = pitchArtScale(tr.refPpy);
    this.iconScale = Math.pow(tr.zoom, ITEM.ICON_ZOOM_EXP) * this.fitShrink * this.pitchShrink * itemSize;
    this.minTouch = ITEM.MIN_TOUCH * dp;
  }
  playerR(scale = 1) { return ITEM.PLAYER_R * this.dp * this.iconScale * scale; }
  ballR(scale = 1) { return ITEM.BALL_R * this.dp * this.iconScale * scale; }
  coneHalf(scale = 1) { return ITEM.CONE_HALF * this.dp * this.iconScale * scale; }
  discR(scale = 1) { return ITEM.DISC_R * this.dp * this.iconScale * scale; }
  smallR(scale = 1) { return ITEM.SMALL_R * this.dp * this.iconScale * scale; }
  realPx(yards: number, minDp: number, scale = 1) { return Math.max(yards * this.upy * this.tr.k, minDp * this.dp * this.iconScale) * scale; }
  goalWidth(type: Equipment['type'], scale = 1) {
    const r = type === 'GOAL_FULL' ? ITEM.GOAL_FULL : ITEM.GOAL_MINI;
    return this.realPx(r.yd, r.minDp, scale);
  }
  hurdleWidth(scale = 1) { return this.realPx(ITEM.HURDLE.yd, ITEM.HURDLE.minDp, scale); }
  ladderW(scale = 1) { return this.realPx(ITEM.LADDER_W.yd, ITEM.LADDER_W.minDp, scale); }
  ladderL(scale = 1) { return this.realPx(ITEM.LADDER_L.yd, ITEM.LADDER_L.minDp, scale); }
  reboundW(scale = 1) { return this.realPx(ITEM.REBOUNDER.yd, ITEM.REBOUNDER.minDp, scale); }
  equipmentR(e: Equipment) {
    const sc = e.scale ?? 1;
    switch (e.type) {
      case 'BALL': return this.ballR(sc);
      case 'CONE': return this.coneHalf(sc);
      case 'DISC_MARKER': return this.discR(sc);
      case 'GOAL_FULL': case 'GOAL_MINI': return this.goalWidth(e.type, sc) / 2;
      case 'HURDLE': return this.hurdleWidth(sc) / 2;
      case 'AGILITY_LADDER': return this.ladderL(sc) / 2;
      case 'REBOUNDER': return this.reboundW(sc) / 2;
      case 'MANNEQUIN': case 'COACH': return this.smallR(sc);
      case 'POLE': return ITEM.POLE_R * this.dp * this.iconScale * sc;
    }
  }
  labelTextSize() { return ITEM.LABEL_TEXT * this.dp * this.iconScale; }
  seqBadgeR() { return LINES.SEQ_BADGE_R * this.dp * clamp(this.iconScale, 0.75, 1.3); }
  labelHalfWidth(text: string) { return text.length * this.labelTextSize() * 0.3 + 6 * this.dp; }
}

// ---- Line width (ItemArt.lineWidthPx) ----
export const lineWidthPx = (l: Line, s: Sizing) =>
  Math.max(LINES.MIN_WIDTH * s.dp, (l.strokeWidth ?? 4) * LINES.WIDTH_FACTOR * s.dp * (0.7 + 0.3 * s.iconScale));

export interface Pt { x: number; y: number }

export const curveMid = (l: Line): Pt =>
  l.controlX === undefined || l.controlY === undefined
    ? { x: (l.startX + l.endX) / 2, y: (l.startY + l.endY) / 2 }
    : { x: 0.25 * l.startX + 0.5 * l.controlX + 0.25 * l.endX, y: 0.25 * l.startY + 0.5 * l.controlY + 0.25 * l.endY };

// ---- Declutter ----

const LINE_SAMPLES = 12;
const BADGE_T = [0.5, 0.42, 0.58, 0.34, 0.66, 0.26, 0.74];
const BALL_TURNS = [0, 0.7, -0.7, 1.4, -1.4, 2.2, -2.2, 3.14159];

function lineAt(l: Line, tr: ViewTransform, t: number): Pt {
  const u = 1 - t;
  const x0 = tr.sx(l.startX), y0 = tr.sy(l.startY), x2 = tr.sx(l.endX), y2 = tr.sy(l.endY);
  if (l.controlX === undefined || l.controlY === undefined) return { x: x0 + (x2 - x0) * t, y: y0 + (y2 - y0) * t };
  const x1 = tr.sx(l.controlX), y1 = tr.sy(l.controlY);
  return { x: u * u * x0 + 2 * u * t * x1 + t * t * x2, y: u * u * y0 + 2 * u * t * y1 + t * t * y2 };
}
function lineTangent(l: Line, tr: ViewTransform, t: number): Pt {
  const x0 = tr.sx(l.startX), y0 = tr.sy(l.startY), x2 = tr.sx(l.endX), y2 = tr.sy(l.endY);
  if (l.controlX === undefined || l.controlY === undefined) return { x: x2 - x0, y: y2 - y0 };
  const x1 = tr.sx(l.controlX), y1 = tr.sy(l.controlY), u = 1 - t;
  return { x: 2 * u * (x1 - x0) + 2 * t * (x2 - x1), y: 2 * u * (y1 - y0) + 2 * t * (y2 - y1) };
}
const rectDist = (rc: number[], x: number, y: number) =>
  Math.hypot(Math.max(rc[0] - x, 0, x - rc[2]), Math.max(rc[1] - y, 0, y - rc[3]));

/** Render-time placement so balls at feet, labels and sequence badges never sit on players (stored data unchanged). */
export class Declutter {
  ball = new Map<string, Pt>();
  label = new Map<string, Pt>();
  badge = new Map<string, Pt>();

  compute(g: G, tr: ViewTransform, s: Sizing, pinned: Set<string> = new Set()): this {
    const dp = s.dp;
    const disc: number[][] = [];
    const rects: number[][] = [];
    const byId = new Map<string, Player>();
    for (const p of g.players) { byId.set(p.id, p); disc.push([tr.sx(p.x), tr.sy(p.y), s.playerR(p.scale) * 1.08]); }
    const playerDiscs = disc.length;
    for (const e of g.equipment) if (!isBall(e)) disc.push([tr.sx(e.x), tr.sy(e.y), s.equipmentR(e) * 0.9]);

    for (const e of g.equipment) {
      if (!isBall(e)) continue;
      const br = s.ballR(e.scale);
      const owner = e.attachedToPlayerId ? byId.get(e.attachedToPlayerId) : undefined;
      if (!owner || pinned.has(e.id)) { disc.push([tr.sx(e.x), tr.sy(e.y), br]); continue; }
      const px = tr.sx(owner.x), py = tr.sy(owner.y), r = s.playerR(owner.scale);
      let dx = tr.sx(e.x) - px, dy = tr.sy(e.y) - py, d = Math.hypot(dx, dy);
      if (d < 1) { dx = 0.55; dy = 0.83; d = 1; }
      const base = Math.atan2(dy / d, dx / d);
      const reach = r + br * 0.8;
      let best: Pt | null = null, bestScore = -Infinity;
      for (let k = 0; k < BALL_TURNS.length; k++) {
        const a = base + BALL_TURNS[k];
        const bx = px + Math.cos(a) * reach, by = py + Math.sin(a) * reach;
        let clear = Infinity;
        for (let i = 0; i < playerDiscs; i++) {
          const o = disc[i];
          if (Math.abs(o[0] - px) < 0.5 && Math.abs(o[1] - py) < 0.5) continue;
          clear = Math.min(clear, Math.hypot(o[0] - bx, o[1] - by) - o[2] - br);
        }
        for (let i = playerDiscs; i < disc.length; i++) { const o = disc[i]; clear = Math.min(clear, Math.hypot(o[0] - bx, o[1] - by) - o[2] - br); }
        if (clear >= dp) { best = { x: bx, y: by }; break; }
        const score = clear - k * 0.5 * dp;
        if (score > bestScore) { bestScore = score; best = { x: bx, y: by }; }
      }
      this.ball.set(e.id, best!);
      disc.push([best!.x, best!.y, br]);
    }

    for (const t of g.labels) {
      const x = tr.sx(t.x), y = tr.sy(t.y);
      const hw = s.labelHalfWidth(t.text), hh = s.labelTextSize() * 0.78;
      if (pinned.has(t.id) || (t.rotation ?? 0) !== 0) { rects.push([x - hw, y - hh, x + hw, y + hh]); continue; }
      const stepY = hh * 2 + 4 * dp, stepX = hw + 6 * dp;
      const tries = [[0, 0], [0, -stepY], [0, stepY], [-stepX, 0], [stepX, 0], [-stepX, -stepY], [stepX, -stepY], [-stepX, stepY], [stepX, stepY], [0, -2 * stepY], [0, 2 * stepY]];
      let chosen: Pt = { x, y }, least = Infinity;
      for (const [ox, oy] of tries) {
        const cx = x + ox, cy = y + oy;
        const probe = [cx - hw, cy - hh, cx + hw, cy + hh];
        let hit = 0;
        for (const o of disc) { const d = rectDist(probe, o[0], o[1]); if (d < o[2]) hit += o[2] - d; }
        if (hit === 0) { chosen = { x: cx, y: cy }; least = 0; break; }
        if (hit < least) { least = hit; chosen = { x: cx, y: cy }; }
      }
      if (chosen.x !== x || chosen.y !== y) this.label.set(t.id, chosen);
      rects.push([chosen.x - hw, chosen.y - hh, chosen.x + hw, chosen.y + hh]);
    }

    const R = s.seqBadgeR();
    const samples = g.lines.map((l) => { const a: number[] = []; for (let k = 0; k < LINE_SAMPLES; k++) { const q = lineAt(l, tr, (k + 0.5) / LINE_SAMPLES); a.push(q.x, q.y); } return a; });
    g.lines.forEach((l, li) => {
      if (l.sequenceNumber === undefined) return;
      const off = R + lineWidthPx(l, s) / 2 + 2.5 * dp;
      let best: Pt | null = null, bestClear = -Infinity;
      outer: for (const t of BADGE_T) {
        const p = lineAt(l, tr, t), tan = lineTangent(l, tr, t);
        const tn = Math.max(Math.hypot(tan.x, tan.y), 0.001);
        const nx = -tan.y / tn, ny = tan.x / tn;
        for (const side of [-1, 1]) {
          const bx = p.x + nx * off * side, by = p.y + ny * off * side;
          let clear = Infinity;
          for (const o of disc) clear = Math.min(clear, Math.hypot(o[0] - bx, o[1] - by) - o[2] - R);
          for (const rc of rects) clear = Math.min(clear, rectDist(rc, bx, by) - R);
          samples.forEach((a, lj) => {
            if (lj === li) return;
            for (let k = 0; k < LINE_SAMPLES; k++) clear = Math.min(clear, Math.hypot(a[k * 2] - bx, a[k * 2 + 1] - by) - R - 2 * dp);
          });
          if (clear >= 3 * dp) { best = { x: bx, y: by }; break outer; }
          if (clear > bestClear) { bestClear = clear; best = { x: bx, y: by }; }
        }
      }
      if (best) { this.badge.set(l.id, best); disc.push([(best as Pt).x, (best as Pt).y, R]); }
    });
    return this;
  }
}

// ---- Hit testing ----

export type ElementKind = 'PLAYER' | 'EQUIPMENT' | 'LINE' | 'ZONE' | 'LABEL';
export type LineHandle = 'START' | 'END' | 'CONTROL';
export type Hit =
  | { t: 'item'; id: string; kind: ElementKind }
  | { t: 'lineHandle'; lineId: string; handle: LineHandle }
  | { t: 'zoneCorner'; zoneId: string; corner: number };

export function zoneContains(z: Zone, wx: number, wy: number) {
  if (wx < z.x || wx > z.x + z.width || wy < z.y || wy > z.y + z.height) return false;
  if ((z.shape ?? 'RECTANGLE') === 'RECTANGLE') return true;
  const nx = (wx - (z.x + z.width / 2)) / (z.width / 2), ny = (wy - (z.y + z.height / 2)) / (z.height / 2);
  return nx * nx + ny * ny <= 1;
}

function segDist(px: number, py: number, ax: number, ay: number, bx: number, by: number) {
  const dx = bx - ax, dy = by - ay, len2 = dx * dx + dy * dy;
  const t = len2 === 0 ? 0 : clamp(((px - ax) * dx + (py - ay) * dy) / len2, 0, 1);
  return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
}

export function distanceToLinePx(l: Line, tr: ViewTransform, px: number, py: number) {
  const x0 = tr.sx(l.startX), y0 = tr.sy(l.startY), x2 = tr.sx(l.endX), y2 = tr.sy(l.endY);
  if (l.controlX === undefined || l.controlY === undefined) return segDist(px, py, x0, y0, x2, y2);
  const x1 = tr.sx(l.controlX), y1 = tr.sy(l.controlY);
  let best = Infinity, ax = x0, ay = y0;
  for (let i = 1; i <= 16; i++) {
    const t = i / 16, u = 1 - t;
    const bx = u * u * x0 + 2 * u * t * x1 + t * t * x2, by = u * u * y0 + 2 * u * t * y1 + t * t * y2;
    best = Math.min(best, segDist(px, py, ax, ay, bx, by));
    ax = bx; ay = by;
  }
  return best;
}

export function hitTest(g: G, selection: Set<string>, s: Sizing, sx: number, sy: number, strict = false, includeLockedZones = false, dc?: Declutter): Hit | null {
  const tr = s.tr;
  const reach = (visual: number) => (strict ? Math.max(visual, 10 * s.dp) : Math.max(visual, s.minTouch));
  const dist = (x: number, y: number) => Math.hypot(tr.sx(x) - sx, tr.sy(y) - sy);

  if (!strict && selection.size === 1) {
    const id = [...selection][0];
    const l = g.lines.find((x) => x.id === id);
    if (l) {
      const handles: [LineHandle, Pt][] = [['CONTROL', curveMid(l)], ['START', { x: l.startX, y: l.startY }], ['END', { x: l.endX, y: l.endY }]];
      let bestH: [LineHandle, number] | null = null;
      for (const [h, p] of handles) { const d = dist(p.x, p.y); if (!bestH || d < bestH[1]) bestH = [h, d]; }
      if (bestH && bestH[1] <= s.minTouch) return { t: 'lineHandle', lineId: id, handle: bestH[0] };
    }
    const z = g.zones.find((x) => x.id === id && !x.isLocked);
    if (z) {
      const corners = [[z.x, z.y], [z.x + z.width, z.y], [z.x + z.width, z.y + z.height], [z.x, z.y + z.height]];
      let bi = -1, bd = Infinity;
      corners.forEach(([x, y], i) => { const d = dist(x, y); if (d < bd) { bd = d; bi = i; } });
      if (bd <= s.minTouch) return { t: 'zoneCorner', zoneId: id, corner: bi };
    }
  }

  const d = dc ?? new Declutter().compute(g, tr, s, selection);
  const nearest = (items: Equipment[]) => {
    let best: Equipment | null = null, bd = Infinity;
    for (const e of items) {
      const b = d.ball.get(e.id);
      const dd = b ? Math.hypot(b.x - sx, b.y - sy) : dist(e.x, e.y);
      if (dd <= reach(s.equipmentR(e)) && dd < bd) { bd = dd; best = e; }
    }
    return best;
  };

  const ball = nearest(g.equipment.filter(isBall));
  if (ball) return { t: 'item', id: ball.id, kind: 'EQUIPMENT' };

  let bp: Player | null = null, bpd = Infinity;
  for (const p of g.players) { const dd = dist(p.x, p.y); if (dd <= reach(s.playerR(p.scale)) && dd < bpd) { bpd = dd; bp = p; } }
  if (bp) return { t: 'item', id: bp.id, kind: 'PLAYER' };

  const eq = nearest(g.equipment.filter((e) => !isBall(e)));
  if (eq) return { t: 'item', id: eq.id, kind: 'EQUIPMENT' };

  for (let i = g.labels.length - 1; i >= 0; i--) {
    const t = g.labels[i];
    const p = d.label.get(t.id);
    const lx = p ? p.x : tr.sx(t.x), ly = p ? p.y : tr.sy(t.y);
    if (Math.abs(lx - sx) <= reach(s.labelHalfWidth(t.text)) && Math.abs(ly - sy) <= reach(s.labelTextSize() * 0.7)) return { t: 'item', id: t.id, kind: 'LABEL' };
  }

  const lineReach = strict ? 10 * s.dp : 20 * s.dp;
  for (let i = g.lines.length - 1; i >= 0; i--) {
    const l = g.lines[i];
    if (distanceToLinePx(l, tr, sx, sy) <= Math.max(lineReach, (l.strokeWidth ?? 4) * s.dp)) return { t: 'item', id: l.id, kind: 'LINE' };
  }

  const wx = tr.wx(sx), wy = tr.wy(sy);
  const zs = g.zones.map((z, i) => ({ z, i })).sort((a, b) => (a.z.zIndex ?? 0) - (b.z.zIndex ?? 0) || a.i - b.i).reverse();
  for (const { z } of zs) if ((includeLockedZones || !z.isLocked) && zoneContains(z, wx, wy)) return { t: 'item', id: z.id, kind: 'ZONE' };
  return null;
}
