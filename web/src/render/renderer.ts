// Port of PitchRenderer.kt: draw order, selection rings, erase marks, zone/line handles and gesture previews.
import type { EquipmentType, G, MeasurementUnit, Player, Team, ZoneShape } from '../model/types';
import { UNIT_PER_YARD, UNIT_SHORT } from '../model/types';
import type { Insets, Pt } from '../model/pitch';
import { Declutter, NO_INSETS, PitchLayout, Sizing, ViewTransform, curveMid, isBall } from '../model/pitch';
import { nextPlayerLabel, lineDefaultColor, defaultStroke, isPlain, PLAIN_LINE, teamColor as teamHex } from '../model/ops';
import { GHOST_DIFF, LINES } from '../model/tokens';
import type { GhostDiff } from '../cocoach/ghostdiff';
import { ItemArt, withLayer, type PlayerIconStyle, DEFAULTS } from './art';
import { css, parse, type RGB } from './color';
import { drawMarkings, roundRect } from './markings';
import { FONT, drawCentered } from './text';

export const SELECT = '#38BDF8';
export const SELECT_DEEP = '#0284C7';
const GLOW = 'rgba(56,189,248,0.302)';
const ERASE_GLOW = 'rgba(239,68,68,0.4)';
export const DANGER = '#EF4444';

export interface Interaction {
  selection: Set<string>;
  eraseMarks: Set<string>;
  dragging: boolean;
  snapTarget?: string | null;
  lasso?: { minX: number; minY: number; maxX: number; maxY: number } | null;
  zonePreview?: { shape: ZoneShape; x0: number; y0: number; x1: number; y1: number } | null;
  coneBox?: { x0: number; y0: number; x1: number; y1: number; colorHex?: string } | null;
  linePreview?: { style: G['lines'][number]['style']; sx: number; sy: number; ex: number; ey: number; colorHex?: string; plain?: boolean; snapped?: boolean } | null;
  ghost?: { kind: 'player'; team: Team; x: number; y: number } | { kind: 'equipment'; type: EquipmentType; x: number; y: number; colorHex?: string; rotation?: number } | null;
  dropPoint?: Pt | null;
  overDelete?: boolean;
}

export interface RenderOptions {
  night: boolean;
  dp: number;
  iconStyle: PlayerIconStyle;
  itemScale: number;
  rulers?: boolean;
  insets?: Insets;
  interaction?: Interaction | null;
  /** A Co-Coach suggestion to show instead of the drill. */
  diff?: GhostDiff | null;
}

export class PitchRenderer {
  private art: ItemArt;
  private declutter = new Declutter();
  constructor(private dp: number) { this.art = new ItemArt(dp); }

  setDp(dp: number) { if (dp !== this.dp) { this.dp = dp; this.art = new ItemArt(dp); } }

  private teamColor(g: G, team: Team): RGB { return parse(teamHex(g, team)); }
  private secondaryColor(g: G, team: Team, primary: RGB): RGB {
    const kit = team === 'HOME' ? g.homeKit : team === 'AWAY' ? g.awayKit : team === 'NEUTRAL' ? g.neutralKit : undefined;
    return this.art.secondaryFor(primary, kit?.secondaryColorHex);
  }

  draw(c: CanvasRenderingContext2D, g: G, layout: PitchLayout, tr: ViewTransform, o: RenderOptions) {
    this.setDp(o.dp);
    if (o.diff) g = o.diff.graphic;
    drawMarkings(c, layout, tr, g, o.night, o.dp, o.rulers ?? true, o.insets ?? NO_INSETS);
    const s = new Sizing(tr, o.dp, layout.upy, o.itemScale);
    if (o.diff) { this.drawDiff(c, o.diff, tr, s, o.iconStyle); return; }
    const ia = o.interaction ?? null;
    const sel = ia?.selection ?? new Set<string>();
    const erase = ia?.eraseMarks ?? new Set<string>();
    const single = sel.size === 1 ? [...sel][0] : null;
    this.drawItems(c, g, tr, s, sel, erase, single, o.iconStyle, !!ia);
    if (ia) this.drawInteraction(c, g, tr, s, ia, single, o.iconStyle);
  }

