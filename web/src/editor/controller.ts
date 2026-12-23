// Port of EditorController.kt: graphic, selection, tool, camera, undo/redo; observable for the UI.
import type { EquipmentType, G, Line, LineStyle, MeasurementUnit, PitchPreset, Team, ZoneShape } from '../model/types';
import * as Ops from '../model/ops';
import type { Bounds } from '../model/ops';
import { NO_INSETS, PitchLayout, Sizing, ViewTransform, type Insets, type Pt } from '../model/pitch';
import { GESTURES } from '../model/tokens';
import { tidy, tidyChanged, type TidyReport } from '../model/tidy';
import type { Interaction } from '../render/renderer';
import type { PlayerIconStyle } from '../render/art';
import { ghostDiff, type GhostDiff } from '../cocoach/ghostdiff';
import type { Outcome } from '../cocoach/engine';

export type Tool =
  | { t: 'select' }
  | { t: 'eraser' }
  | { t: 'player'; team: Team }
  | { t: 'equipment'; type: EquipmentType }
  /** [plain] = the "Line" tool: a straight line with no arrowhead (stored as SOLID_PASS or DASHED_RUN with hasArrow false). Only ever set to true. */
  | { t: 'line'; style: LineStyle; plain?: true }
  | { t: 'zone'; shape: ZoneShape }
  | { t: 'label' };

export const sameTool = (a: Tool, b: Tool) => JSON.stringify(a) === JSON.stringify(b);
export interface RadialMenu { screenX: number; screenY: number; worldX: number; worldY: number }

const MAX_HISTORY = 100;
const PLAIN_KEY = 'plain';
const colorKey = (l: Line) => (Ops.isPlain(l) ? PLAIN_KEY : l.style);
const AUTO_ORIENT_HYSTERESIS = 0.02;
const isEmpty = (g: G) => Ops.itemCount(g) === 0;
const sameG = (a: G, b: G) => a === b;

export class EditorController implements Interaction {
  graphic: G;
  selection = new Set<string>();
  tool: Tool;
  multiSelect = false;
  autoNumberLines = false;
  night = false;
  iconStyle: PlayerIconStyle = 'TACTICAL_PAWN';
  itemScale = 1;

  zoom = 1; centerX = 500; centerY = 500; viewW = 0; viewH = 0; density = 1;
  fitInsets: Insets = NO_INSETS;
  chromeInsets: Insets = NO_INSETS;

  dragging = false;
  overDelete = false;
  dropPoint: Pt | null = null;
  lasso: Bounds | null = null;
  linePreview: Interaction['linePreview'] = null;
  zonePreview: Interaction['zonePreview'] = null;
  ghost: Interaction['ghost'] = null;
  snapTarget: string | null = null;
  radial: RadialMenu | null = null;
  /** A Co-Coach suggestion being previewed. The drill itself is untouched until acceptDiff. */
  diff: GhostDiff | null = null;
  coneBox: Interaction['coneBox'] = null;
  eraseMarks = new Set<string>();
  emptyTaps = 0;
  placeTick = 0;
  /** Trash pill bounds in canvas px while visible (drag-off-to-delete target). */
  trash: { l: number; t: number; r: number; b: number } | null = null;

  autoOrient = false;
  orientationChosen = false;

  private undoStack: G[] = [];
  private redoStack: G[] = [];
  private base: G | null = null;
  /** Sticky line colours: one per style, plus one shared by the plain Line tool (key "plain"). */
  private lineColors = new Map<string, string>();
  private equipColors = new Map<EquipmentType, string>();
  private listeners = new Set<() => void>();
  private frame = 0;
  version = 0;

  constructor(initial: G, startTool: Tool = { t: 'select' }) {
    this.graphic = initial;
    this.tool = startTool;
  }

  // ---- observation ----
  subscribe(fn: () => void) { this.listeners.add(fn); return () => { this.listeners.delete(fn); }; }
  /** Schedules one notification per animation frame (cheap to call during drags). */
  changed() {
    this.version++;
    if (this.frame) return;
    const run = () => { this.frame = 0; this.listeners.forEach((l) => l()); };
    if (typeof requestAnimationFrame === 'function') this.frame = requestAnimationFrame(run); else run();
  }

