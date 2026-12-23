// "Support Future Stars": the footer link, the guide's About card, and the gentle note after an export. Always dismissible,
// never a dialog, shown at most once every 30 days and never in the first 3 days or in a sample.
import { expect, test, type Page } from '@playwright/test';
import { device as plainDevice, importExample } from './helpers';

const DONATE = 'https://futurestarsjuba.org/donate/';

/** The shipped config.js may hide the donate link (donateUrl: ''), so these tests serve one that shows it. */
const device: typeof plainDevice = async (browser, opts = {}, fresh, relay) => {
  const d = await plainDevice(browser, { ...opts, serviceWorkers: 'block' }, fresh, relay);
  await d.ctx.route('**/config.js', (r) => r.fulfill({ contentType: 'text/javascript', body: `window.OPENPITCHAI_CONFIG = { donateUrl: '${DONATE}' };` }));
  await d.page.reload();
  return d;
};
const DAY = 24 * 3600 * 1000;

/** Pretends this browser first opened the app [days] ago. */
async function usedFor(ctx: { addInitScript: (fn: (d: number) => void, arg: number) => Promise<void> }, days: number) {
  await ctx.addInitScript((d) => {
    const p = JSON.parse(localStorage.getItem('openpitchai.prefs') || '{}');
    p.firstUseAt = Date.now() - d * 86400000; localStorage.setItem("openpitchai.prefs", JSON.stringify(p));
  }, days);
}

async function exportFile(page: Page) {
  const dl = page.waitForEvent('download');
  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: /Export .openpitchai/ }).click();
  await dl;
}

test('an export shows the note once; Not now keeps it away (30 days), and it is a card, not a dialog', async ({ browser }) => {
  const { ctx, page } = await device(browser);
  await usedFor(ctx, 10);
  await page.reload();
  await importExample(page);
  await exportFile(page);
  const note = page.locator('#support-note');
  await expect(note).toBeVisible({ timeout: 5000 });
  await expect(note).toContainText('OpenPitchAI is free, made by Future Stars, a youth football charity in Juba. If it helps your team, consider supporting us.');
  await expect(page.getByRole('dialog')).toHaveCount(0); // never a modal
  // The editor stays usable underneath it.
  await expect(page.getByRole('button', { name: 'More options' })).toBeEnabled();
  const yes = page.locator('#support-yes');
  await expect(yes).toHaveText('Support');
  await expect(yes).toHaveAttribute('href', DONATE);
  await expect(yes).toHaveAttribute('target', '_blank');
  await expect(yes).toHaveAttribute('rel', /noopener/);
  await page.locator('#support-later').click();
  await expect(note).toHaveCount(0);
  // The next export, even after a reload, does not bring it back.
  await exportFile(page);
  await page.waitForTimeout(1500);
  await expect(note).toHaveCount(0);
  await page.reload();
  await exportFile(page);
  await page.waitForTimeout(1500);
  await expect(note).toHaveCount(0);
  const stored = await page.evaluate(() => JSON.parse(localStorage.getItem('openpitchai.prefs') || '{}'));
  expect(Date.now() - stored.supportNoteAt).toBeLessThan(DAY);
  expect(stored.supportNoteOff).toBeFalsy();
  await ctx.close();
});

test('"Don\'t show again" is remembered', async ({ browser }) => {
  const { ctx, page } = await device(browser);
  await usedFor(ctx, 40);
  await page.reload();
  await importExample(page);
  await exportFile(page);
  await expect(page.locator('#support-note')).toBeVisible({ timeout: 5000 });
  await page.locator('#support-never').click();
  await expect(page.locator('#support-note')).toHaveCount(0);
  expect((await page.evaluate(() => JSON.parse(localStorage.getItem('openpitchai.prefs') || '{}'))).supportNoteOff).toBe(true);
  await ctx.close();
});

test('never in the first 3 days of use', async ({ browser }) => {
  const { ctx, page } = await device(browser);
  await usedFor(ctx, 1);
  await page.reload();
  await importExample(page);
  await exportFile(page);
  await page.waitForTimeout(1800);
  await expect(page.locator('#support-note')).toHaveCount(0);
  await ctx.close();
});

test('never during Try it', async ({ browser }) => {
  const { ctx, page } = await device(browser);
  await usedFor(ctx, 10);
  await page.reload();
  await page.goto('/#/help/drawing');
  await page.getByRole('button', { name: 'Try it' }).click();
  await expect(page.locator('canvas.board')).toBeVisible();
  await exportFile(page);
  await page.waitForTimeout(1800);
  await expect(page.locator('#support-note')).toHaveCount(0);
  await ctx.close();
});

test('the Start screen entry and the guide\'s About card link to the charity @iphone', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, (({ defaultBrowserType, baseURL, trace, ...r }) => r)(info.project.use as Record<string, unknown>) as never);
  const link = page.locator('#support-link');
  await expect(link).toBeVisible();
  await expect(link).toHaveText('Support Future Stars');
  await expect(link).toHaveAttribute('href', DONATE);
  await expect(link).toHaveAttribute('target', '_blank');
  await expect(link).toHaveAttribute('rel', /noopener/);
  // It does not compete with the two big choices.
  await expect(page.getByRole('button', { name: /New session/ })).toBeVisible();
  await page.goto('/#/help');
  const about = page.locator('#about-openpitchai');
  await expect(about).toContainText('OpenPitchAI is free and open source, made by Future Stars, a youth football charity in Juba, South Sudan.');
  await expect(page.locator('#about-support-link')).toHaveAttribute('href', DONATE);
  await ctx.close();
});

test('an empty donateUrl hides every mention', async ({ browser }) => {
  const { ctx, page } = await device(browser);
  await usedFor(ctx, 10);
  await page.route('**/config.js', (r) => r.fulfill({ contentType: 'text/javascript', body: "window.OPENPITCHAI_CONFIG = { relayUrl: '', donateUrl: '' };" }));
  await page.reload();
  await expect(page.getByRole('button', { name: 'New exercise' })).toBeVisible();
  await expect(page.locator('#support-link')).toHaveCount(0);
  await page.goto('/#/help');
  await expect(page.getByRole('heading', { name: 'How to use' })).toBeVisible();
  await expect(page.locator('#about-openpitchai')).toHaveCount(0);
  await page.goto('/#/');
  await importExample(page);
  await exportFile(page);
  await page.waitForTimeout(1800);
  await expect(page.locator('#support-note')).toHaveCount(0);
  await ctx.close();
});