  /** Clean render fitted to w x h (thumbnails, PNG export). */
  drawStatic(c: CanvasRenderingContext2D, g: G, w: number, h: number, night: boolean, dp: number, iconStyle: PlayerIconStyle, rulers = false) {
    const layout = PitchLayout.of(g);
    this.draw(c, g, layout, ViewTransform.build(layout, w, h, 1, 500, 500), { night, dp, iconStyle, itemScale: 1, rulers });
  }

  private anchorTrim(g: G, wx: number, wy: number, tr: ViewTransform, s: Sizing, style: PlayerIconStyle) {
    const sx = tr.sx(wx), sy = tr.sy(wy);
    for (const p of g.players) {
      const r = s.playerR(p.scale) * (style === 'TACTICAL_PAWN' ? 1.05 : 1);
      const d = Math.hypot(tr.sx(p.x) - sx, tr.sy(p.y) - sy);
      if (d < r * 0.9) return Math.max(0, r - d + 3 * this.dp);
    }
    return 0;
  }

  private drawItems(c: CanvasRenderingContext2D, g: G, tr: ViewTransform, s: Sizing, sel: Set<string>, erase: Set<string>, single: string | null, style: PlayerIconStyle, interactive: boolean, glow?: Map<string, string>) {
    const dp = this.dp;
    const dc = this.declutter;
    dc.ball.clear(); dc.label.clear(); dc.badge.clear();
    dc.compute(g, tr, s, sel);
    this.drawZones(c, g, tr, sel, erase, single, interactive);
    this.drawUnitLinks(c, g, tr);
    for (const p of g.players) {
      if (!p.showCoverShadow && !p.showGkAngleArc) continue;
      const x = tr.sx(p.x), y = tr.sy(p.y), facing = p.facingAngle ?? 0;
      if (p.showCoverShadow) this.art.coverShadow(c, x, y, facing, Math.max(9 * s.upy * tr.k, 60 * dp));
      if (p.showGkAngleArc) this.art.gkArc(c, x, y, facing, Math.max(7 * s.upy * tr.k, 52 * dp), this.teamColor(g, p.team));
    }
    for (const l of g.lines) {
      const hl = erase.has(l.id) ? ERASE_GLOW : sel.has(l.id) ? GLOW : glow?.get(l.id) ?? null;
      // A plain line is a marking, not a pass: it never stops short of a player it happens to cross.
      const plain = isPlain(l);
      this.art.line(c, l, tr, s, parse(l.colorHex ?? lineDefaultColor(l.style)), hl,
        plain ? 0 : this.anchorTrim(g, l.startX, l.startY, tr, s, style), plain ? 0 : this.anchorTrim(g, l.endX, l.endY, tr, s, style), dc.badge.get(l.id));
    }
    for (const e of g.equipment) if (!isBall(e)) this.drawEquipment(c, e, tr, s, sel.has(e.id), erase.has(e.id));
    for (const p of g.players) {
      const x = tr.sx(p.x), y = tr.sy(p.y), r = s.playerR(p.scale);
      if (erase.has(p.id)) this.eraseRing(c, x, y, r * 1.3 + 6 * dp);
      else if (sel.has(p.id)) this.selectionRing(c, x, y, r * (style === 'TACTICAL_PAWN' ? 1.3 : 1) + 6 * dp);
      const primary = this.teamColor(g, p.team);
      this.art.player(c, p, x, y, r, primary, this.secondaryColor(g, p.team, primary), style);
    }
    for (const e of g.equipment) if (isBall(e)) this.drawEquipment(c, e, tr, s, sel.has(e.id), erase.has(e.id), dc.ball.get(e.id));
    for (const t of g.labels) {
      const at = dc.label.get(t.id);
      const x = at ? at.x : tr.sx(t.x), y = at ? at.y : tr.sy(t.y);
      if (sel.has(t.id) || erase.has(t.id)) {
        const hw = s.labelHalfWidth(t.text) + 4 * dp, hh = s.labelTextSize() * 0.78 + 5 * dp;
        roundRect(c, x - hw, y - hh, hw * 2, hh * 2, hh);
        if (erase.has(t.id)) { c.fillStyle = ERASE_GLOW; c.fill(); } else this.dashedSel(c);
      }
      this.art.label(c, t, x, y, s);
    }
  }

