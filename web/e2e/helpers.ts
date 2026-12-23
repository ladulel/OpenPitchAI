import { expect, type Browser, type BrowserContext, type Page } from '@playwright/test';
import { resolve } from 'node:path';

export const RELAY = 'http://127.0.0.1:8788';
/** The relay in poll mode (PUSH_MODE=poll), for e2e/poll.spec.ts. */
export const POLL_RELAY = 'http://127.0.0.1:8790';
export const EXAMPLES = resolve(import.meta.dirname, '../../schema/examples');

/** A fresh device: its own storage, pointed at the e2e relay. */
type Opts = Parameters<Browser['newContext']>[0];
/** Context options from a project's `use` (drops runner-only keys). */
export const ctxOpts = (use: Record<string, unknown>): Opts => {
  const { defaultBrowserType, baseURL, trace, ...rest } = use as Record<string, unknown>;
  void defaultBrowserType; void trace;
  return { ...rest, baseURL: baseURL as string } as Opts;
};
/**
 * [fresh] = a truly fresh browser profile: the three welcome cards show. Every other test marks them as seen first,
 * the way a returning user would have, so the cards never sit over the screen under test.
 */
export async function device(browser: Browser, opts: Opts = {}, fresh = false, relayUrl = RELAY): Promise<{ ctx: BrowserContext; page: Page }> {
  const ctx = await browser.newContext({ baseURL: 'http://localhost:4173', ...opts });
  await ctx.addInitScript(([relay, seen]) => {
    localStorage.setItem('openpitchai.relay', relay as string);
    if (seen) {
      const p = JSON.parse(localStorage.getItem('openpitchai.prefs') || '{}');
      p.welcomeSeen = true;
      localStorage.setItem('openpitchai.prefs', JSON.stringify(p));
    }
  }, [relayUrl, !fresh]);
  const page = await ctx.newPage();
  page.on('pageerror', (e) => console.error('[pageerror]', e.message));
  await page.goto('/');
  await expect(page.getByRole('button', { name: 'New exercise' })).toBeVisible();
  return { ctx, page };
}

/** Imports one example file; the app opens it (exercise or session), which this waits for. */
export async function importExample(page: Page, name = 'passing-ladder-10x30.openpitchai') {
  await page.setInputFiles('input[type=file]', resolve(EXAMPLES, name));
  await page.waitForURL(/#\/(e|s)\//);
}

export async function createTeam(page: Page, team: string, me: string) {
  await page.getByRole('button', { name: 'Create team' }).click();
  await page.getByLabel('Team name').fill(team);
  await page.getByLabel('Your name, as team mates see it').fill(me);
  await page.locator('form').getByRole('button', { name: 'Create team' }).click();
  await expect(page.locator('.qr-card[data-link]')).toBeVisible();
  return (await page.locator('.qr-card[data-link]').getAttribute('data-link'))!;
}

export async function joinByLink(page: Page, link: string, me: string, query = '') {
  const u = new URL(link);
  await page.goto('/join' + query + u.hash);
  await page.getByLabel('Your name, as team mates see it').fill(me);
  await page.locator('#join-confirm').click();
}

export const teamTab = (page: Page, name: RegExp | string) => page.getByRole('tab', { name });

/** Everything in the personal library (IndexedDB), as stored. */
export const libraryRecords = (page: Page) => page.evaluate(() => new Promise<any[]>((res, rej) => {
  const open = indexedDB.open('openpitchai');
  open.onerror = () => rej(open.error);
  open.onsuccess = () => {
    const db = open.result;
    const all = db.transaction('library', 'readonly').objectStore('library').getAll();
    all.onerror = () => rej(all.error);
    all.onsuccess = () => { db.close(); res(all.result); };
  };
}));

/** Drags on the board with the pointer (a mouse in Chromium, the emulated pointer in iPhone WebKit). */
export async function dragOnBoard(page: Page, from: [number, number], to: [number, number], hold = false) {
  const box = (await page.locator('canvas.board').boundingBox())!;
  const at = ([fx, fy]: [number, number]) => [box.x + fx * box.width, box.y + fy * box.height] as const;
  const [x0, y0] = at(from), [x1, y1] = at(to);
  await page.mouse.move(x0, y0);
  await page.mouse.down();
  await page.mouse.move((x0 + x1) / 2, (y0 + y1) / 2, { steps: 4 });
  await page.mouse.move(x1, y1, { steps: 4 });
  if (!hold) await page.mouse.up();
}
