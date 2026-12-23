// ToolArt.kt and the thumbnails of UiParts.kt: the real on-pitch art in miniature, drawn with the board's own code.
import { useEffect, useRef } from 'preact/hooks';
import type { Tool } from '../editor/controller';
import type { EquipmentType, G, Graphic, Line, Player, Team } from '../model/types';
import { PitchLayout, Sizing, ViewTransform, MARGIN } from '../model/pitch';
import { toG } from '../model/codec';
import * as Ops from '../model/ops';
import { ItemArt, type PlayerIconStyle } from '../render/art';
import { parse } from '../render/color';
import { PitchRenderer } from '../render/renderer';
import { blankG } from '../model/blank';
import { LINES } from '../model/tokens';

const NATURAL: Record<EquipmentType, number> = {
  BALL: 24, CONE: 30, DISC_MARKER: 24, GOAL_FULL: 46, GOAL_MINI: 27, MANNEQUIN: 32, COACH: 32, POLE: 22, HURDLE: 36, AGILITY_LADDER: 76, REBOUNDER: 40,
};

function kitOf(g: G | null, team: Team) { return team === 'HOME' ? g?.homeKit : team === 'AWAY' ? g?.awayKit : team === 'NEUTRAL' ? g?.neutralKit : undefined; }

/** Draws [tool] into a square box of [box] CSS px centred on (cx, cy). */
export function drawToolArt(c: CanvasRenderingContext2D, tool: Tool, g: G | null, box: number, cx: number, cy: number, style: PlayerIconStyle, ink: string, colorHex?: string) {
  const upy = PitchLayout.of(blankG('BLANK_GRASS')).upy;
  const artFor = (natural: number) => {
    const dpS = box / natural;
    return { art: new ItemArt(dpS), s: new Sizing(new ViewTransform(0.0001, 500, 500, 1, 1, 1), dpS, upy) };
  };
  switch (tool.t) {
    case 'player': {
      const { art, s } = artFor(style === 'TACTICAL_PAWN' ? 44 : 38);
      const hex = g ? Ops.teamColor(g, tool.team) : Ops.teamColor(blankG(), tool.team);
      const primary = parse(hex);
      const sec = tool.team === 'GOALKEEPER' ? undefined : kitOf(g, tool.team)?.secondaryColorHex;
      const p: Player = { id: 't', x: 0, y: 0, team: tool.team, label: tool.team === 'GOALKEEPER' ? '1' : '' };
      art.player(c, p, cx, cy + box * 0.04, s.playerR(1), primary, art.secondaryFor(primary, sec), style);
      break;
    }
    case 'equipment': {
      const { art, s } = artFor(NATURAL[tool.type]);
      const isGoal = tool.type === 'GOAL_FULL' || tool.type === 'GOAL_MINI';
      const hex = isGoal && (!colorHex || colorHex.toUpperCase() === '#FFFFFF') ? ink : colorHex;
      art.equipment(c, { id: 't', type: tool.type, x: 0, y: 0, colorHex: hex, rotation: tool.type === 'AGILITY_LADDER' ? 90 : 0 }, cx, cy + (isGoal ? box * 0.06 : 0), s);
      break;
    }
    case 'line': {
      const { art, s } = artFor(30);
      // Map a diagonal world line onto the icon box.
      const tr = new ViewTransform(box / 100, 50 + (box / 2 - cx) / (box / 100), 50 + (box / 2 - cy) / (box / 100), box, box, 1);
      const plain = !!tool.plain;
      const l: Line = { id: 't', style: tool.style, startX: 12, startY: 82, endX: 88, endY: 18, hasArrow: !plain, strokeWidth: (plain ? LINES.PLAIN_STROKE : Ops.defaultStroke(tool.style)) * 1.1, colorHex };
      const base = (colorHex ?? Ops.lineDefaultColorFor(tool.style, plain)).toUpperCase();
      art.line(c, l, tr, s, parse(base === '#FFFFFF' || base === '#FFFFFFFF' ? ink : base), null);
      break;
    }
    case 'zone': {
      const r = box * 0.36;
      c.save();
      c.fillStyle = ink; c.globalAlpha = 0.15;
      c.beginPath();
      if (tool.shape === 'RECTANGLE') c.rect(cx - r, cy - r * 0.8, 2 * r, 1.6 * r); else c.ellipse(cx, cy, r, r * 0.8, 0, 0, Math.PI * 2);
      c.fill();
      c.globalAlpha = 1; c.strokeStyle = ink; c.lineWidth = 1.8; c.setLineDash([4, 3]);
      c.stroke();
      c.restore();
      break;
    }
    case 'eraser': {
      c.save(); c.translate(cx, cy); c.rotate(-35 * Math.PI / 180);
      const w = box * 0.62, h = box * 0.32;
      c.fillStyle = '#F87171'; c.beginPath(); c.roundRect(-w / 2, -h / 2, w / 2, h, 3); c.fill();
      c.fillStyle = ink; c.beginPath(); c.roundRect(-1, -h / 2, w / 2 + 1, h, 3); c.fill();
      c.restore();
      c.save(); c.strokeStyle = ink; c.lineWidth = 1.8; c.lineCap = 'round';
      c.beginPath(); c.moveTo(cx - box * 0.34, cy + box * 0.36); c.lineTo(cx + box * 0.1, cy + box * 0.36); c.stroke(); c.restore();
      break;
    }
    default: break;
  }
}