  // ---- camera ----
  layout() { return PitchLayout.of(this.diff?.graphic ?? this.graphic); }
  transform() { return ViewTransform.build(this.layout(), this.viewW, this.viewH, this.zoom, this.centerX, this.centerY, this.fitInsets); }
  sizing(tr = this.transform()) { return new Sizing(tr, this.density, this.layout().upy, this.itemScale); }
  setViewport(w: number, h: number, density: number) {
    if (w === this.viewW && h === this.viewH && density === this.density) return;
    this.viewW = w; this.viewH = h; this.density = density;
    this.autoOrientNow();
    this.changed();
  }
  setCamera(zoom: number, cx: number, cy: number) {
    const tr = ViewTransform.build(this.layout(), this.viewW, this.viewH, zoom, cx, cy, this.fitInsets);
    this.zoom = tr.zoom; this.centerX = tr.cx; this.centerY = tr.cy;
    this.changed();
  }
  resetCamera() { this.setCamera(1, 500, 500); }
  /** Zooms by [factor] keeping the world point under screen (sx, sy) fixed. */
  zoomAt(factor: number, sx: number, sy: number) {
    const cur = this.transform();
    const fitK = cur.k / cur.zoom;
    const wx = cur.wx(sx), wy = cur.wy(sy);
    const z = Math.min(4, Math.max(1, cur.zoom * factor));
    const k = fitK * z;
    this.setCamera(z, wx - (sx - this.viewW / 2) / k, wy - (sy - this.viewH / 2) / k);
  }
  panBy(dxPx: number, dyPx: number) {
    const tr = this.transform();
    if (tr.zoom <= 1.001) return;
    this.setCamera(this.zoom, tr.cx - dxPx / tr.k, tr.cy - dyPx / tr.k);
  }

  // ---- selection ----
  select(ids: Set<string>) { this.selection = new Set(ids); this.changed(); }
  clearSelection() { if (this.selection.size) { this.selection = new Set(); this.changed(); } }
  toggleInSelection(id: string) {
    const s = new Set(this.selection);
    if (s.has(id)) s.delete(id); else s.add(id);
    this.select(s);
  }
  selectAll() { this.select(new Set([...this.graphic.players, ...this.graphic.equipment, ...this.graphic.lines, ...this.graphic.labels, ...this.graphic.zones.filter((z) => !z.isLocked)].map((x) => x.id))); }

  // ---- history ----
  get canUndo() { return this.undoStack.length > 0; }
  get canRedo() { return this.redoStack.length > 0; }
  private pushUndo(g: G) {
    this.undoStack.push(g);
    while (this.undoStack.length > MAX_HISTORY) this.undoStack.shift();
    this.redoStack = [];
  }
  commit(next: G, selectAfter?: Set<string>) {
    this.diff = null; // a suggestion is about the drill as it was
    if (sameG(next, this.graphic)) { if (selectAfter) this.selection = new Set(selectAfter); this.changed(); return; }
    this.pushUndo(this.graphic);
    this.graphic = next;
    this.selection = Ops.existingIds(next, selectAfter ?? this.selection);
    this.changed();
  }
  undo() {
    const prev = this.undoStack.pop();
    if (!prev) return;
    this.diff = null;
    this.redoStack.push(this.graphic);
    this.graphic = prev;
    this.selection = Ops.existingIds(prev, this.selection);
    this.changed();
  }
  redo() {
    const next = this.redoStack.pop();
    if (!next) return;
    this.diff = null;
    this.undoStack.push(this.graphic);
    this.graphic = next;
    this.selection = Ops.existingIds(next, this.selection);
    this.changed();
  }

