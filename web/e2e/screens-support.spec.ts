// Documentation screenshots for "Support Future Stars" (opt-in: SHOTS=1 npx playwright test e2e/screens-support.spec.ts).
// Continues the numbering: docs/screenshots/web/<size>_<theme>_<NN>_<name>.png
import { expect, test, type Page } from '@playwright/test';
import { resolve } from 'node:path';
import { device, importExample } from './helpers';

test.skip(!process.env.SHOTS, 'set SHOTS=1 to regenerate the documentation screenshots');
test.setTimeout(120_000);

const OUT = resolve(import.meta.dirname, '../../docs/screenshots/web');
const SIZES = [[1440, 900], [390, 844]] as const;
const THEMES = ['daylight', 'night'] as const;
const shot = async (page: Page, name: string) => { await page.waitForTimeout(500); await page.screenshot({ path: resolve(OUT, `${name}.png`) }); };

for (const theme of THEMES) {
  for (const [w, h] of SIZES) {
    const phone = w < 600;
    test(`${w}x${h} ${theme}${phone ? ' @iphone' : ''}`, async ({ browser }, info) => {
      test.skip(phone !== info.project.name.includes('iphone'), 'phones run in WebKit, desktops in Chromium');
      const tag = `${w}x${h}_${theme}`;
      const night = theme === 'night';
      const opts = phone ? { viewport: { width: w, height: h }, deviceScaleFactor: 3, isMobile: true, hasTouch: true,
        userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1' }
        : { viewport: { width: w, height: h } };
      const { ctx, page } = await device(browser, opts);
      await ctx.addInitScript(([n]) => {
        const p = JSON.parse(localStorage.getItem('openpitchai.prefs') || '{}');
        p.night = n; p.firstUseAt = Date.now() - 10 * 86400000;
        localStorage.setItem('openpitchai.prefs', JSON.stringify(p));
      }, [night]);
      await page.reload();
      await importExample(page);
      await page.goto('/#/');
      await expect(page.locator('#support-link')).toBeVisible();
      await page.locator('#support-link').scrollIntoViewIfNeeded();
      await shot(page, `${tag}_24_support_start`);
      await page.goto('/#/help');
      await page.locator('#about-openpitchai').scrollIntoViewIfNeeded();
      await shot(page, `${tag}_25_support_guide_about`);
      // The note: after sharing a file from the editor (desktop) or shown directly after an export on the phone.
      await page.goto('/#/');
      await page.getByRole('button', { name: /Open 10.30 Sequential Passing Ladder/ }).first().click();
      await expect(page.locator('canvas.board')).toBeVisible();
      const dl = page.waitForEvent('download', { timeout: 8000 }).catch(() => null);
      await page.getByRole('button', { name: 'More options' }).click();
      await page.getByRole('menuitem', { name: /Export .openpitchai/ }).click();
      await dl;
      await expect(page.locator('#support-note')).toBeVisible({ timeout: 5000 });
      await shot(page, `${tag}_26_support_note`);
      await ctx.close();
    });
  }
}
