// Port of ItemArt.kt: players (pawn / badge), equipment, labels, lines with styles, arrowheads and sequence badges.
import type { Equipment, Label, Line, Player } from '../model/types';
import type { Pt, Sizing, ViewTransform } from '../model/pitch';
import { lineWidthPx } from '../model/pitch';
import { LINES, LINE_DASH, OUTLINE, PAWN, ITEM } from '../model/tokens';
import { css, isLight, parse, shade, type RGB } from './color';
import { roundRect } from './markings';
import { drawCentered, FONT } from './text';

export type PlayerIconStyle = 'TACTICAL_PAWN' | 'BADGE';

export const INK = '#0F172A';
const SHADOW = 'rgba(0,0,0,0.251)';
const UNDERSTROKE = 'rgba(0,0,0,0.451)';
const UNDERSTROKE_SOLID = 'rgba(0,0,0,0.702)';
export const DEFAULTS = { CONE: '#F97316', DISC: '#FACC15', MANNEQUIN: '#1E3A8A', POLE: '#FACC15', REBOUNDER: '#94A3B8' };
const UPRIGHT = new Set(['CONE', 'POLE', 'MANNEQUIN', 'COACH', 'BALL', 'DISC_MARKER']);
const RAD = Math.PI / 180;

type Ctx = CanvasRenderingContext2D;

const circle = (c: Ctx, x: number, y: number, r: number) => { c.beginPath(); c.arc(x, y, Math.max(0, r), 0, Math.PI * 2); };
const fillCircle = (c: Ctx, x: number, y: number, r: number, color: string) => { circle(c, x, y, r); c.fillStyle = color; c.fill(); };
const ellipse = (c: Ctx, x: number, y: number, rx: number, ry: number) => { c.beginPath(); c.ellipse(x, y, Math.max(0, rx), Math.max(0, ry), 0, 0, Math.PI * 2); };

/**
 * Off-screen layer, like Android saveLayer: draw into it with the same transform, then composite (optionally faded).
 * Needed for the shot rails' cut-out centre and for ghost previews.
 */
let scratch: HTMLCanvasElement | null = null;
export function withLayer(c: Ctx, alpha: number, draw: (l: Ctx) => void) {
  if (typeof document === 'undefined') { draw(c); return; }
  if (!scratch) scratch = document.createElement('canvas');
  const cw = c.canvas.width, ch = c.canvas.height;
  if (scratch.width !== cw || scratch.height !== ch) { scratch.width = cw; scratch.height = ch; }
  const l = scratch.getContext('2d')!;
  l.setTransform(1, 0, 0, 1, 0, 0);
  l.clearRect(0, 0, cw, ch);
  l.setTransform(c.getTransform());
  draw(l);
  c.save();
  c.setTransform(1, 0, 0, 1, 0, 0);
  c.globalAlpha = alpha;
  c.drawImage(scratch, 0, 0);
  c.restore();
}

export class ItemArt {
  constructor(private dp: number) {}

  colorOf(hex: string | undefined, fallback: string): RGB { return parse(hex, fallback); }
  secondaryFor(primary: RGB, hex?: string): RGB { return parse(hex, isLight(primary) ? INK : '#FFFFFF'); }

  private discHalo(c: Ctx, x: number, y: number, r: number) {
    const dp = this.dp;
    fillCircle(c, x, y + 1.2 * dp, r + 2.4 * dp, SHADOW);
    fillCircle(c, x, y, r + 1.6 * dp, '#FFFFFF');
  }

  player(c: Ctx, p: Player, x: number, y: number, r: number, primary: RGB, secondary: RGB, style: PlayerIconStyle, ghost = false) {
    const draw = (cx: Ctx) => {
      if (style === 'TACTICAL_PAWN') this.pawn(cx, p.facingAngle ?? 0, x, y, r, primary, secondary);
      else this.badge(cx, p.facingAngle, x, y, r, primary, secondary);
      if (p.label) {
        const discR = style === 'TACTICAL_PAWN' ? r * PAWN.HEAD : r;
        let size = discR * (p.label.length >= 3 ? 0.82 : 1.08);
        cx.font = FONT(700, size);
        const w = cx.measureText(p.label).width;
        if (w > discR * 1.62) { size *= (discR * 1.62) / w; cx.font = FONT(700, size); }
        cx.fillStyle = isLight(primary) ? INK : '#FFFFFF';
        drawCentered(cx, p.label, x, y);
      }
    };
    if (ghost) withLayer(c, 150 / 255, draw); else draw(c);
  }