  // ---- gestures ----
  beginGesture() { this.base = this.graphic; }
  gestureBase() { return this.base ?? this.graphic; }
  preview(g: G) { this.graphic = g; this.changed(); }
  endGesture(selectAfter?: Set<string>) {
    const b = this.base;
    this.base = null;
    if (b && b !== this.graphic) this.pushUndo(b);
    this.selection = Ops.existingIds(this.graphic, selectAfter ?? this.selection);
    this.changed();
  }
  cancelGesture() { if (this.base) this.graphic = this.base; this.base = null; this.changed(); }
  resetTransients() {
    this.dragging = false; this.overDelete = false; this.dropPoint = null; this.lasso = null;
    this.linePreview = null; this.zonePreview = null; this.ghost = null; this.snapTarget = null; this.coneBox = null; this.eraseMarks = new Set();
    this.changed();
  }

  // ---- placement ----
  lineColorFor(s: LineStyle, plain = false) { return this.lineColors.get(plain ? PLAIN_KEY : s) ?? Ops.lineDefaultColorFor(s, plain); }
  equipColorFor(t: EquipmentType) { return this.equipColors.get(t); }
  setEquipColor(t: EquipmentType, hex: string) { this.equipColors.set(t, hex); this.changed(); }
  placementRotation(type: EquipmentType, wx: number, wy: number) {
    return type === 'GOAL_FULL' || type === 'GOAL_MINI' ? Ops.goalRotationFor(this.graphic.isHorizontalPitch, wx, wy) : 0;
  }
  placeAt(t: Tool, wx: number, wy: number): string | null {
    let g: G, id: string;
    if (t.t === 'player') [g, id] = Ops.addPlayer(this.graphic, t.team, wx, wy);
    else if (t.t === 'equipment') {
      [g, id] = Ops.addEquipment(this.graphic, t.type, wx, wy, this.equipColors.get(t.type), this.placementRotation(t.type, wx, wy));
      if (t.type === 'BALL') g = this.settleBall(g, id);
    } else return null;
    this.commit(g, new Set());
    this.placeTick++;
    return id;
  }
  addConeBox(x0: number, y0: number, x1: number, y1: number) {
    this.commit(Ops.addConeBox(this.graphic, x0, y0, x1, y1, this.equipColors.get('CONE'))[0], new Set());
    this.placeTick++;
  }
  commitErase() {
    const ids = this.eraseMarks;
    this.eraseMarks = new Set();
    if (ids.size) this.commit(Ops.del(this.graphic, ids), new Set());
  }
  placeLabel(wx: number, wy: number, text: string) { const [g, id] = Ops.addLabel(this.graphic, wx, wy, text); this.commit(g, new Set([id])); }
  addLine(style: LineStyle, sx: number, sy: number, ex: number, ey: number, plain = false) {
    const [g, id] = Ops.addLine(this.graphic, style, sx, sy, ex, ey, this.lineColorFor(style, plain), this.autoNumberLines, !plain);
    this.commit(g, new Set([id]));
  }
  addZone(shape: ZoneShape, x0: number, y0: number, x1: number, y1: number) {
    const [g, id] = Ops.addZone(this.graphic, shape, x0, y0, x1, y1, '#FFFFFF');
    this.commit(g, new Set([id]));
  }
  settleBall(g: G, ballId: string) {
    const s = this.sizing();
    const r = (s.playerR(1) + s.ballR(1) + 8 * this.density) / s.tr.k;
    return Ops.settleBall(g, ballId, r, (s.playerR(1) * 0.85) / s.tr.k, (s.playerR(1) * 0.6) / s.tr.k);
  }