  /**
   * A suggestion in full: removed items faded with a red dashed ring, moved items faint at their old spot with an amber
   * trail to the new one, and halos on what is new (green) or moved (amber).
   */
  private drawDiff(c: CanvasRenderingContext2D, d: GhostDiff, tr: ViewTransform, s: Sizing, style: PlayerIconStyle) {
    const dp = this.dp, g = d.graphic, D = GHOST_DIFF, none = new Set<string>();
    const items = (k: CanvasRenderingContext2D, what: G, glow?: Map<string, string>) => this.drawItems(k, what, tr, s, none, none, null, style, false, glow);
    // Two layers cannot nest (they share one scratch canvas), so faint items are drawn on a canvas of their own.
    const faint = (what: G, alpha: number) => {
      const k = document.createElement('canvas');
      k.width = c.canvas.width; k.height = c.canvas.height;
      const kc = k.getContext('2d')!;
      kc.setTransform(c.getTransform());
      items(kc, what);
      c.save(); c.setTransform(1, 0, 0, 1, 0, 0); c.globalAlpha = alpha; c.drawImage(k, 0, 0); c.restore();
    };
    const circle = (x: number, y: number, r: number) => { c.beginPath(); c.arc(x, y, r, 0, Math.PI * 2); };
    const pill = (text: string, x: number, y: number, pad: number) => {
      const hw = s.labelHalfWidth(text) + pad, hh = s.labelTextSize() * 0.78 + pad;
      roundRect(c, x - hw, y - hh, hw * 2, hh * 2, hh);
    };
    if (d.removedCount) {
      faint(d.removed, D.REMOVED_ALPHA);
      const ring = () => this.dashedSel(c, D.REMOVED);
      for (const p of d.removed.players) { circle(tr.sx(p.x), tr.sy(p.y), s.playerR(p.scale) * 1.25 + 4 * dp); ring(); }
      for (const e of d.removed.equipment) if (!e.attachedToPlayerId) { circle(tr.sx(e.x), tr.sy(e.y), s.equipmentR(e) + 5 * dp); ring(); }
      for (const t of d.removed.labels) { pill(t.text, tr.sx(t.x), tr.sy(t.y), 6 * dp); ring(); }
    }
    if (d.movedFrom.size) {
      faint(d.before, D.FROM_ALPHA);
      for (const now of [...g.players, ...g.equipment, ...g.labels]) {
        const from = d.movedFrom.get(now.id);
        if (!from) continue;
        const x0 = tr.sx(from.x), y0 = tr.sy(from.y), x1 = tr.sx(now.x), y1 = tr.sy(now.y), len = Math.hypot(x1 - x0, y1 - y0);
        if (len < 10 * dp) continue;
        const ux = (x1 - x0) / len, uy = (y1 - y0) / len, stop = s.playerR(1) + 4 * dp, a = 7 * dp;
        const hx = x1 - ux * stop, hy = y1 - uy * stop;
        c.strokeStyle = D.MOVED; c.lineWidth = 2 * dp; c.setLineDash(D.TRAIL_DASH.map((v) => v * dp));
        c.beginPath(); c.moveTo(x0, y0); c.lineTo(hx, hy); c.stroke(); c.setLineDash([]);
        c.beginPath(); c.moveTo(hx, hy);
        c.lineTo(hx - ux * a - uy * a * 0.6, hy - uy * a + ux * a * 0.6); c.lineTo(hx - ux * a + uy * a * 0.6, hy - uy * a - ux * a * 0.6);
        c.closePath(); c.fillStyle = D.MOVED; c.fill();
      }
    }
    // Halos go under the suggestion's items, so the art stays crisp on top.
    const colour = (id: string) => (d.added.has(id) ? D.ADDED : d.movedFrom.has(id) ? D.MOVED : null);
    const halo = (id: string, shape: () => void, fill = true) => {
      const col = colour(id);
      if (!col) return;
      shape();
      if (fill) { c.fillStyle = css(parse(col), D.HALO_FILL_ALPHA); c.fill(); }
      c.strokeStyle = col; c.lineWidth = D.HALO_WIDTH * dp; c.stroke();
    };
    for (const z of g.zones) halo(z.id, () => {
      const L = tr.sx(z.x), T = tr.sy(z.y), W = tr.sx(z.x + z.width) - L, H = tr.sy(z.y + z.height) - T;
      c.beginPath();
      if (z.shape === 'ELLIPSE') c.ellipse(L + W / 2, T + H / 2, W / 2, H / 2, 0, 0, Math.PI * 2); else c.rect(L, T, W, H);
    }, false);
    const glow = new Map<string, string>();
    for (const l of g.lines) { const col = colour(l.id); if (col) glow.set(l.id, css(parse(col), D.HALO_FILL_ALPHA)); }
    for (const p of g.players) halo(p.id, () => circle(tr.sx(p.x), tr.sy(p.y), s.playerR(p.scale) * 1.2 + 4 * dp));
    for (const e of g.equipment) halo(e.id, () => circle(tr.sx(e.x), tr.sy(e.y), s.equipmentR(e) + 6 * dp));
    const spots = new Declutter().compute(g, tr, s).label;
    for (const t of g.labels) halo(t.id, () => { const at = spots.get(t.id); pill(t.text, at?.x ?? tr.sx(t.x), at?.y ?? tr.sy(t.y), 7 * dp); });
    items(c, g, glow);
  }

