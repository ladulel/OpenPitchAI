// Port of LineSnap.kt: angle snapping for every line tool while it is drawn. The pitch axes are the world axes
// (turning the pitch turns the items with it), so "straight relative to the pitch" is a multiple of 45 degrees in
// world space: along, across, or exactly diagonal. The end point swings about the start and keeps its distance, so a
// snapped line is never shorter than the coach dragged it. A drag more than LINES.SNAP_DEG away from every multiple is
// left exactly as drawn, so a deliberate diagonal at 30 or 60 degrees is never pulled.
import { LINES } from './tokens';

export interface SnapResult {
  x: number; y: number;
  /** The guide's direction in 0 until 180 (0 = across the screen, 90 = up and down). */
  axisDeg: number;
}

/** The snapped end for a drag from (sx, sy) to (ex, ey), or null when it is not within [withinDeg] of a multiple of [stepDeg]. */
export function snapLine(sx: number, sy: number, ex: number, ey: number, withinDeg = LINES.SNAP_DEG, stepDeg = LINES.SNAP_STEP_DEG): SnapResult | null {
  const dx = ex - sx, dy = ey - sy;
  const len = Math.hypot(dx, dy);
  if (len < 0.001) return null;
  const angle = (Math.atan2(dy, dx) * 180) / Math.PI;
  const k = Math.round(angle / stepDeg);
  const target = k * stepDeg;
  if (Math.abs(angle - target) > withinDeg) return null;
  const rad = (target * Math.PI) / 180;
  // Exact zeros on the axes, so a snapped horizontal line has the very same y at both ends.
  const c = Math.abs(target % 180) === 90 ? 0 : Math.cos(rad);
  const s = target % 180 === 0 ? 0 : Math.sin(rad);
  const axis = (((target % 180) + 180) % 180);
  return { x: sx + c * len, y: sy + s * len, axisDeg: axis };
}