  // ---- selection actions ----
  private only() { return this.selection.size === 1 ? [...this.selection][0] : null; }
  deleteSelection() { if (this.selection.size) this.commit(Ops.del(this.graphic, this.selection), new Set()); }
  deleteIds(ids: Set<string>) { this.commit(Ops.del(this.graphic, ids), new Set()); }
  duplicateSelection() { const [g, ids] = Ops.duplicate(this.graphic, this.selection); this.commit(g, ids); }
  rotateSelection(deg: number) { this.commit(Ops.rotate(this.graphic, this.selection, deg)); }
  scaleSelection(f: number) { this.commit(Ops.scale(this.graphic, this.selection, f)); }
  nudgeSelection(dx: number, dy: number) { this.commit(Ops.move(this.graphic, Ops.expandUnits(this.graphic, this.selection), dx, dy)); }
  recolorSelection(hex: string) {
    this.graphic.lines.filter((l) => this.selection.has(l.id)).forEach((l) => this.lineColors.set(colorKey(l), hex));
    this.graphic.equipment.filter((e) => this.selection.has(e.id)).forEach((e) => this.equipColors.set(e.type, hex));
    this.commit(Ops.setColor(this.graphic, this.selection, hex));
  }
  cycleLineStyle() { const id = this.only(); if (id) this.commit(Ops.cycleLineStyle(this.graphic, id)); }
  toggleArrow() { this.commit(Ops.toggleArrow(this.graphic, this.selection)); }
  toggleSequence() { this.commit(Ops.toggleSequence(this.graphic, this.selection)); }
  toggleLock() { this.commit(Ops.toggleLock(this.graphic, this.selection)); }
  zoneToFront() { const id = this.only(); if (id) this.commit(Ops.zoneToFront(this.graphic, id)); }
  zoneToBack() { const id = this.only(); if (id) this.commit(Ops.zoneToBack(this.graphic, id)); }
  linkSelection() { this.commit(Ops.linkUnit(this.graphic, this.selection)); }
  unlinkSelection() { this.commit(Ops.unlink(this.graphic, this.selection)); }
  toggleCoverShadow() { this.commit(Ops.togglePlayerFlag(this.graphic, this.selection, true)); }
  toggleGkArc() { this.commit(Ops.togglePlayerFlag(this.graphic, this.selection, false)); }
  setTeam(team: Team) { this.commit(Ops.setTeam(this.graphic, this.selection, team)); }
  setLabelText(id: string, text: string) { this.commit(Ops.setLabelText(this.graphic, id, text)); }
  setPlayerLabel(id: string, label: string) { this.commit(Ops.setPlayerLabel(this.graphic, id, label)); }
  setZoneShape(shape: ZoneShape) { this.commit(Ops.setZoneShape(this.graphic, this.selection, shape)); }
  setLineStyle(style: LineStyle) {
    this.graphic.lines.filter((l) => this.selection.has(l.id)).forEach((l) => this.lineColors.delete(colorKey(l)));
    this.commit(Ops.setLineStyle(this.graphic, this.selection, style));
  }
  /** The selection pill's style row: a plain Line / Dashed line (no arrowhead), or one of the arrow styles. */
  setLineKind(style: LineStyle, plain: boolean) {
    this.graphic.lines.filter((l) => this.selection.has(l.id)).forEach((l) => this.lineColors.delete(colorKey(l)));
    this.commit(Ops.setLineKind(this.graphic, this.selection, style, plain));
  }
  flipSelection() { this.commit(Ops.rotate(this.graphic, this.selection, 180)); }

