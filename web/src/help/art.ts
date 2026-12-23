// Pictures for the guide: real pitch art drawn with the web's own renderer from small generated drills (HelpArt.kt).
import { blankG } from '../model/blank';
import { tidy } from '../model/tidy';
import { PitchLayout, ViewTransform } from '../model/pitch';
import type { G } from '../model/types';
import { buildOut, focusOf, ladder, messy, rondo, smallSided, withBoundary } from './drills';

export const HELP_ART_KEYS = ['start', 'drawing', 'editing', 'pitch', 'tidy', 'session', 'teams', 'cocoach', 'share', 'night'] as const;

export function helpGraphic(key: string): G {
  switch (key) {
    case 'start': return rondo(4, 2, 12);
    case 'drawing': return withBoundary(rondo(5, 2, 15));
    case 'editing': return smallSided(5, 40, 30);
    case 'pitch': return blankG('FULL_11V11', true);
    case 'tidy': return tidy(messy()).graphic;
    case 'session': return rondo(6, 3, 20);
    case 'teams': return buildOut();
    case 'cocoach': return rondo(5, 2, 15);
    case 'share': return ladder();
    case 'night': return rondo(4, 2, 12);
    default: return blankG('HALF_PITCH', false);
  }
}

/** A camera that frames the drill (with a little room round it) instead of the whole pitch, so small drills read. */
export function helpCamera(g: G, w: number, h: number): ViewTransform {
  const layout = PitchLayout.of(g);
  const f = focusOf(g);
  if (!f) return ViewTransform.build(layout, w, h, 1, 500, 500);
  const bw = Math.max(f.maxX - f.minX, 90), bh = Math.max(f.maxY - f.minY, 90);
  const wanted = Math.min(w / (bw * 1.6), h / (bh * 1.6));
  const zoom = Math.min(3, Math.max(1, wanted / ViewTransform.fitScale(layout, w, h)));
  return ViewTransform.build(layout, w, h, zoom, f.cx, f.cy);
}
