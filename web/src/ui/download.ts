// The Android app's download page, linked from the Start screen.
export const DOWNLOAD_PAGE = 'https://futurestarsjuba.org/openpitchai/';

/** config.js `downloadUrl`. Missing means the default page; empty (or anything that is not http(s)) hides the link. */
export function downloadUrl(cfg: unknown = (globalThis as { OPENPITCHAI_CONFIG?: unknown }).OPENPITCHAI_CONFIG): string {
  const raw = (cfg as { downloadUrl?: unknown } | undefined)?.downloadUrl;
  const v = raw === undefined || raw === null ? DOWNLOAD_PAGE : String(raw).trim();
  return /^https?:\/\/[^\s]+$/i.test(v) ? v : '';
}
