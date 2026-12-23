// Port of PitchMarkings.kt: turf, mowing bands, real-proportion markings, overlays and the scale bar.
import type { G, MeasurementUnit } from '../model/types';
import { UNIT_PER_YARD, UNIT_SHORT } from '../model/types';
import type { Insets, PitchLayout, PitchSpec, ViewTransform } from '../model/pitch';
import { NO_INSETS } from '../model/pitch';
import { MARKINGS, TOKENS } from '../model/tokens';
import { css, mix, parse } from './color';
import { FONT } from './text';

const P = TOKENS.pitch ?? {};
export const TURF = {
  DAY: P.turf?.day ?? '#2E8B57', NIGHT: P.turf?.night ?? '#1E6B3C',
  SURROUND_DAY: P.surround?.day ?? '#27794C', SURROUND_NIGHT: P.surround?.night ?? '#14442A',
  BAND_DAY: P.mowBand?.day ?? '#329460', BAND_NIGHT: P.mowBand?.night ?? '#217242',
};
const SCALE_STEPS = [1, 2, 5, 10, 20, 50];

export function drawMarkings(c: CanvasRenderingContext2D, lay: PitchLayout, tr: ViewTransform, g: G, night: boolean, dp: number, rulers = true, insets: Insets = NO_INSETS) {
  const ppy = lay.upy * tr.k;
  const spec = lay.spec;
  const sx = (u: number, v: number) => tr.sx(lay.worldX(u, v));
  const sy = (u: number, v: number) => tr.sy(lay.worldY(u, v));

  c.fillStyle = night ? TURF.SURROUND_NIGHT : TURF.SURROUND_DAY;
  c.fillRect(0, 0, tr.vw, tr.vh);
  c.fillStyle = night ? TURF.NIGHT : TURF.DAY;
  c.fillRect(tr.sx(lay.left), tr.sy(lay.top), tr.sx(lay.right) - tr.sx(lay.left), tr.sy(lay.bottom) - tr.sy(lay.top));

  const uvFill = (u0: number, v0: number, u1: number, v1: number) => {
    const xa = sx(u0, v0), ya = sy(u0, v0), xb = sx(u1, v1), yb = sy(u1, v1);
    c.fillRect(Math.min(xa, xb), Math.min(ya, yb), Math.abs(xb - xa), Math.abs(yb - ya));
  };
  // Mowing bands.
  {
    const n = Math.max(4, Math.round(spec.lengthYd / 5.5));
    const step = spec.lengthYd / n;
    const band = parse(night ? TURF.BAND_NIGHT : TURF.BAND_DAY);
    const calm = g.showFieldThirds || g.showVerticalChannels;
    c.fillStyle = css(calm ? mix(parse(night ? TURF.NIGHT : TURF.DAY), band, MARKINGS.BAND_CALM) : band);
    for (let i = 1; i < n; i += 2) uvFill(0, step * i, spec.widthYd, step * (i + 1));
  }

  const lw = Math.min(1.6 * dp + 0.035 * ppy, 3.2 * dp);
  c.lineCap = 'butt';
  c.lineJoin = 'miter';
  const stroke = (style: 'line' | 'dashed' | 'overlay') => {
    if (style === 'overlay') {
      c.strokeStyle = `rgba(255,255,255,${MARKINGS.OVERLAY_ALPHA / 255})`;
      c.lineWidth = Math.max(MARKINGS.OVERLAY_MIN_WIDTH * dp, lw * MARKINGS.OVERLAY_WIDTH_FACTOR);
      c.setLineDash(MARKINGS.OVERLAY_DASH.map((d) => d * dp));
    } else {
      c.strokeStyle = '#FFFFFF';
      c.lineWidth = lw;
      c.setLineDash(style === 'dashed' ? [9 * dp, 7 * dp] : []);
    }
    c.stroke();
    c.setLineDash([]);
  };
  const uvLine = (u0: number, v0: number, u1: number, v1: number, style: 'line' | 'dashed' | 'overlay' = 'line') => {
    c.beginPath(); c.moveTo(sx(u0, v0), sy(u0, v0)); c.lineTo(sx(u1, v1), sy(u1, v1)); stroke(style);
  };
  const uvRect = (u0: number, v0: number, u1: number, v1: number) => {
    const xa = sx(u0, v0), ya = sy(u0, v0), xb = sx(u1, v1), yb = sy(u1, v1);
    c.beginPath(); c.rect(Math.min(xa, xb), Math.min(ya, yb), Math.abs(xb - xa), Math.abs(yb - ya)); stroke('line');
  };
  /** Arc in pitch space; angles run from +u towards +v (Android drawArc semantics: degrees clockwise on screen). */
  const uvArc = (cu: number, cv: number, rYd: number, start: number, sweep: number) => {
    const cx = sx(cu, cv), cy = sy(cu, cv), r = rYd * ppy;
    let a0 = start, sw = sweep;
    if (lay.horizontal) { a0 = 90 - start; sw = -sweep; }
    const rad = Math.PI / 180;
    c.beginPath();
    c.arc(cx, cy, r, a0 * rad, (a0 + sw) * rad, sw < 0);
    stroke('line');
  };
  const spot = (u: number, v: number) => {
    c.fillStyle = '#FFFFFF';
    c.beginPath(); c.arc(sx(u, v), sy(u, v), Math.max(2.2 * dp, 0.45 * ppy), 0, Math.PI * 2); c.fill();
  };

  if (spec.showsLines !== false) {
    const w = spec.widthYd, l = spec.lengthYd;
    if (spec.openFarEnd) {
      const farTop = !spec.goalAtTop;
      const solidV = farTop ? l : 0, farV = farTop ? 0 : l;
      uvLine(0, 0, 0, l); uvLine(w, 0, w, l); uvLine(0, solidV, w, solidV); uvLine(0, farV, w, farV, 'dashed');
    } else uvRect(0, 0, w, l);

    const goalEnd = (top: boolean) => {
      const v0 = top ? 0 : l, dir = top ? 1 : -1, cu = w / 2;
      const s = spec as Required<PitchSpec>;
      if (s.penaltyW) uvRect(cu - s.penaltyW / 2, v0, cu + s.penaltyW / 2, v0 + dir * s.penaltyD);
      if (s.goalAreaW) uvRect(cu - s.goalAreaW / 2, v0, cu + s.goalAreaW / 2, v0 + dir * s.goalAreaD);
      if (s.spotYd) {
        spot(cu, v0 + dir * s.spotYd);
        const a = (Math.asin(Math.min(1, Math.max(-1, (s.penaltyD - s.spotYd) / s.arcR))) * 180) / Math.PI;
        uvArc(cu, v0 + dir * s.spotYd, s.arcR, top ? a : 180 + a, 180 - 2 * a);
      }
      if (s.goalW) uvRect(cu - s.goalW / 2, v0, cu + s.goalW / 2, v0 - dir * 2);
    };
    if (spec.goalAtTop) goalEnd(true);
    if (spec.goalAtBottom) goalEnd(false);
    if (spec.goalAtTop && spec.goalAtBottom) {
      uvLine(0, l / 2, w, l / 2);
      uvArc(w / 2, l / 2, spec.centreCircleR!, 0, 360);
      spot(w / 2, l / 2);
    } else if (spec.halfwayLineAtFarEnd) {
      uvArc(w / 2, l, spec.centreCircleR!, 180, 180);
      spot(w / 2, l);
    }
    const farEndCut = spec.openFarEnd || spec.halfwayLineAtFarEnd;
    const topCorners = !(farEndCut && !spec.goalAtTop);
    const bottomCorners = !(farEndCut && spec.goalAtTop);
    if (topCorners) { uvArc(0, 0, 1, 0, 90); uvArc(w, 0, 1, 90, 90); }
    if (bottomCorners) { uvArc(0, l, 1, 270, 90); uvArc(w, l, 1, 180, 90); }
  }

  if (g.showFieldThirds) for (let i = 1; i <= 2; i++) uvLine(0, (spec.lengthYd * i) / 3, spec.widthYd, (spec.lengthYd * i) / 3, 'overlay');
  if (g.showVerticalChannels) for (let i = 1; i <= 4; i++) uvLine((spec.widthYd * i) / 5, 0, (spec.widthYd * i) / 5, spec.lengthYd, 'overlay');
  if (rulers) drawScaleBar(c, lay, tr, g.displayUnit, dp, insets);
}