  private pawn(c: Ctx, facing: number, x: number, y: number, r: number, primary: RGB, secondary: RGB) {
    const dp = this.dp;
    c.save();
    c.translate(x, y); c.rotate(facing * RAD); c.translate(-x, -y);
    const sw = r * PAWN.SHOULDER_W, sh = r * PAWN.SHOULDER_H, sy = y + r * 0.06, headR = r * PAWN.HEAD;
    const ps = OUTLINE.PLAYER_SHADOW * dp, rim = OUTLINE.PLAYER_RIM * dp, off = OUTLINE.SHADOW_OFFSET_Y * dp;
    c.fillStyle = SHADOW;
    ellipse(c, x, sy + off, sw + ps, sh + ps); c.fill();
    circle(c, x, y + off, headR + ps); c.fill();
    c.fillStyle = '#FFFFFF';
    ellipse(c, x, sy, sw + rim, sh + rim); c.fill();
    circle(c, x, y, headR + rim); c.fill();
    c.fillStyle = css(shade(primary, 0.78), 1);
    ellipse(c, x, sy, sw, sh); c.fill();
    const nose = r / ITEM.PLAYER_R / dp;
    const tip = y - headR - 4.2 * dp * nose;
    c.beginPath();
    c.moveTo(x, tip); c.lineTo(x - 3.2 * dp * nose, y - headR + 1.2 * dp); c.lineTo(x + 3.2 * dp * nose, y - headR + 1.2 * dp); c.closePath();
    c.fillStyle = '#FFFFFF'; c.fill();
    c.strokeStyle = 'rgba(0,0,0,0.6)'; c.lineWidth = dp; c.lineJoin = 'round'; c.stroke();
    fillCircle(c, x, y, headR, css(primary, 1));
    const sw2 = Math.max(1.4 * dp, r * 0.11);
    c.strokeStyle = css(secondary, 1); c.lineWidth = sw2;
    circle(c, x, y, headR - sw2 / 2); c.stroke();
    c.restore();
  }

  private badge(c: Ctx, facing: number | undefined, x: number, y: number, r: number, primary: RGB, secondary: RGB) {
    const dp = this.dp;
    if (facing !== undefined) {
      c.save();
      c.translate(x, y); c.rotate(facing * RAD); c.translate(-x, -y);
      c.beginPath();
      c.moveTo(x, y - r - 7.5 * dp); c.lineTo(x - 5 * dp, y - r + dp); c.lineTo(x + 5 * dp, y - r + dp); c.closePath();
      c.fillStyle = '#FFFFFF'; c.fill();
      c.strokeStyle = 'rgba(0,0,0,0.6)'; c.lineWidth = dp; c.lineJoin = 'round'; c.stroke();
      c.restore();
    }
    this.discHalo(c, x, y, r);
    fillCircle(c, x, y, r, css(primary, 1));
    const w = Math.max(1.5 * dp, r * 0.12);
    c.strokeStyle = css(secondary, 1); c.lineWidth = w;
    circle(c, x, y, r - w / 2); c.stroke();
  }

  coverShadow(c: Ctx, x: number, y: number, facing: number, radius: number) {
    this.wedge(c, x, y, facing + 180, radius, 44, 'rgba(0,0,0,0.278)', 'rgba(255,255,255,0.502)');
  }
  gkArc(c: Ctx, x: number, y: number, facing: number, radius: number, color: RGB) {
    this.wedge(c, x, y, facing, radius, 76, css(color, 0.251), css(color, 1));
  }
  private wedge(c: Ctx, x: number, y: number, facing: number, radius: number, spread: number, fill: string, edge: string) {
    const start = (facing - 90 - spread / 2) * RAD;
    c.beginPath(); c.moveTo(x, y); c.arc(x, y, radius, start, start + spread * RAD); c.closePath();
    c.fillStyle = fill; c.fill();
    c.strokeStyle = edge; c.lineWidth = 1.4 * this.dp; c.lineJoin = 'round'; c.stroke();
  }