  private dashedSel(c: CanvasRenderingContext2D, color = SELECT) {
    c.strokeStyle = color; c.lineWidth = 2 * this.dp; c.setLineDash([7 * this.dp, 5 * this.dp]); c.stroke(); c.setLineDash([]);
  }

  private drawEquipment(c: CanvasRenderingContext2D, e: G['equipment'][number], tr: ViewTransform, s: Sizing, selected: boolean, erasing: boolean, at?: Pt) {
    const x = at ? at.x : tr.sx(e.x), y = at ? at.y : tr.sy(e.y);
    if (erasing) this.eraseRing(c, x, y, s.equipmentR(e) + 7 * this.dp);
    else if (selected) this.selectionRing(c, x, y, s.equipmentR(e) + 6 * this.dp);
    this.art.equipment(c, e, x, y, s);
  }

  private selectionRing(c: CanvasRenderingContext2D, x: number, y: number, r: number) {
    const dp = this.dp;
    c.beginPath(); c.arc(x, y, r + 3 * dp, 0, Math.PI * 2); c.fillStyle = GLOW; c.fill();
    c.beginPath(); c.arc(x, y, r, 0, Math.PI * 2);
    c.strokeStyle = 'rgba(0,0,0,0.349)'; c.lineWidth = 4.6 * dp; c.stroke();
    c.strokeStyle = SELECT; c.lineWidth = 2.6 * dp; c.stroke();
  }

  private eraseRing(c: CanvasRenderingContext2D, x: number, y: number, r: number) {
    c.beginPath(); c.arc(x, y, r, 0, Math.PI * 2);
    c.fillStyle = ERASE_GLOW; c.fill();
    c.strokeStyle = DANGER; c.lineWidth = 2.4 * this.dp; c.stroke();
  }

