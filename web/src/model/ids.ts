/** Same shape as Kotlin newId(): prefix + 8 hex characters from a random UUID. */
export function newId(prefix = ''): string {
  const b = new Uint8Array(4);
  crypto.getRandomValues(b);
  return prefix + Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('');
}

/** ISO-8601 UTC with milliseconds (always 24 characters). */
export const isoNow = (ms = Date.now()) => new Date(ms).toISOString();

export const round2 = (v: number) => Math.round(v * 100) / 100;