  unitLink(c: Ctx, pts: Pt[]) {
    if (pts.length < 2) return;
    const dp = this.dp;
    c.beginPath(); c.moveTo(pts[0].x, pts[0].y);
    for (const p of pts.slice(1)) c.lineTo(p.x, p.y);
    c.lineCap = 'round'; c.lineJoin = 'round';
    c.setLineDash([5 * dp, 5 * dp]);
    c.strokeStyle = 'rgba(0,0,0,0.333)'; c.lineWidth = 4.4 * dp; c.stroke();
    c.strokeStyle = 'rgba(255,255,255,0.902)'; c.lineWidth = 2.2 * dp; c.stroke();
    c.setLineDash([]);
  }

  equipment(c: Ctx, e: Equipment, x: number, y: number, s: Sizing) {
    const sc = e.scale ?? 1;
    const rot = e.rotation ?? 0;
    const rotated = rot !== 0 && !UPRIGHT.has(e.type);
    if (rotated) { c.save(); c.translate(x, y); c.rotate(rot * RAD); c.translate(-x, -y); }
    const dp = this.dp;
    switch (e.type) {
      case 'BALL': this.ball(c, x, y, s.ballR(sc)); break;
      case 'CONE': this.cone(c, x, y, s.coneHalf(sc), parse(e.colorHex, DEFAULTS.CONE)); break;
      case 'DISC_MARKER': this.disc(c, x, y, s.discR(sc), parse(e.colorHex, DEFAULTS.DISC)); break;
      case 'GOAL_FULL': case 'GOAL_MINI': this.goal(c, x, y, s.goalWidth(e.type, sc), parse(e.colorHex, '#FFFFFF'), e.type === 'GOAL_MINI'); break;
      case 'MANNEQUIN': this.mannequin(c, x, y, s.smallR(sc), parse(e.colorHex, DEFAULTS.MANNEQUIN)); break;
      case 'COACH': this.coach(c, x, y, s.smallR(sc), parse(e.colorHex, INK)); break;
      case 'POLE': this.pole(c, x, y, ITEM.POLE_R * (6.5 / 7) * dp * s.iconScale * sc, parse(e.colorHex, DEFAULTS.POLE)); break;
      case 'HURDLE': this.hurdle(c, x, y, s.hurdleWidth(sc), parse(e.colorHex, DEFAULTS.CONE)); break;
      case 'AGILITY_LADDER': this.ladder(c, x, y, s.ladderW(sc), s.ladderL(sc), parse(e.colorHex, DEFAULTS.DISC)); break;
      case 'REBOUNDER': this.rebounder(c, x, y, s.reboundW(sc), (s.smallR(sc) * 8) / ITEM.SMALL_R, parse(e.colorHex, DEFAULTS.REBOUNDER)); break;
    }
    if (rotated) c.restore();
  }

  cone(c: Ctx, x: number, y: number, h: number, color: RGB) {
    const dp = this.dp;
    const top = y - h * 1.05, base = y + h * 0.8;
    const tri = (dy: number) => { c.beginPath(); c.moveTo(x, top + dy); c.lineTo(x - h * 0.95, base + dy); c.lineTo(x + h * 0.95, base + dy); c.closePath(); };
    c.lineJoin = 'round';
    tri(1.3 * dp); c.strokeStyle = SHADOW; c.lineWidth = 5.2 * dp; c.stroke();
    tri(0); c.strokeStyle = '#FFFFFF'; c.lineWidth = 3.2 * dp; c.stroke();
    c.fillStyle = css(color, 1); c.fill();
    const bandTop = base - h * 0.42;
    const t = (bandTop - top) / (base - top);
    c.beginPath();
    c.moveTo(x - h * 0.95 * t, bandTop); c.lineTo(x + h * 0.95 * t, bandTop); c.lineTo(x + h * 0.95, base); c.lineTo(x - h * 0.95, base); c.closePath();
    c.fillStyle = css(shade(color, 0.72), 1); c.fill();
    c.strokeStyle = 'rgba(255,255,255,0.4)'; c.lineWidth = 1.4 * dp; c.lineCap = 'round';
    c.beginPath(); c.moveTo(x - h * 0.12, top + h * 0.45); c.lineTo(x - h * 0.38, bandTop - h * 0.08); c.stroke();
  }

  private disc(c: Ctx, x: number, y: number, r: number, color: RGB) {
    this.discHalo(c, x, y, r);
    fillCircle(c, x, y, r, css(color, 1));
    fillCircle(c, x, y, r * 0.42, css(shade(color, 0.7), 1));
  }