  private drawZones(c: CanvasRenderingContext2D, g: G, tr: ViewTransform, sel: Set<string>, erase: Set<string>, single: string | null, interactive: boolean) {
    if (!g.zones.length) return;
    const dp = this.dp;
    const order = g.zones.map((z, i) => ({ z, i })).sort((a, b) => (a.z.zIndex ?? 0) - (b.z.zIndex ?? 0) || a.i - b.i).map((x) => x.z);
    for (const z of order) {
      const color = erase.has(z.id) ? parse(DANGER) : parse(z.colorHex, '#FFFFFF');
      const L = tr.sx(z.x), T = tr.sy(z.y), R = tr.sx(z.x + z.width), B = tr.sy(z.y + z.height);
      const alpha = erase.has(z.id) ? 0.35 : Math.min(1, Math.max(0, z.alpha ?? 0.2));
      const shape = () => {
        c.beginPath();
        if (z.shape === 'ELLIPSE') c.ellipse((L + R) / 2, (T + B) / 2, Math.abs(R - L) / 2, Math.abs(B - T) / 2, 0, 0, Math.PI * 2);
        else c.rect(L, T, R - L, B - T);
      };
      shape();
      c.fillStyle = css(color, alpha); c.fill();
      c.strokeStyle = css(color, 0xd9 / 255); c.lineWidth = 1.6 * dp; c.setLineDash([]); c.stroke();
      if (z.isLocked && interactive) this.lockGlyph(c, L + 13 * dp, T + 13 * dp);
      if (sel.has(z.id)) {
        shape(); this.dashedSel(c);
        if (z.id === single && !z.isLocked) { this.handleDot(c, L, T); this.handleDot(c, R, T); this.handleDot(c, R, B); this.handleDot(c, L, B); }
      }
    }
  }

  private lockGlyph(c: CanvasRenderingContext2D, x: number, y: number) {
    const dp = this.dp;
    c.beginPath(); c.arc(x, y, 9.5 * dp, 0, Math.PI * 2); c.fillStyle = 'rgba(15,23,42,0.8)'; c.fill();
    c.beginPath(); c.ellipse(x, y - 3.5 * dp, 3 * dp, 3 * dp, 0, Math.PI, 0);
    c.strokeStyle = '#FFFFFF'; c.lineWidth = 1.5 * dp; c.stroke();
    roundRect(c, x - 4.5 * dp, y - 2 * dp, 9 * dp, 6.5 * dp, 1.5 * dp); c.fillStyle = '#FFFFFF'; c.fill();
  }

  private handleDot(c: CanvasRenderingContext2D, x: number, y: number, r = 7.5 * this.dp) {
    const dp = this.dp;
    c.beginPath(); c.arc(x, y + dp, r + 1.6 * dp, 0, Math.PI * 2); c.fillStyle = 'rgba(0,0,0,0.251)'; c.fill();
    c.beginPath(); c.arc(x, y, r, 0, Math.PI * 2); c.fillStyle = '#FFFFFF'; c.fill();
    c.beginPath(); c.arc(x, y, r - 1.3 * dp, 0, Math.PI * 2); c.strokeStyle = SELECT_DEEP; c.lineWidth = 2.6 * dp; c.stroke();
  }

  private drawUnitLinks(c: CanvasRenderingContext2D, g: G, tr: ViewTransform) {
    const seen = new Set<string>();
    for (const p of g.players) {
      const u = p.linkedUnitId;
      if (!u || seen.has(u)) continue;
      seen.add(u);
      const pts = g.players.filter((q) => q.linkedUnitId === u).slice(0, 32).map((q) => ({ x: tr.sx(q.x), y: tr.sy(q.y) }));
      pts.sort((a, b) => (g.isHorizontalPitch ? a.y - b.y : a.x - b.x));
      this.art.unitLink(c, pts);
    }
  }