function drawScaleBar(c: CanvasRenderingContext2D, lay: PitchLayout, tr: ViewTransform, unit: MeasurementUnit, dp: number, insets: Insets) {
  const unitWorld = lay.upy / UNIT_PER_YARD[unit];
  let steps = 5;
  for (const s of SCALE_STEPS) if (s * unitWorld * tr.k <= 64 * dp) steps = s;
  const barPx = steps * unitWorld * tr.k;
  const label = `${Math.round(steps)} ${UNIT_SHORT[unit]}`;
  c.font = FONT(700, 11.5 * dp);
  const tw = c.measureText(label).width;
  const w = barPx + tw + 26 * dp, h = 22 * dp;
  // First corner (BL, TL, BR, TR) whose chip does not touch the pitch, else the least overlap.
  const m = 12 * dp;
  const l = insets.left + m, r = tr.vw - insets.right - m - w, b = tr.vh - insets.bottom - m, t = insets.top + m + h;
  const px0 = tr.sx(lay.left), px1 = tr.sx(lay.right), py0 = tr.sy(lay.top), py1 = tr.sy(lay.bottom);
  const overlap = (x: number, yb: number) => Math.max(0, Math.min(x + w, px1) - Math.max(x, px0)) * Math.max(0, Math.min(yb, py1) - Math.max(yb - h, py0));
  const spots: [number, number][] = [[l, b], [l, t], [r, b], [r, t]];
  const [x0, y] = spots.find(([x, yb]) => overlap(x, yb) === 0) ?? spots.reduce((a, s) => (overlap(s[0], s[1]) < overlap(a[0], a[1]) ? s : a));
  c.fillStyle = 'rgba(15,23,42,0.502)';
  roundRect(c, x0, y - 22 * dp, w, 22 * dp, 11 * dp); c.fill();
  const by = y - 11 * dp, bx = x0 + 9 * dp;
  c.strokeStyle = '#FFFFFF'; c.lineWidth = 1.6 * dp; c.setLineDash([]); c.lineCap = 'butt';
  c.beginPath();
  c.moveTo(bx, by); c.lineTo(bx + barPx, by);
  c.moveTo(bx, by - 4 * dp); c.lineTo(bx, by + 4 * dp);
  c.moveTo(bx + barPx, by - 4 * dp); c.lineTo(bx + barPx, by + 4 * dp);
  c.stroke();
  c.fillStyle = '#FFFFFF'; c.textAlign = 'left'; c.textBaseline = 'middle';
  c.fillText(label, bx + barPx + 7 * dp, by + 0.5 * dp);
}

export function roundRect(c: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, r: number) {
  const rr = Math.max(0, Math.min(r, w / 2, h / 2));
  c.beginPath();
  c.moveTo(x + rr, y);
  c.arcTo(x + w, y, x + w, y + h, rr);
  c.arcTo(x + w, y + h, x, y + h, rr);
  c.arcTo(x, y + h, x, y, rr);
  c.arcTo(x, y, x + w, y, rr);
  c.closePath();
}
