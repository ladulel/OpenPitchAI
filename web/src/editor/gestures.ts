// Port of CanvasGestures.kt to Pointer Events (mouse, touch, pen; desktop and iOS Safari).
// One state machine arbitrates tap / double-tap / long-press / drag / two-finger pinch-pan-twist.
import { hitTest, type Hit } from '../model/pitch';
import * as Ops from '../model/ops';
import { snapLine, type SnapResult } from '../model/linesnap';
import type { EditorController } from './controller';

export interface GestureHooks {
  onRequestLabel(wx: number, wy: number): void;
  onDeleted(count: number): void;
  onTouch(): void;
  onContextMenu?(): void;
}

type Mode = 'PENDING' | 'DRAG_ITEMS' | 'DRAG_LINE_HANDLE' | 'DRAG_ZONE_CORNER' | 'DRAW_LINE' | 'DRAW_ZONE' | 'LASSO' | 'PLACE_DRAG' | 'CONE_BOX' | 'ERASE' | 'TRANSFORM' | 'PAN' | 'SPENT';

const LONG_PRESS_MS = 300;
const DOUBLE_TAP_MS = 300;
const TWIST_DEAD_ZONE = 12, TWIST_MAX_SCALE = 0.2, SETTLE_STEP = 45, SETTLE_WITHIN = 2;

export const twistAngle = (deg: number) => {
  const step = Math.round(deg / SETTLE_STEP) * SETTLE_STEP;
  return Math.abs(deg - step) <= SETTLE_WITHIN ? step : deg;
};

const clamp01k = (v: number) => Math.min(1000, Math.max(0, v));