  private drawInteraction(c: CanvasRenderingContext2D, g: G, tr: ViewTransform, s: Sizing, ia: Interaction, single: string | null, style: PlayerIconStyle) {
    const dp = this.dp;
    if (single && !ia.dragging) {
      const l = g.lines.find((x) => x.id === single);
      if (l) {
        const mid = curveMid(l);
        this.handleDot(c, tr.sx(l.startX), tr.sy(l.startY), 6.5 * dp);
        this.handleDot(c, tr.sx(l.endX), tr.sy(l.endY), 6.5 * dp);
        const mx = tr.sx(mid.x), my = tr.sy(mid.y);
        c.beginPath(); c.arc(mx, my + dp, 11.5 * dp, 0, Math.PI * 2); c.fillStyle = 'rgba(0,0,0,0.251)'; c.fill();
        c.beginPath(); c.arc(mx, my, 10 * dp, 0, Math.PI * 2); c.fillStyle = SELECT_DEEP; c.fill();
        c.strokeStyle = '#FFFFFF'; c.lineWidth = 2.4 * dp; c.stroke();
        c.beginPath(); c.arc(mx, my, 3 * dp, 0, Math.PI * 2); c.fillStyle = '#FFFFFF'; c.fill();
      }
    }
    if (ia.snapTarget) {
      const p = g.players.find((x) => x.id === ia.snapTarget);
      if (p) this.selectionRing(c, tr.sx(p.x), tr.sy(p.y), s.playerR(p.scale) * 1.3 + 6 * dp);
    }
    if (ia.lasso) {
      const b = ia.lasso;
      c.beginPath(); c.rect(tr.sx(b.minX), tr.sy(b.minY), tr.sx(b.maxX) - tr.sx(b.minX), tr.sy(b.maxY) - tr.sy(b.minY));
      c.fillStyle = 'rgba(56,189,248,0.149)'; c.fill(); this.dashedSel(c);
    }
    if (ia.zonePreview) {
      const zp = ia.zonePreview;
      const L = tr.sx(Math.min(zp.x0, zp.x1)), T = tr.sy(Math.min(zp.y0, zp.y1)), R = tr.sx(Math.max(zp.x0, zp.x1)), B = tr.sy(Math.max(zp.y0, zp.y1));
      c.beginPath();
      if (zp.shape === 'ELLIPSE') c.ellipse((L + R) / 2, (T + B) / 2, (R - L) / 2, (B - T) / 2, 0, 0, Math.PI * 2); else c.rect(L, T, R - L, B - T);
      c.fillStyle = 'rgba(255,255,255,0.2)'; c.fill();
      c.strokeStyle = '#FFFFFF'; c.lineWidth = 1.6 * dp; c.stroke();
      this.dimensionChip(c, (L + R) / 2, T - 16 * dp, Math.abs(zp.x1 - zp.x0), Math.abs(zp.y1 - zp.y0), s, g.displayUnit);
    }
    if (ia.coneBox) {
      const cb = ia.coneBox;
      const L = tr.sx(Math.min(cb.x0, cb.x1)), T = tr.sy(Math.min(cb.y0, cb.y1)), R = tr.sx(Math.max(cb.x0, cb.x1)), B = tr.sy(Math.max(cb.y0, cb.y1));
      c.beginPath(); c.rect(L, T, R - L, B - T);
      c.fillStyle = 'rgba(255,255,255,0.122)'; c.fill(); this.dashedSel(c, '#FFFFFF');
      const col = parse(cb.colorHex, DEFAULTS.CONE), h = s.coneHalf(1);
      this.art.cone(c, L, T, h, col); this.art.cone(c, R, T, h, col); this.art.cone(c, R, B, h, col); this.art.cone(c, L, B, h, col);
      this.dimensionChip(c, (L + R) / 2, (T + B) / 2, Math.abs(cb.x1 - cb.x0), Math.abs(cb.y1 - cb.y0), s, g.displayUnit);
    }
    if (ia.linePreview) {
      const lp = ia.linePreview;
      if (lp.snapped) this.snapGuide(c, tr, lp);
      this.art.line(c, {
        id: 'preview', style: lp.style, startX: lp.sx, startY: lp.sy, endX: lp.ex, endY: lp.ey, hasArrow: !lp.plain,
        strokeWidth: lp.plain ? LINES.PLAIN_STROKE : defaultStroke(lp.style),
      }, tr, s, parse(lp.colorHex ?? (lp.plain ? PLAIN_LINE : lineDefaultColor(lp.style))), null);
    }
    if (ia.ghost) {
      const gh = ia.ghost;
      const x = tr.sx(gh.x), y = tr.sy(gh.y);
      if (gh.kind === 'player') {
        const primary = this.teamColor(g, gh.team);
        const p: Player = { id: 'ghost', x: gh.x, y: gh.y, team: gh.team, label: nextPlayerLabel(g, gh.team) };
        this.art.player(c, p, x, y, s.playerR(1), primary, this.secondaryColor(g, gh.team, primary), style, true);
      } else {
        withLayer(c, 160 / 255, (k) => this.art.equipment(k, { id: 'ghost', type: gh.type, x: gh.x, y: gh.y, colorHex: gh.colorHex, rotation: gh.rotation }, x, y, s));
      }
    }
    if (ia.dropPoint) {
      const x = tr.sx(ia.dropPoint.x), y = tr.sy(ia.dropPoint.y);
      const inner = 4 * dp, outer = 13 * dp;
      const cross = () => {
        c.beginPath();
        c.moveTo(x - outer, y); c.lineTo(x - inner, y); c.moveTo(x + inner, y); c.lineTo(x + outer, y);
        c.moveTo(x, y - outer); c.lineTo(x, y - inner); c.moveTo(x, y + inner); c.lineTo(x, y + outer);
        c.stroke();
      };
      c.lineCap = 'butt';
      c.strokeStyle = 'rgba(0,0,0,0.4)'; c.lineWidth = 3.2 * dp; cross();
      c.strokeStyle = ia.overDelete ? DANGER : '#FFFFFF'; c.lineWidth = 1.6 * dp; cross();
    }
  }

