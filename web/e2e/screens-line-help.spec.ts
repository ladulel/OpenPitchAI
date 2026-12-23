// Documentation screenshots for the plain Line tool and the tutorial (opt-in: SHOTS=1 npx playwright test e2e/screens-line-help.spec.ts).
// Continues the numbering of screens.spec.ts: docs/screenshots/web/<size>_<theme>_<NN>_<name>.png
import { expect, test, type Page } from '@playwright/test';
import { resolve } from 'node:path';
import { device, dragOnBoard } from './helpers';

test.skip(!process.env.SHOTS, 'set SHOTS=1 to regenerate the documentation screenshots');
test.setTimeout(120_000);

const OUT = resolve(import.meta.dirname, '../../docs/screenshots/web');
const SIZES = [[1440, 900], [390, 844]] as const;
const THEMES = ['daylight', 'night'] as const;

async function shot(page: Page, name: string) {
  await page.waitForTimeout(500);
  await page.screenshot({ path: resolve(OUT, `${name}.png`) });
}
const setNight = (page: Page, n: boolean) => page.evaluate((night) => {
  const p = JSON.parse(localStorage.getItem('openpitchai.prefs') || '{}');
  localStorage.setItem('openpitchai.prefs', JSON.stringify({ ...p, night }));
}, n);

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

      // The welcome cards on a fresh profile.
      const fresh = await device(browser, opts, true);
      await setNight(fresh.page, night);
      await fresh.page.reload();
      await expect(fresh.page.getByRole('dialog', { name: 'Welcome to OpenPitchAI' })).toBeVisible();
      await shot(fresh.page, `${tag}_22_welcome`);
      await fresh.ctx.close();

      const { ctx, page } = await device(browser, opts);
      await setNight(page, night);
      await page.reload();
      await page.getByRole('button', { name: 'New exercise' }).click();
      await expect(page.locator('canvas.board')).toBeVisible();

      // Line tray, drawn solid and dashed, snap guide.
      await page.getByRole('tab', { name: /^Pass tool/ }).click();
      const tray = page.getByRole('toolbar', { name: /options$/ });
      await tray.getByRole('radio', { name: 'Line', exact: true }).click();
      await shot(page, `${tag}_17_line_tray`);
      await dragOnBoard(page, [0.2, 0.3], [0.75, 0.3 + 0.012]);
      await page.getByRole('tab', { name: /^(Pass|Line) tool/ }).click();
      await tray.getByRole('radio', { name: 'Dashed line' }).click();
      await dragOnBoard(page, [0.2, 0.45], [0.75, 0.45]);
      await shot(page, `${tag}_18_line_drawn`);
      await page.getByRole('tab', { name: /^(Pass|Line) tool/ }).click();
      await tray.getByRole('radio', { name: 'Line', exact: true }).click();
      await dragOnBoard(page, [0.2, 0.62], [0.7, 0.62 + 0.016], true);
      await shot(page, `${tag}_19_line_snap_guide`);
      await page.mouse.up();

      // The guide, a topic, and a sample.
      await page.goto('/#/');
      await page.getByRole('button', { name: 'How to use' }).click();
      await expect(page.locator('.help-card')).toHaveCount(10);
      await shot(page, `${tag}_20_help_guide`);
      await page.locator('.help-card', { hasText: 'Drawing' }).click();
      await expect(page.locator('.help-topic canvas.help-picture')).toBeVisible();
      await shot(page, `${tag}_21_help_topic`);
      await page.getByRole('button', { name: 'Try it' }).click();
      await expect(page.locator('.sample-strip')).toBeVisible();
      await shot(page, `${tag}_23_sample_strip`);
      await ctx.close();
    });
  }
}
