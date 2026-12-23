// Colour helpers: Android ints are written here as #RRGGBB / #AARRGGBB strings.

export interface RGB { r: number; g: number; b: number; a: number }

const cache = new Map<string, RGB>();

/** Parses #RGB, #RRGGBB or Android-style #AARRGGBB. */
export function parse(hex: string | undefined, fallback = '#FFFFFF'): RGB {
  const key = hex ?? fallback;
  const hit = cache.get(key);
  if (hit) return hit;
  let h = key.replace('#', '');
  let out: RGB;
  if (/^[0-9a-f]{3}$/i.test(h)) h = h.split('').map((c) => c + c).join('');
  if (/^[0-9a-f]{6}$/i.test(h)) out = { r: parseInt(h.slice(0, 2), 16), g: parseInt(h.slice(2, 4), 16), b: parseInt(h.slice(4, 6), 16), a: 1 };
  else if (/^[0-9a-f]{8}$/i.test(h)) out = { a: parseInt(h.slice(0, 2), 16) / 255, r: parseInt(h.slice(2, 4), 16), g: parseInt(h.slice(4, 6), 16), b: parseInt(h.slice(6, 8), 16) };
  else return key === fallback ? { r: 255, g: 255, b: 255, a: 1 } : parse(fallback);
  cache.set(key, out);
  return out;
}

export const css = (c: RGB, alpha = c.a) => `rgba(${c.r},${c.g},${c.b},${alpha})`;
export const withAlpha = (hex: string | undefined, alpha: number, fallback?: string) => css(parse(hex, fallback), alpha);
/** Android `#AARRGGBB` to CSS. */
export const argb = (hex: string) => css(parse(hex));
export const luma = (c: RGB) => 0.299 * c.r + 0.587 * c.g + 0.114 * c.b;
export const isLight = (c: RGB) => luma(c) > 160;
export const shade = (c: RGB, f: number): RGB => ({ r: Math.min(255, Math.max(0, Math.floor(c.r * f))), g: Math.min(255, Math.max(0, Math.floor(c.g * f))), b: Math.min(255, Math.max(0, Math.floor(c.b * f))), a: c.a });
export const mix = (a: RGB, b: RGB, t: number): RGB => ({
  r: Math.round(a.r + (b.r - a.r) * t), g: Math.round(a.g + (b.g - a.g) * t), b: Math.round(a.b + (b.b - a.b) * t), a: 1,
});
