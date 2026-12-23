/**
 * Design tokens, read from docs/design-tokens.json at build time (Vite inlines the JSON). Item and line sizes are
 * never hardcoded in the web app: when the Android side retunes them in the JSON, a rebuild picks them up.
 */
import raw from '../../../docs/design-tokens.json';

// The JSON is the single source of truth; its exact shape evolves, so it is read loosely here.
const T = raw as any;

const num = (v: unknown, fallback: number) => (typeof v === 'number' && Number.isFinite(v) ? v : fallback);
const real = (key: string, yd: number, minDp: number) => ({
  yd: num(T.items?.realSize?.[key]?.yd, yd),
  minDp: num(T.items?.realSize?.[key]?.minDp, minDp),
});

export const TOKENS = T;

export const ITEM = {
  PLAYER_R: num(T.items?.playerR, 15),
  BALL_R: num(T.items?.ballR, 8),
  CONE_HALF: num(T.items?.coneHalf, 11),
  DISC_R: num(T.items?.discR, 7),
  SMALL_R: num(T.items?.smallR, 12),
  POLE_R: num(T.items?.poleR, 7),
  LABEL_TEXT: num(T.items?.labelText, 14),
  GOAL_FULL: real('GOAL_FULL', 8, 44),
  GOAL_MINI: real('GOAL_MINI', 3, 26),
  HURDLE: real('HURDLE', 2.5, 30),
  LADDER_W: real('LADDER_WIDTH', 2, 22),
  LADDER_L: real('LADDER_LENGTH', 8, 72),
  REBOUNDER: real('REBOUNDER', 3, 34),
  ICON_ZOOM_EXP: num(T.items?.iconZoomExp, 0.75),
  FIT_SHRINK_MIN: num(T.items?.fitShrinkMin, 0.8),
  PITCH_REF_PPY: num(T.items?.pitchRefPpy, 5),
  PITCH_SHRINK_MIN: num(T.items?.pitchShrinkMin, 0.75),
  /** Hit radius floor (dp): 24 = a 48dp target. Not affected by the Item size setting. */
  MIN_TOUCH: num(T.items?.minTouch, 24),
};

export const OUTLINE = {
  PLAYER_SHADOW: num(T.items?.outline?.playerShadow, 2.2),
  PLAYER_RIM: num(T.items?.outline?.playerRim, 1.5),
  SHADOW_OFFSET_Y: num(T.items?.outline?.shadowOffsetY, 1.2),
  BALL_SHADOW: num(T.items?.outline?.ballShadow, 2.6),
  BALL_WHITE_HALO: num(T.items?.outline?.ballWhiteHalo, 2.1),
  BALL_INK_RING: num(T.items?.outline?.ballInkRing, 1.1),
  LINE_UNDERSTROKE: num(T.items?.outline?.lineUnderstroke, 2.4),
};

const shot = T.lines?.styles?.SHOT ?? {};
const snake = T.lines?.styles?.SNAKED_DRIBBLE?.snake ?? {};
export const LINES = {
  WIDTH_FACTOR: num(T.lines?.widthFactor, 0.62),
  MIN_WIDTH: num(T.lines?.minWidth, 2),
  ARROW_MIN: num(T.lines?.arrow?.min, 10),
  ARROW_PER_WIDTH: num(T.lines?.arrow?.perWidth, 3.6),
  ARROW_MAX_CHORD: num(T.lines?.arrow?.maxChordShare, 0.45),
  ARROW_HALF_WIDTH: num(T.lines?.arrow?.halfWidth, 0.52),
  ARROW_NOTCH: num(T.lines?.arrow?.notch, 0.78),
  SNAKE_WAVELENGTH: num(snake.wavelength, 13),
  SNAKE_AMPLITUDE: num(snake.amplitude, 4),
  SNAKE_STEP: num(snake.step, 2.5),
  SHOT_GAP: num(shot.doubleRail?.gapShare, 0.34),
  SHOT_ARROW_MIN: num(shot.arrow?.min, 16),
  SHOT_ARROW_PER_WIDTH: num(shot.arrow?.perWidth, 3),
  SHOT_ARROW_MAX_CHORD: num(shot.arrow?.maxChordShare, 0.5),
  SEQ_BADGE_R: num(T.lines?.sequenceBadge?.radius, 9.5),
  /** The plain Line tool (lines.plain): no arrowhead, one sticky cyan colour, same stroke as a pass. */
  PLAIN_COLOR: String(T.lines?.plain?.defaultColor ?? '#22D3EE'),
  PLAIN_STROKE: num(T.lines?.plain?.strokeWidth, 4),
  /** Angle snapping while drawing any line (lines.snap): within SNAP_DEG of a multiple of SNAP_STEP_DEG. */
  SNAP_DEG: num(T.lines?.snap?.withinDeg, 4),
  SNAP_STEP_DEG: num(T.lines?.snap?.stepDeg, 45),
  SNAP_GUIDE_WIDTH: num(T.lines?.snap?.guide?.width, 1.4),
  SNAP_GUIDE_ALPHA: num(T.lines?.snap?.guide?.alpha, 0.6),
  SNAP_GUIDE_EXTEND: num(T.lines?.snap?.guide?.extendBeyondEnds, 48),
  SNAP_GUIDE_DASH: Array.isArray(T.lines?.snap?.guide?.dash) ? (T.lines.snap.guide.dash as number[]) : [4, 5],
};