  private ball(c: Ctx, x: number, y: number, r: number) {
    const dp = this.dp;
    fillCircle(c, x, y + OUTLINE.SHADOW_OFFSET_Y * dp, r + OUTLINE.BALL_SHADOW * dp, SHADOW);
    fillCircle(c, x, y, r + OUTLINE.BALL_WHITE_HALO * dp, '#FFFFFF');
    fillCircle(c, x, y, r + OUTLINE.BALL_INK_RING * dp, INK);
    fillCircle(c, x, y, r, '#FFFFFF');
    const pent = (cx: number, cy: number, pr: number, startDeg: number) => {
      c.beginPath();
      for (let i = 0; i < 5; i++) {
        const a = (startDeg + i * 72) * RAD;
        const px = cx + Math.cos(a) * pr, py = cy + Math.sin(a) * pr;
        if (i === 0) c.moveTo(px, py); else c.lineTo(px, py);
      }
      c.closePath();
    };
    c.fillStyle = INK;
    pent(x, y, r * 0.36, -90); c.fill();
    c.save();
    circle(c, x, y, r); c.clip();
    for (let i = 0; i < 5; i++) {
      const a = (-90 + i * 72) * RAD;
      pent(x + Math.cos(a) * r * 0.98, y + Math.sin(a) * r * 0.98, r * 0.3, -90 + i * 72 + 36);
      c.fill();
    }
    c.restore();
  }

  private goal(c: Ctx, x: number, y: number, w: number, color: RGB, mini: boolean) {
    const dp = this.dp;
    const d = w * (mini ? 0.42 : 0.3);
    const front = y + d / 2, back = y - d / 2, l = x - w / 2, rgt = x + w / 2;
    c.fillStyle = 'rgba(255,255,255,0.18)'; c.fillRect(l, back, w, d);
    c.strokeStyle = 'rgba(255,255,255,0.451)'; c.lineWidth = 0.9 * dp; c.lineCap = 'butt';
    const step = Math.max(4.5 * dp, w / 12);
    c.beginPath();
    for (let gx = l + step; gx < rgt - 1; gx += step) { c.moveTo(gx, back); c.lineTo(gx, front); }
    for (let gy = back + step; gy < front - 1; gy += step) { c.moveTo(l, gy); c.lineTo(rgt, gy); }
    c.stroke();
    const frame = () => { c.beginPath(); c.moveTo(l, front); c.lineTo(l, back); c.lineTo(rgt, back); c.lineTo(rgt, front); };
    c.lineCap = 'round'; c.lineJoin = 'round';
    frame(); c.strokeStyle = 'rgba(0,0,0,0.4)'; c.lineWidth = 4.2 * dp; c.stroke();
    frame(); c.strokeStyle = css(color, 1); c.lineWidth = 2 * dp; c.stroke();
    c.beginPath(); c.moveTo(l, front); c.lineTo(rgt, front);
    c.strokeStyle = 'rgba(0,0,0,0.502)'; c.lineWidth = 6 * dp; c.stroke();
    c.strokeStyle = css(color, 1); c.lineWidth = 3.6 * dp; c.stroke();
    fillCircle(c, l, front, 3 * dp, css(color, 1));
    fillCircle(c, rgt, front, 3 * dp, css(color, 1));
  }

  private mannequin(c: Ctx, x: number, y: number, r: number, color: RGB) {
    const dp = this.dp;
    const L = x - r * 1.05, T = y - r * 0.45, W = r * 2.1, H = r * 0.9;
    c.fillStyle = SHADOW; roundRect(c, L - 2 * dp, T - dp, W + 4 * dp, H + 4.2 * dp, r); c.fill();
    c.fillStyle = '#FFFFFF'; roundRect(c, L - 1.5 * dp, T - 1.5 * dp, W + 3 * dp, H + 3 * dp, r); c.fill();
    c.fillStyle = css(color, 1); roundRect(c, L, T, W, H, r * 0.45); c.fill();
    fillCircle(c, x, y, r * 0.55 + 1.5 * dp, '#FFFFFF');
    fillCircle(c, x, y, r * 0.55, css(shade(color, 0.7), 1));
  }