  // ---- whole pitch ----
  clearPitch() { this.commit(Ops.clear(this.graphic), new Set()); }
  mirrorX() { this.commit(Ops.mirrorX(this.graphic)); }
  mirrorY() { this.commit(Ops.mirrorY(this.graphic)); }
  rotatePitch() { this.commit(Ops.togglePitchOrientation(this.graphic)); this.resetCamera(); }
  setHorizontal(h: boolean) { this.orientationChosen = true; this.autoOrient = false; if (this.graphic.isHorizontalPitch !== h) this.rotatePitch(); else this.changed(); }
  bestHorizontal(g = this.graphic) {
    if (this.viewW <= 0 || this.viewH <= 0) return g.isHorizontalPitch;
    const k = (h: boolean) => ViewTransform.build(PitchLayout.of({ ...g, isHorizontalPitch: h }), this.viewW, this.viewH, 1, 500, 500, this.fitInsets).k;
    const kh = k(true), kv = k(false), hy = 1 + AUTO_ORIENT_HYSTERESIS;
    return g.isHorizontalPitch ? kh * hy >= kv : kh > kv * hy;
  }
  autoOrientNow() {
    if (!this.autoOrient || !isEmpty(this.graphic) || this.viewW <= 0) return;
    const h = this.bestHorizontal();
    if (h !== this.graphic.isHorizontalPitch) { this.graphic = { ...this.graphic, isHorizontalPitch: h }; this.zoom = 1; this.centerX = 500; this.centerY = 500; }
  }
  /** Switches preset keeping real-world size (one undo step). Returns how many items now sit off the pitch. */
  setPreset(p: PitchPreset): number {
    if (p === this.graphic.pitch) return 0;
    let g = Ops.switchPreset(this.graphic, p);
    if (isEmpty(this.graphic) && this.autoOrient && this.viewW > 0) g = { ...g, isHorizontalPitch: this.bestHorizontal(g) };
    this.commit(g);
    this.resetCamera();
    return Ops.offPitchCount(g);
  }
  /** Scales the drill down into the pitch, keeping proportions (one undo step). */
  fitIntoPitch() { const g = Ops.fitIntoPitch(this.graphic); if (g !== this.graphic) this.commit(g); }
  /** Area gain of turning the pitch in the current view (see turnToFitGain). */
  turnGain(): number { return turnToFitGain(this.graphic, this.viewW, this.viewH, this.fitInsets); }
  /** "Turn to fit": rotate pitch and contents, as the coach's explicit orientation (one undo step). */
  turnToFit() { this.orientationChosen = true; this.autoOrient = false; this.rotatePitch(); }
  toggleChannels() { this.commit({ ...this.graphic, showVerticalChannels: !this.graphic.showVerticalChannels }); }
  toggleThirds() { this.commit({ ...this.graphic, showFieldThirds: !this.graphic.showFieldThirds }); }
  setUnit(u: MeasurementUnit) { if (u !== this.graphic.displayUnit) this.commit({ ...this.graphic, displayUnit: u }); }
  setKit(team: Team, hex: string) { this.commit(Ops.setKit(this.graphic, team, hex)); }
  tidy(): TidyReport { const r = tidy(this.graphic); if (tidyChanged(r)) this.commit(r.graphic); return r; }
  replaceGraphic(g: G) { this.commit(g, new Set()); this.resetCamera(); }

  // ---- Co-Coach suggestions ----
  /** Previews a suggestion over the pitch without touching the drill. */
  showDiff(outcome: Outcome & { graphic: G }) {
    this.resetTransients();
    this.radial = null;
    this.selection = new Set();
    this.diff = ghostDiff(this.graphic, outcome.graphic, outcome);
    this.resetCamera();
  }
  /** Applies the suggestion as one undo step and returns it. A few new players stay selected, ready to be moved. */
  acceptDiff(): GhostDiff | null {
    const d = this.diff;
    if (!d) return null;
    const fresh = d.graphic.players.filter((p) => d.added.has(p.id)).map((p) => p.id);
    this.commit(d.graphic, new Set(fresh.length <= 6 ? fresh : []));
    this.resetCamera();
    return d;
  }
  rejectDiff(): GhostDiff | null {
    const d = this.diff;
    this.diff = null;
    if (d) this.resetCamera();
    return d;
  }
}

/** TurnToFit.gain: on-screen pitch area in the other orientation divided by the current one (1 = no gain). */
export function turnToFitGain(g: G, viewW: number, viewH: number, insets: Insets = NO_INSETS): number {
  if (viewW <= 0 || viewH <= 0) return 1;
  const k = (h: boolean) => ViewTransform.build(PitchLayout.of({ ...g, isHorizontalPitch: h }), viewW, viewH, 1, 500, 500, insets).k;
  const now = k(g.isHorizontalPitch), other = k(!g.isHorizontalPitch);
  return now <= 0 ? 1 : (other / now) ** 2;
}
export const shouldOfferTurnToFit = (g: G, viewW: number, viewH: number, insets: Insets, dismissed: boolean, previewing = false) =>
  !isEmpty(g) && !dismissed && !previewing && turnToFitGain(g, viewW, viewH, insets) >= GESTURES.TURN_TO_FIT_MIN_AREA_GAIN;