  /** Faint dashed guide along the axis a line has snapped to, running a little past both ends (lines.snap.guide). */
  private snapGuide(c: CanvasRenderingContext2D, tr: ViewTransform, lp: { sx: number; sy: number; ex: number; ey: number }) {
    const dp = this.dp;
    const x0 = tr.sx(lp.sx), y0 = tr.sy(lp.sy), x1 = tr.sx(lp.ex), y1 = tr.sy(lp.ey);
    const len = Math.max(Math.hypot(x1 - x0, y1 - y0), 0.001);
    const ux = (x1 - x0) / len, uy = (y1 - y0) / len;
    const ext = LINES.SNAP_GUIDE_EXTEND * dp;
    c.save();
    c.lineCap = 'butt';
    c.strokeStyle = `rgba(255,255,255,${LINES.SNAP_GUIDE_ALPHA})`;
    c.lineWidth = LINES.SNAP_GUIDE_WIDTH * dp;
    c.setLineDash(LINES.SNAP_GUIDE_DASH.map((d) => d * dp));
    c.beginPath();
    c.moveTo(x0 - ux * ext, y0 - uy * ext); c.lineTo(x1 + ux * ext, y1 + uy * ext);
    c.stroke();
    c.restore();
  }

  private dimensionChip(c: CanvasRenderingContext2D, cx: number, cy: number, wWorld: number, hWorld: number, s: Sizing, unit: MeasurementUnit) {
    const dp = this.dp;
    const fmt = (w: number) => Math.round((w / s.upy) * UNIT_PER_YARD[unit]);
    const label = `${fmt(wWorld)} × ${fmt(hWorld)} ${UNIT_SHORT[unit]}`;
    c.font = FONT(700, 12 * dp);
    const tw = c.measureText(label).width;
    roundRect(c, cx - tw / 2 - 9 * dp, cy - 11 * dp, tw + 18 * dp, 22 * dp, 11 * dp);
    c.fillStyle = 'rgba(15,23,42,0.902)'; c.fill();
    c.fillStyle = '#FFFFFF';
    drawCentered(c, label, cx, cy);
  }
}

/**
 * Size of one Android dp in CSS px for a view. 1 on phones; on large desktop canvases items grow a little
 * (up to 1.3x) so they keep a similar share of a much bigger pitch.
 */
export const dpFor = (vw: number, vh: number) => Math.min(1.3, Math.max(1, Math.sqrt(Math.min(vw, vh) / 460)));