  private coach(c: Ctx, x: number, y: number, r: number, color: RGB) {
    const dp = this.dp;
    c.fillStyle = SHADOW; roundRect(c, x - r - 2.2 * dp, y - r - dp, 2 * r + 4.4 * dp, 2 * r + 4.4 * dp, r * 0.5); c.fill();
    c.fillStyle = '#FFFFFF'; roundRect(c, x - r - 1.6 * dp, y - r - 1.6 * dp, 2 * r + 3.2 * dp, 2 * r + 3.2 * dp, r * 0.45); c.fill();
    c.fillStyle = css(color, 1); roundRect(c, x - r, y - r, 2 * r, 2 * r, r * 0.35); c.fill();
    c.font = FONT(700, r * 1.15);
    c.fillStyle = isLight(color) ? INK : '#FFFFFF';
    drawCentered(c, 'C', x, y);
  }

  private pole(c: Ctx, x: number, y: number, r: number, color: RGB) {
    this.discHalo(c, x, y, r);
    fillCircle(c, x, y, r, css(color, 1));
    fillCircle(c, x, y, r * 0.4, INK);
  }

  private hurdle(c: Ctx, x: number, y: number, w: number, color: RGB) {
    const dp = this.dp, h = w * 0.18;
    const bar = (dy: number, col: string, lw: number) => { c.beginPath(); c.moveTo(x - w / 2, y + dy); c.lineTo(x + w / 2, y + dy); c.strokeStyle = col; c.lineWidth = lw; c.stroke(); };
    c.lineCap = 'round';
    bar(dp, SHADOW, 7.5 * dp); bar(0, '#FFFFFF', 6.4 * dp); bar(0, css(color, 1), 3.6 * dp);
    c.strokeStyle = INK; c.lineWidth = 2 * dp;
    c.beginPath(); c.moveTo(x - w / 2, y - h); c.lineTo(x - w / 2, y + h); c.moveTo(x + w / 2, y - h); c.lineTo(x + w / 2, y + h); c.stroke();
  }

  private ladder(c: Ctx, x: number, y: number, w: number, l: number, color: RGB) {
    const L = x - w / 2, R = x + w / 2, T = y - l / 2, B = y + l / 2;
    c.lineCap = 'butt';
    const frame = (col: string, lw: number) => {
      c.beginPath();
      c.moveTo(L, T); c.lineTo(L, B); c.moveTo(R, T); c.lineTo(R, B);
      for (let i = 0; i <= 8; i++) { const ry = T + (l * i) / 8; c.moveTo(L, ry); c.lineTo(R, ry); }
      c.strokeStyle = col; c.lineWidth = lw; c.stroke();
    };
    frame('rgba(0,0,0,0.502)', 4.4 * this.dp);
    frame(css(color, 1), 2.2 * this.dp);
  }

  private rebounder(c: Ctx, x: number, y: number, w: number, h: number, color: RGB) {
    const dp = this.dp, L = x - w / 2, T = y - h;
    c.fillStyle = SHADOW; roundRect(c, L - 2 * dp, T - dp, w + 4 * dp, 2 * h + 4.2 * dp, 4 * dp); c.fill();
    c.fillStyle = '#FFFFFF'; roundRect(c, L - 1.6 * dp, T - 1.6 * dp, w + 3.2 * dp, 2 * h + 3.2 * dp, 4 * dp); c.fill();
    c.fillStyle = css(color, 1); roundRect(c, L, T, w, 2 * h, 3 * dp); c.fill();
    c.strokeStyle = 'rgba(255,255,255,0.6)'; c.lineWidth = 0.9 * dp; c.lineCap = 'butt';
    c.beginPath();
    for (let gx = L + w / 6; gx < L + w - 1; gx += w / 6) { c.moveTo(gx, T); c.lineTo(gx, T + 2 * h); }
    c.moveTo(L, y); c.lineTo(L + w, y);
    c.stroke();
  }

  label(c: Ctx, t: Label, x: number, y: number, s: Sizing) {
    const dp = this.dp, size = s.labelTextSize();
    c.font = FONT(700, size);
    const color = parse(t.colorHex, '#FFFFFF');
    const hw = c.measureText(t.text).width / 2 + 7 * dp, hh = size * 0.78;
    const rot = t.rotation ?? 0;
    if (rot) { c.save(); c.translate(x, y); c.rotate(rot * RAD); c.translate(-x, -y); }
    c.fillStyle = isLight(color) ? 'rgba(15,23,42,0.651)' : 'rgba(255,255,255,0.902)';
    roundRect(c, x - hw, y - hh, hw * 2, hh * 2, hh * 0.6); c.fill();
    c.fillStyle = css(color, 1);
    drawCentered(c, t.text, x, y);
    if (rot) c.restore();
  }