const ov = T.pitch?.overlays ?? {};
export const MARKINGS = {
  OVERLAY_ALPHA: num(ov.alpha, 0x52),
  OVERLAY_WIDTH_FACTOR: num(ov.widthFactor, 0.55),
  OVERLAY_MIN_WIDTH: num(ov.minWidth, 1),
  OVERLAY_DASH: Array.isArray(ov.dash) ? (ov.dash as number[]) : [4, 6],
  BAND_CALM: num(ov.bandCalm, 0.35),
};

export const DENSITY = {
  REF_W: num(T.density?.referenceViewDp?.width, 360),
  REF_H: num(T.density?.referenceViewDp?.height, 400),
};

const gd = T.ghostDiff ?? {};
/** How a Co-Coach suggestion is drawn before it is accepted. */
export const GHOST_DIFF = {
  ADDED: String(gd.added ?? '#22C55E'),
  MOVED: String(gd.moved ?? '#F59E0B'),
  REMOVED: String(gd.removed ?? '#EF4444'),
  HALO_WIDTH: num(gd.haloWidth, 3),
  HALO_FILL_ALPHA: num(gd.haloFillAlpha, 64) / 255,
  REMOVED_ALPHA: num(gd.removedAlpha, 0.35),
  FROM_ALPHA: num(gd.fromAlpha, 0.3),
  TRAIL_DASH: Array.isArray(gd.trailDash) ? (gd.trailDash as number[]) : [6, 5],
};

export const PITCH_MARGIN = num(T.pitch?.marginWorld, 36);

// ---- Item size setting (Small / Medium / Large), display-only ----

export type ItemSize = 'SMALL' | 'MEDIUM' | 'LARGE';
export const ITEM_SIZES: ItemSize[] = ['SMALL', 'MEDIUM', 'LARGE'];
export const ITEM_SIZE_LABEL: Record<ItemSize, string> = { SMALL: 'Small', MEDIUM: 'Medium', LARGE: 'Large' };

/**
 * Multipliers come from the JSON when it defines them; several likely spellings are accepted
 * (e.g. items.sizeSetting = { SMALL: 0.8, MEDIUM: 1, LARGE: 1.25 }, or a list in that order).
 */
function readItemSizes(): { values: Record<ItemSize, number>; fromTokens: boolean } {
  const fallback = { SMALL: 0.8, MEDIUM: 1, LARGE: 1.25 };
  const candidates = [T.items?.sizeSetting, T.items?.itemSize, T.items?.sizes, T.items?.sizeMultipliers, T.itemSize, T.chrome?.itemSize];
  for (const c of candidates) {
    if (!c) continue;
    const src = (c.multipliers ?? c.values ?? c.options ?? c) as any;
    if (Array.isArray(src) && src.length >= 3) {
      const vals = src.map((x: any) => (typeof x === 'number' ? x : num(x?.multiplier ?? x?.scale ?? x?.value, NaN)));
      if (vals.slice(0, 3).every((v: number) => Number.isFinite(v))) return { values: { SMALL: vals[0], MEDIUM: vals[1], LARGE: vals[2] }, fromTokens: true };
    } else if (typeof src === 'object') {
      const pick = (k: string) => {
        const v = src[k] ?? src[k.toLowerCase()] ?? src[k[0] + k.slice(1).toLowerCase()];
        return typeof v === 'number' ? v : num(v?.multiplier ?? v?.scale ?? v?.value, NaN);
      };
      const vals = { SMALL: pick('SMALL'), MEDIUM: pick('MEDIUM'), LARGE: pick('LARGE') };
      if (Object.values(vals).every((v) => Number.isFinite(v))) return { values: vals, fromTokens: true };
    }
  }
  return { values: fallback, fromTokens: false };
}

const sizes = readItemSizes();
export const ITEM_SIZE_MULT = sizes.values;
/** False while docs/design-tokens.json does not define the multipliers yet (placeholders 0.8 / 1.0 / 1.25 in use). */
export const ITEM_SIZES_FROM_TOKENS = sizes.fromTokens;

/** Tactical pawn proportions (of playerR). Read from items.pawn when the JSON defines it; else the Kotlin values. */
const pawn = T.items?.pawn ?? {};
export const PAWN = {
  SHOULDER_W: num(pawn.shoulderW ?? pawn.shoulderWidth, 1.05),
  SHOULDER_H: num(pawn.shoulderH ?? pawn.shoulderHeight, 0.55),
  HEAD: num(pawn.head ?? pawn.headR, 0.86),
};

export const LINE_DASH = {
  DASHED_RUN: (T.lines?.styles?.DASHED_RUN?.dash as number[] | undefined) ?? [9, 6],
  TRANSITION_COUNTER: (T.lines?.styles?.TRANSITION_COUNTER?.dash as number[] | undefined) ?? [16, 5, 4, 5],
};

/** Default Item size from items.itemSize.default (Medium when absent). */
export const ITEM_SIZE_DEFAULT: ItemSize = (() => {
  const d = String((T.items?.itemSize?.default ?? 'medium')).toUpperCase();
  return (ITEM_SIZES as string[]).includes(d) ? (d as ItemSize) : 'MEDIUM';
})();

/** gestures.turnToFit and gestures.presetSwitch (Android DesignTokens.Gestures). */
export const GESTURES = {
  TURN_TO_FIT_MIN_AREA_GAIN: num((T as any).gestures?.turnToFit?.minAreaGain, 1.25),
  OFF_PITCH_SLACK_YD: num((T as any).gestures?.presetSwitch?.offPitchSlackYd, 0.5),
  FIT_INSET_YD: num((T as any).gestures?.presetSwitch?.fitInsetYd, 1),
};