export function useHiDpiCanvas(w: number, h: number, draw: (c: CanvasRenderingContext2D) => void, deps: unknown[]) {
  const ref = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const cv = ref.current;
    if (!cv || w <= 0 || h <= 0) return;
    const dpr = Math.min(3, window.devicePixelRatio || 1);
    cv.width = Math.round(w * dpr); cv.height = Math.round(h * dpr);
    const c = cv.getContext('2d')!;
    c.setTransform(dpr, 0, 0, dpr, 0, 0);
    c.clearRect(0, 0, w, h);
    draw(c);
  }, [w, h, ...deps]);
  return ref;
}

/** Reads a CSS variable so canvas ink follows Daylight / Night. */
export const cssVar = (name: string) => getComputedStyle(document.documentElement).getPropertyValue(name).trim() || '#0F172A';

export function ToolArt(p: { tool: Tool; g: G | null; size: number; style: PlayerIconStyle; colorHex?: string; night: boolean }) {
  const key = JSON.stringify([p.tool, p.colorHex, p.style, p.night, p.g?.homeKit, p.g?.awayKit, p.g?.neutralKit]);
  const ref = useHiDpiCanvas(p.size, p.size, (c) => drawToolArt(c, p.tool, p.g, p.size, p.size / 2, p.size / 2, p.style, cssVar('--ink'), p.colorHex), [key]);
  return <canvas ref={ref} class="tool-art" style={{ width: p.size + 'px', height: p.size + 'px' }} aria-hidden="true" />;
}

const renderers = new Map<number, PitchRenderer>();
export const rendererFor = (dp: number) => { const k = Math.round(dp * 100); let r = renderers.get(k); if (!r) { r = new PitchRenderer(dp); renderers.set(k, r); } return r; };

export const aspectOf = (g: G) => {
  const l = PitchLayout.of(g);
  return (l.right - l.left + 2 * MARGIN) / (l.bottom - l.top + 2 * MARGIN);
};

/** Static render of a graphic at its own aspect ratio (PitchThumbnail). */
export function PitchThumb(p: { graphic: Graphic | G; height: number; night: boolean; style: PlayerIconStyle; class?: string }) {
  const g = toG(p.graphic as Graphic);
  const aspect = aspectOf(g);
  const w = p.height * aspect;
  const key = JSON.stringify(g);
  const ref = useHiDpiCanvas(w, p.height, (c) => {
    rendererFor(Math.max(0.35, w / 360)).drawStatic(c, g, w, p.height, p.night, Math.max(0.35, w / 360), p.style, false);
  }, [key, p.night, p.style]);
  return <canvas ref={ref} class={'pitch-thumb ' + (p.class ?? '')} style={{ width: w + 'px', height: p.height + 'px' }} aria-hidden="true" />;
}

/** Fills a fixed box with a thumbnail fitted and centred on surround turf (ThumbBox). */
export function ThumbBox(p: { graphic: Graphic; w: number; h: number; night: boolean; style: PlayerIconStyle }) {
  const aspect = aspectOf(toG(p.graphic));
  const h = Math.min(p.h, p.w / aspect);
  return (
    <div class="thumb-box" style={{ width: p.w + 'px', height: p.h + 'px' }}>
      <PitchThumb graphic={p.graphic} height={h} night={p.night} style={p.style} />
    </div>
  );
}

/** Full-size PNG of a graphic, always in Daylight colours and without any watermark (StorageAndExport.renderPng). */
export function renderPng(graphic: Graphic, widthPx = 1600, style: PlayerIconStyle = 'TACTICAL_PAWN'): HTMLCanvasElement {
  const g = toG(graphic);
  const h = Math.max(200, Math.round(widthPx / aspectOf(g)));
  const cv = document.createElement('canvas');
  cv.width = widthPx; cv.height = h;
  new PitchRenderer(widthPx / 400).drawStatic(cv.getContext('2d')!, g, widthPx, h, false, widthPx / 400, style, false);
  return cv;
}