  /** Line with its style, arrowhead and sequence badge; [highlight] is a halo colour (selection / eraser). */
  line(c: Ctx, l: Line, tr: ViewTransform, s: Sizing, color: RGB, highlight: string | null, trimStart = 0, trimEnd = 0, badge?: Pt) {
    const dp = this.dp;
    let x0 = tr.sx(l.startX), y0 = tr.sy(l.startY), x2 = tr.sx(l.endX), y2 = tr.sy(l.endY);
    const curved = l.controlX !== undefined && l.controlY !== undefined;
    const x1 = curved ? tr.sx(l.controlX!) : (x0 + x2) / 2, y1 = curved ? tr.sy(l.controlY!) : (y0 + y2) / 2;
    const raw = Math.hypot(x2 - x0, y2 - y0);
    if (raw > (trimStart + trimEnd) * 1.6) {
      if (trimStart > 0) {
        const dx = (curved ? x1 : x2) - x0, dy = (curved ? y1 : y2) - y0, n = Math.max(Math.hypot(dx, dy), 0.001);
        x0 += (dx / n) * trimStart; y0 += (dy / n) * trimStart;
      }
      if (trimEnd > 0) {
        const dx = x2 - (curved ? x1 : x0), dy = y2 - (curved ? y1 : y0), n = Math.max(Math.hypot(dx, dy), 0.001);
        x2 -= (dx / n) * trimEnd; y2 -= (dy / n) * trimEnd;
      }
    }
    const chord = Math.hypot(x2 - x0, y2 - y0);
    if (chord < 1) return;
    const shot = l.style === 'SHOT';
    const width = lineWidthPx(l, s);
    const hasArrow = l.hasArrow ?? true;
    const headLen = !hasArrow ? 0
      : shot ? Math.min(Math.max(LINES.SHOT_ARROW_MIN * dp * s.iconScale, width * LINES.SHOT_ARROW_PER_WIDTH), chord * LINES.SHOT_ARROW_MAX_CHORD)
        : Math.min(Math.max(LINES.ARROW_MIN * dp, width * LINES.ARROW_PER_WIDTH), chord * LINES.ARROW_MAX_CHORD);
    const tx = curved ? x2 - x1 : x2 - x0, ty = curved ? y2 - y1 : y2 - y0;
    const tn = Math.max(Math.hypot(tx, ty), 0.001), ux = tx / tn, uy = ty / tn;
    const ex = x2 - ux * headLen * 0.7, ey = y2 - uy * headLen * 0.7;
    const path = this.buildPath(l.style, curved, x0, y0, x1, y1, ex, ey);
    const colorCss = css(color, 1);
    c.lineJoin = 'round';
    if (highlight) {
      c.setLineDash([]); c.lineCap = 'round'; c.strokeStyle = highlight; c.lineWidth = width + 12 * dp; c.stroke(path);
    }
    const seq = () => {
      if (l.sequenceNumber === undefined) return;
      if (badge) this.sequenceBadge(c, badge.x, badge.y, String(l.sequenceNumber), colorCss, s.seqBadgeR());
      else {
        const d = Math.min(18 * dp, chord * 0.3), t = Math.min(0.4, Math.max(0.04, d / chord)), u = 1 - t;
        this.sequenceBadge(c, u * u * x0 + 2 * u * t * x1 + t * t * x2, u * u * y0 + 2 * u * t * y1 + t * t * y2, String(l.sequenceNumber), colorCss, s.seqBadgeR());
      }
    };
    if (shot) {
      const gap = width * LINES.SHOT_GAP, under = OUTLINE.LINE_UNDERSTROKE * dp;
      withLayer(c, 1, (k) => {
        k.lineJoin = 'round'; k.lineCap = 'butt'; k.setLineDash([]);
        k.strokeStyle = UNDERSTROKE; k.lineWidth = width + under; k.stroke(path);
        k.strokeStyle = colorCss; k.lineWidth = width; k.stroke(path);
        k.strokeStyle = UNDERSTROKE_SOLID; k.lineWidth = gap + under * 0.6; k.stroke(path);
        k.globalCompositeOperation = 'destination-out';
        k.strokeStyle = '#000'; k.lineWidth = gap; k.stroke(path);
        k.globalCompositeOperation = 'source-over';
      });
      if (hasArrow) this.arrowHead(c, x2, y2, ux, uy, headLen, colorCss);
      seq();
      return;
    }
    c.lineCap = l.style === 'SOLID_PASS' || l.style === 'SNAKED_DRIBBLE' ? 'round' : 'butt';
    const dash = l.style === 'DASHED_RUN' ? LINE_DASH.DASHED_RUN : l.style === 'TRANSITION_COUNTER' ? LINE_DASH.TRANSITION_COUNTER : [];
    c.setLineDash(dash.map((d) => d * dp));
    c.strokeStyle = UNDERSTROKE; c.lineWidth = width + OUTLINE.LINE_UNDERSTROKE * dp; c.stroke(path);
    c.strokeStyle = colorCss; c.lineWidth = width; c.stroke(path);
    c.setLineDash([]);
    if (hasArrow) this.arrowHead(c, x2, y2, ux, uy, headLen, colorCss);
    seq();
  }