export function attachGestures(el: HTMLElement, ctrl: EditorController, hooks: GestureHooks): () => void {
  const pointers = new Map<number, { x: number; y: number }>();
  const memory = { time: 0, x: 0, y: 0 };
  let spaceDown = false;

  // Gesture state.
  let mode: Mode = 'SPENT';
  let active = false;
  let pointerId = -1;
  let pointerType = 'mouse';
  let startX = 0, startY = 0, startWx = 0, startWy = 0, lift = 0, slop = 4;
  let tr = ctrl.transform();
  let sizing = ctrl.sizing(tr);
  let dragIds = new Set<string>();
  let primaryId: string | null = null;
  let handleHit: Hit | null = null;
  let longTimer = 0;
  let shiftAtStart = false;
  // Pinch.
  let havePrev = false, prevCx = 0, prevCy = 0, prevSpan = 0, prevAng = 0, rotAccum = 0, zoomAccum = 0, panAccum = 0;
  let lock: 'NONE' | 'VIEW' | 'ROTATE' = 'NONE';
  let panLast = { x: 0, y: 0 };

  const local = (e: PointerEvent | WheelEvent | MouseEvent) => {
    const r = el.getBoundingClientRect();
    return { x: e.clientX - r.left, y: e.clientY - r.top };
  };
  const outside = (p: { x: number; y: number }) => {
    const t = ctrl.trash;
    return p.x < 0 || p.y < 0 || p.x > ctrl.viewW || p.y > ctrl.viewH || (!!t && p.x >= t.l && p.x <= t.r && p.y >= t.t && p.y <= t.b);
  };
  const hit = (x: number, y: number, strict = false, locked = false, sel = ctrl.selection) => hitTest(ctrl.graphic, sel, sizing, x, y, strict, locked);
  const clearLong = () => { if (longTimer) { clearTimeout(longTimer); longTimer = 0; } };

  function cancelCurrent() {
    if (mode === 'DRAG_ITEMS' || mode === 'DRAG_LINE_HANDLE' || mode === 'DRAG_ZONE_CORNER' || (mode === 'TRANSFORM' && lock === 'ROTATE')) ctrl.cancelGesture();
    ctrl.resetTransients();
    ctrl.dragging = false;
  }

  // Angle snap for every line tool (see snapLine). Never when either end is on a player or piece of kit: a pass has to
  // land on its team-mate and a gate line on its cones, so a deliberate aim always wins.
  let lineSnapped = false;
  function lineEnd(wx: number, wy: number): SnapResult | null {
    const g = ctrl.graphic;
    const reach = (sizing.playerR(1) + 8 * ctrl.density) / tr.k;
    const onSomething = (x: number, y: number) =>
      Ops.nearestPlayer(g, x, y, reach) != null || g.equipment.some((e) => Math.hypot(e.x - x, e.y - y) <= reach);
    if (onSomething(startWx, startWy) || onSomething(wx, wy)) return null;
    return snapLine(startWx, startWy, wx, wy);
  }

  function beginDrag() {
    lineSnapped = false;
    const g = ctrl.graphic;
    const tool = ctrl.tool;
    if (tool.t === 'eraser') { mode = 'ERASE'; return; }
    const h = hit(startX, startY);
    const chain = tool.t === 'line' && h?.t === 'lineHandle' && h.handle !== 'CONTROL';
    if (h?.t === 'lineHandle' && !chain) { handleHit = h; ctrl.beginGesture(); ctrl.dragging = true; mode = 'DRAG_LINE_HANDLE'; return; }
    if (h?.t === 'zoneCorner') { handleHit = h; ctrl.beginGesture(); ctrl.dragging = true; mode = 'DRAG_ZONE_CORNER'; return; }
    if (tool.t === 'line') { mode = 'DRAW_LINE'; return; }
    if (tool.t === 'zone') { mode = 'DRAW_ZONE'; return; }
    if (h?.t === 'item') {
      if (!ctrl.selection.has(h.id)) ctrl.select(ctrl.multiSelect || shiftAtStart ? new Set([...ctrl.selection, h.id]) : new Set([h.id]));
      dragIds = Ops.expandUnits(g, ctrl.selection);
      primaryId = h.id;
      ctrl.beginGesture(); ctrl.dragging = true; mode = 'DRAG_ITEMS';
      return;
    }
    if (tool.t === 'select') mode = 'LASSO';
    else if (tool.t === 'equipment') mode = tool.type === 'CONE' ? 'CONE_BOX' : 'PLACE_DRAG';
    else if (tool.t === 'player') mode = 'PLACE_DRAG';
    else mode = 'SPENT';
  }

  function updateDrag(p: { x: number; y: number }) {
    const wx = tr.wx(p.x), wy = tr.wy(p.y);
    const tool = ctrl.tool;
    switch (mode) {
      case 'DRAG_ITEMS': {
        const g = Ops.move(ctrl.gestureBase(), dragIds, (p.x - startX) / tr.k, (p.y - startY) / tr.k - lift);
        ctrl.dropPoint = primaryId ? Ops.anchorOf(g, primaryId) : null;
        const out = outside(p);

        ctrl.overDelete = out;
        ctrl.snapTarget = null;
        const ball = g.equipment.find((e) => dragIds.has(e.id) && Ops.isBall(e));
        if (ball && dragIds.size === 1) {
          const r = (sizing.playerR(1) + sizing.ballR(1) + 8 * ctrl.density) / tr.k;
          ctrl.snapTarget = Ops.nearestPlayer(g, ball.x, ball.y, r)?.id ?? null;
        }
        ctrl.preview(g);
        break;
      }
      case 'DRAG_LINE_HANDLE':
        if (handleHit?.t === 'lineHandle') {
          ctrl.dropPoint = { x: clamp01k(wx), y: clamp01k(wy - lift) };
          ctrl.preview(Ops.moveLineHandle(ctrl.gestureBase(), handleHit.lineId, handleHit.handle, wx, wy - lift));
        }
        break;
      case 'DRAG_ZONE_CORNER':
        if (handleHit?.t === 'zoneCorner') {
          ctrl.dropPoint = { x: clamp01k(wx), y: clamp01k(wy - lift) };
          ctrl.preview(Ops.resizeZone(ctrl.gestureBase(), handleHit.zoneId, handleHit.corner, wx, wy - lift));
        }
        break;
      case 'DRAW_LINE':
        if (tool.t === 'line') {
          const snap = lineEnd(wx, wy);
          // A light tick on touch screens when the snap engages.
          if (snap && !lineSnapped && pointerType !== 'mouse') navigator.vibrate?.(8);
          lineSnapped = snap != null;
          ctrl.linePreview = {
            style: tool.style, sx: startWx, sy: startWy, ex: snap?.x ?? wx, ey: snap?.y ?? wy, colorHex: ctrl.lineColorFor(tool.style, !!tool.plain),
            plain: !!tool.plain, snapped: snap != null,
          };
        }
        ctrl.changed();
        break;
      case 'DRAW_ZONE':
        if (tool.t === 'zone') ctrl.zonePreview = { shape: tool.shape, x0: startWx, y0: startWy, x1: wx, y1: wy };
        ctrl.changed();
        break;
      case 'CONE_BOX':
        ctrl.coneBox = { x0: startWx, y0: startWy, x1: wx, y1: wy, colorHex: ctrl.equipColorFor('CONE') };
        ctrl.changed();
        break;
      case 'LASSO':
        ctrl.lasso = { minX: Math.min(startWx, wx), minY: Math.min(startWy, wy), maxX: Math.max(startWx, wx), maxY: Math.max(startWy, wy), cx: 0, cy: 0 };
        ctrl.changed();
        break;
      case 'PLACE_DRAG': {
        const gx = wx, gy = wy - lift;
        if (tool.t === 'equipment') ctrl.ghost = { kind: 'equipment', type: tool.type, x: gx, y: gy, colorHex: ctrl.equipColorFor(tool.type), rotation: ctrl.placementRotation(tool.type, gx, gy) };
        else if (tool.t === 'player') ctrl.ghost = { kind: 'player', team: tool.team, x: gx, y: gy };
        ctrl.dropPoint = { x: clamp01k(gx), y: clamp01k(gy) };
        ctrl.overDelete = outside(p);
        ctrl.changed();
        break;
      }
      case 'ERASE': {
        const h = hitTest(ctrl.graphic, new Set(), sizing, p.x, p.y, false, true);
        if (h?.t === 'item' && !ctrl.eraseMarks.has(h.id)) { ctrl.eraseMarks = new Set([...ctrl.eraseMarks, h.id]); ctrl.changed(); }
        break;
      }
      case 'PAN': {
        ctrl.panBy(p.x - panLast.x, p.y - panLast.y);
        panLast = p;
        break;
      }
      default:
    }
  }

  function finishDrag(p: { x: number; y: number }) {
    const wx = tr.wx(p.x), wy = tr.wy(p.y);
    const tool = ctrl.tool;
    const dp = ctrl.density;
    switch (mode) {
      case 'DRAG_ITEMS':
        if (outside(p)) { ctrl.cancelGesture(); ctrl.deleteIds(dragIds); hooks.onDeleted(dragIds.size); }
        else {
          let g = ctrl.graphic;
          g.equipment.filter((e) => dragIds.has(e.id) && Ops.isBall(e)).forEach((e) => { g = ctrl.settleBall(g, e.id); });
          ctrl.preview(g); ctrl.endGesture();
        }
        break;
      case 'DRAG_LINE_HANDLE': case 'DRAG_ZONE_CORNER': ctrl.endGesture(); break;
      case 'ERASE': { const n = ctrl.eraseMarks.size; ctrl.commitErase(); if (n) hooks.onDeleted(n); break; }
      case 'DRAW_LINE':
        if (tool.t === 'line' && Math.hypot(p.x - startX, p.y - startY) > 20 * dp) {
          const end = lineEnd(wx, wy);
          ctrl.addLine(tool.style, startWx, startWy, end?.x ?? wx, end?.y ?? wy, !!tool.plain);
        }
        break;
      case 'DRAW_ZONE':
        if (tool.t === 'zone' && Math.abs(p.x - startX) > 16 * dp && Math.abs(p.y - startY) > 16 * dp) ctrl.addZone(tool.shape, startWx, startWy, wx, wy);
        break;
      case 'CONE_BOX':
        if (Math.abs(p.x - startX) > 20 * dp || Math.abs(p.y - startY) > 20 * dp) {
          if (Math.abs(p.x - startX) < 12 * dp || Math.abs(p.y - startY) < 12 * dp) { ctrl.placeAt(tool, startWx, startWy); ctrl.placeAt(tool, wx, wy); }
          else ctrl.addConeBox(startWx, startWy, wx, wy);
        }
        break;
      case 'LASSO': {
        const ids = Ops.lassoSelect(ctrl.graphic, startWx, startWy, wx, wy);
        ctrl.select(ctrl.multiSelect || shiftAtStart ? new Set([...ctrl.selection, ...ids]) : ids);
        break;
      }
      case 'PLACE_DRAG': if (!outside(p)) ctrl.placeAt(tool, wx, wy - lift); break;
      default:
    }
  }

  function handleTap(p: { x: number; y: number }, time: number, modifier: boolean) {
    const g = ctrl.graphic;
    const double = memory.time !== 0 && time - memory.time <= DOUBLE_TAP_MS && Math.hypot(p.x - memory.x, p.y - memory.y) < slop * 4;
    memory.time = double ? 0 : time; memory.x = p.x; memory.y = p.y;
    const wx = tr.wx(p.x), wy = tr.wy(p.y);
    const tool = ctrl.tool;
    switch (tool.t) {
      case 'eraser': {
        const h = hitTest(g, new Set(), sizing, p.x, p.y, false, true);
        if (h?.t === 'item') { ctrl.deleteIds(new Set([h.id])); hooks.onDeleted(1); }
        break;
      }
      case 'select': {
        const h = hit(p.x, p.y, false, true);
        if (double) {
          if (h?.t === 'item' && h.kind === 'ZONE') { ctrl.select(new Set([h.id])); ctrl.toggleLock(); }
          else if (h?.t === 'item' && h.kind === 'LINE') { ctrl.select(new Set([h.id])); ctrl.cycleLineStyle(); }
          else if (h?.t === 'lineHandle') { ctrl.select(new Set([h.lineId])); ctrl.cycleLineStyle(); }
          else if (!h) ctrl.resetCamera();
        } else if (h?.t === 'item') {
          if (ctrl.multiSelect || modifier) ctrl.toggleInSelection(h.id); else ctrl.select(new Set([h.id]));
        } else if (!h) { ctrl.clearSelection(); ctrl.emptyTaps++; ctrl.changed(); }
        break;
      }
      case 'player': case 'equipment': {
        const h = hit(p.x, p.y, true);
        if (h?.t === 'item' && h.kind !== 'ZONE' && h.kind !== 'LINE') ctrl.select(new Set([h.id]));
        else { ctrl.clearSelection(); ctrl.placeAt(tool, wx, wy); }
        break;
      }
      case 'line': case 'zone': {
        const h = hit(p.x, p.y, true);
        if (h?.t === 'item') ctrl.select(new Set([h.id])); else ctrl.clearSelection();
        break;
      }
      case 'label': {
        const h = hit(p.x, p.y, true);
        if (h?.t === 'item' && h.kind === 'LABEL') ctrl.select(new Set([h.id])); else hooks.onRequestLabel(wx, wy);
        break;
      }
    }
  }

  function longPress(x: number, y: number) {
    if (ctrl.tool.t === 'eraser') return;
    const h = hit(x, y);
    if (h?.t === 'item') ctrl.toggleInSelection(h.id);
    else if (!h) { ctrl.radial = { screenX: x, screenY: y, worldX: tr.wx(x), worldY: tr.wy(y) }; ctrl.changed(); }
  }

  function startGesture(e: PointerEvent, p: { x: number; y: number }) {
    hooks.onTouch();
    if (ctrl.radial) { ctrl.radial = null; ctrl.changed(); mode = 'SPENT'; active = true; pointerId = e.pointerId; return; }
    tr = ctrl.transform();
    sizing = ctrl.sizing(tr);
    startX = p.x; startY = p.y;
    startWx = tr.wx(p.x); startWy = tr.wy(p.y);
    pointerType = e.pointerType;
    // Finger offset: dragged items ride above the fingertip (touch only; a mouse or pen is precise).
    lift = pointerType === 'touch' ? (26 * ctrl.density) / tr.k : 0;
    slop = pointerType === 'touch' ? 8 : pointerType === 'pen' ? 4 : 3;
    pointerId = e.pointerId;
    shiftAtStart = e.shiftKey || e.ctrlKey || e.metaKey;
    mode = 'PENDING';
    active = true;
    dragIds = new Set(); primaryId = null; handleHit = null;
    lock = 'NONE'; havePrev = false; rotAccum = 0; zoomAccum = 0; panAccum = 0;
    if (e.button === 1 || (spaceDown && pointerType === 'mouse')) { mode = 'PAN'; panLast = p; return; }
    if (pointerType !== 'mouse') {
      longTimer = window.setTimeout(() => {
        longTimer = 0;
        if (mode === 'PENDING') { mode = 'SPENT'; longPress(startX, startY); }
      }, LONG_PRESS_MS);
    }
  }

  function endGesture() {
    clearLong();
    active = false;
    ctrl.resetTransients();
    ctrl.dragging = false;
    mode = 'SPENT';
  }

  const onDown = (e: PointerEvent) => {
    if (e.button === 2) return; // context menu handles it
    const p = local(e);
    pointers.set(e.pointerId, p);
    try { el.setPointerCapture(e.pointerId); } catch { /* not capturable */ }
    e.preventDefault();
    if (!active) { startGesture(e, p); return; }
    if (pointers.size >= 2 && mode !== 'TRANSFORM' && mode !== 'PAN') {
      clearLong();
      cancelCurrent();
      mode = 'TRANSFORM';
      havePrev = false;
    }
  };

  const onMove = (e: PointerEvent) => {
    if (!pointers.has(e.pointerId)) {
      // Hover: nothing to do but keep the cursor right.
      return;
    }
    const p = local(e);
    pointers.set(e.pointerId, p);
    if (!active) return;
    e.preventDefault();
    if (mode === 'TRANSFORM') {
      if (pointers.size < 2) { havePrev = false; return; }
      const [a, b] = [...pointers.values()];
      const cx = (a.x + b.x) / 2, cy = (a.y + b.y) / 2;
      const span = Math.max(Math.hypot(b.x - a.x, b.y - a.y), 1);
      const ang = (Math.atan2(b.y - a.y, b.x - a.x) * 180) / Math.PI;
      if (!havePrev) { prevCx = cx; prevCy = cy; prevSpan = span; prevAng = ang; havePrev = true; return; }
      let dAng = ang - prevAng;
      while (dAng > 180) dAng -= 360;
      while (dAng < -180) dAng += 360;
      rotAccum += dAng; zoomAccum += Math.log(span / prevSpan); panAccum += Math.hypot(cx - prevCx, cy - prevCy);
      if (lock === 'NONE') {
        if (Math.abs(rotAccum) > TWIST_DEAD_ZONE && ctrl.selection.size && Math.abs(zoomAccum) < TWIST_MAX_SCALE) {
          lock = 'ROTATE';
          dragIds = Ops.expandUnits(ctrl.graphic, ctrl.selection); ctrl.beginGesture(); ctrl.dragging = true;
        } else if (Math.abs(zoomAccum) > 0.05 || panAccum > slop * 1.5) lock = 'VIEW';
      }
      if (lock === 'ROTATE') ctrl.preview(Ops.rotate(ctrl.gestureBase(), dragIds, twistAngle(rotAccum)));
      else if (lock === 'VIEW') {
        const cur = ctrl.transform();
        const fitK = cur.k / cur.zoom;
        const worldX = cur.wx(prevCx), worldY = cur.wy(prevCy);
        const z = Math.min(4, Math.max(1, (cur.zoom * span) / prevSpan));
        const k = fitK * z;
        ctrl.setCamera(z, worldX - (cx - ctrl.viewW / 2) / k, worldY - (cy - ctrl.viewH / 2) / k);
      }
      prevCx = cx; prevCy = cy; prevSpan = span; prevAng = ang;
      return;
    }
    if (e.pointerId !== pointerId) return;
    if (mode === 'PENDING' && Math.hypot(p.x - startX, p.y - startY) > slop) { clearLong(); beginDrag(); }
    if (mode !== 'PENDING' && mode !== 'SPENT') updateDrag(p);
  };

  const onUp = (e: PointerEvent) => {
    if (!pointers.has(e.pointerId)) return;
    const p = local(e);
    pointers.delete(e.pointerId);
    try { el.releasePointerCapture(e.pointerId); } catch { /* ignore */ }
    if (!active) return;
    if (pointers.size > 0) {
      if (mode === 'TRANSFORM') havePrev = false;
      return;
    }
    clearLong();
    const cancelled = e.type === 'pointercancel';
    if (cancelled) cancelCurrent();
    else if (mode === 'PENDING') handleTap(p, e.timeStamp, e.shiftKey || e.ctrlKey || e.metaKey);
    else if (mode === 'TRANSFORM') { if (lock === 'ROTATE') ctrl.endGesture(); }
    else if (mode !== 'SPENT' && mode !== 'PAN') finishDrag(p);
    endGesture();
  };

  const onContext = (e: MouseEvent) => {
    e.preventDefault();
    hooks.onContextMenu?.();
    const p = local(e);
    tr = ctrl.transform(); sizing = ctrl.sizing(tr);
    if (ctrl.tool.t === 'eraser') return;
    const h = hit(p.x, p.y);
    if (h?.t === 'item') { if (!ctrl.selection.has(h.id)) ctrl.select(new Set([h.id])); }
    else if (!h) { ctrl.radial = { screenX: p.x, screenY: p.y, worldX: tr.wx(p.x), worldY: tr.wy(p.y) }; ctrl.changed(); }
  };

  const onWheel = (e: WheelEvent) => {
    e.preventDefault();
    const p = local(e);
    const trackpadPan = !e.ctrlKey && e.deltaMode === 0 && (Math.abs(e.deltaX) > 0.5 || !Number.isInteger(e.deltaY)) && ctrl.zoom > 1.001;
    if (trackpadPan) { ctrl.panBy(-e.deltaX, -e.deltaY); return; }
    const scale = e.deltaMode === 1 ? 40 : e.deltaMode === 2 ? 400 : 1;
    const dy = e.deltaY * scale;
    ctrl.zoomAt(Math.exp(-dy * (e.ctrlKey ? 0.01 : 0.0015)), p.x, p.y);
  };

  // iOS Safari fires its own pinch gesture events; stop them so the page never zooms over the canvas.
  const stopGesture = (e: Event) => e.preventDefault();
  const onKeyDown = (e: KeyboardEvent) => { if (e.code === 'Space' && !isTyping(e)) { spaceDown = true; el.style.cursor = 'grab'; } };
  const onKeyUp = (e: KeyboardEvent) => { if (e.code === 'Space') { spaceDown = false; el.style.cursor = ''; } };

  el.addEventListener('pointerdown', onDown);
  el.addEventListener('pointermove', onMove);
  el.addEventListener('pointerup', onUp);
  el.addEventListener('pointercancel', onUp);
  el.addEventListener('contextmenu', onContext);
  el.addEventListener('wheel', onWheel, { passive: false });
  el.addEventListener('gesturestart', stopGesture as EventListener);
  el.addEventListener('gesturechange', stopGesture as EventListener);
  el.addEventListener('touchmove', stopGesture, { passive: false });
  window.addEventListener('keydown', onKeyDown);
  window.addEventListener('keyup', onKeyUp);
  return () => {
    clearLong();
    el.removeEventListener('pointerdown', onDown);
    el.removeEventListener('pointermove', onMove);
    el.removeEventListener('pointerup', onUp);
    el.removeEventListener('pointercancel', onUp);
    el.removeEventListener('contextmenu', onContext);
    el.removeEventListener('wheel', onWheel);
    el.removeEventListener('gesturestart', stopGesture as EventListener);
    el.removeEventListener('gesturechange', stopGesture as EventListener);
    el.removeEventListener('touchmove', stopGesture);
    window.removeEventListener('keydown', onKeyDown);
    window.removeEventListener('keyup', onKeyUp);
  };
}

export const isTyping = (e: Event) => {
  const t = e.target as HTMLElement | null;
  return !!t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable);
};