  private buildPath(style: Line['style'], curved: boolean, x0: number, y0: number, x1: number, y1: number, x2: number, y2: number): Path2D {
    const p = new Path2D();
    p.moveTo(x0, y0);
    if (style !== 'SNAKED_DRIBBLE') {
      if (curved) p.quadraticCurveTo(x1, y1, x2, y2); else p.lineTo(x2, y2);
      return p;
    }
    const dp = this.dp;
    const len = curved ? (Math.hypot(x1 - x0, y1 - y0) + Math.hypot(x2 - x1, y2 - y1) + Math.hypot(x2 - x0, y2 - y0)) / 2 : Math.hypot(x2 - x0, y2 - y0);
    const steps = Math.max(8, Math.ceil(len / (LINES.SNAKE_STEP * dp)));
    const wave = LINES.SNAKE_WAVELENGTH * dp, amp = LINES.SNAKE_AMPLITUDE * dp;
    for (let i = 1; i <= steps; i++) {
      const t = i / steps, u = 1 - t;
      const px = u * u * x0 + 2 * u * t * x1 + t * t * x2, py = u * u * y0 + 2 * u * t * y1 + t * t * y2;
      const tx = 2 * u * (x1 - x0) + 2 * t * (x2 - x1), ty = 2 * u * (y1 - y0) + 2 * t * (y2 - y1);
      const tn = Math.max(Math.hypot(tx, ty), 0.001);
      const dist = t * len;
      const taper = Math.min(1, Math.min(dist, len - dist) / (wave * 0.6));
      const off = amp * taper * Math.sin((2 * Math.PI * dist) / wave);
      p.lineTo(px - (ty / tn) * off, py + (tx / tn) * off);
    }
    return p;
  }

  private arrowHead(c: Ctx, x: number, y: number, dx: number, dy: number, len: number, color: string) {
    const hw = len * LINES.ARROW_HALF_WIDTH;
    c.beginPath();
    c.moveTo(x, y);
    c.lineTo(x - dx * len - dy * hw, y - dy * len + dx * hw);
    c.lineTo(x - dx * len * LINES.ARROW_NOTCH, y - dy * len * LINES.ARROW_NOTCH);
    c.lineTo(x - dx * len + dy * hw, y - dy * len - dx * hw);
    c.closePath();
    c.lineJoin = 'round'; c.setLineDash([]);
    c.strokeStyle = UNDERSTROKE; c.lineWidth = OUTLINE.LINE_UNDERSTROKE * this.dp; c.stroke();
    c.fillStyle = color; c.fill();
  }

  private sequenceBadge(c: Ctx, x: number, y: number, label: string, color: string, r: number) {
    const dp = this.dp;
    this.discHalo(c, x, y, r - dp);
    fillCircle(c, x, y, r, INK);
    c.strokeStyle = color; c.lineWidth = 1.5 * dp; circle(c, x, y, r - 0.75 * dp); c.stroke();
    let size = r * (label.length > 1 ? 1.08 : 1.38);
    c.font = FONT(700, size);
    const w = c.measureText(label).width;
    if (w > r * 1.5) { size *= (r * 1.5) / w; c.font = FONT(700, size); }
    c.fillStyle = '#FFFFFF';
    drawCentered(c, label, x, y);
  }
}
