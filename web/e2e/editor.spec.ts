import { expect, test } from '@playwright/test';
import { device, importExample } from './helpers';
import { ctxOpts } from './helpers';

test('editor: place, undo, preset switch keeps real size with Fit them, export file @iphone', async ({ browser }, info) => {
  const mobile = info.project.name.includes('iphone');
  const { ctx, page } = await device(browser, ctxOpts(info.project.use as Record<string, unknown>));
  await importExample(page);
  const canvas = page.locator('canvas.board');
  await expect(canvas).toBeVisible();
  const box = (await canvas.boundingBox())!;
  // Home tool, then tap the pitch: a player appears (count strip on phones, title stays).
  await page.getByRole('tab', { name: /^Home tool/ }).click();
  if (mobile) await canvas.tap({ position: { x: box.width * 0.3, y: box.height * 0.3 } });
  else await canvas.click({ position: { x: box.width * 0.3, y: box.height * 0.3 } });
  await page.getByRole('button', { name: /^Undo/ }).click();
  await page.getByRole('button', { name: /^Redo/ }).click();
  // Switch preset: the full-pitch 11v11 shape keeps its real size, so on a penalty box part of it is off the pitch.
  await importExample(page, 'session-with-rondo-and-full-pitch.openpitchai');
  await page.getByRole('button', { name: /Open exercise 2: 11v11 shape/ }).click();
  await expect(canvas).toBeVisible();
  await page.locator('.pitch-chip').first().click();
  await page.getByRole('radio', { name: 'Penalty box' }).click();
  await expect(page.getByText(/items? (is|are) off the pitch/)).toBeVisible();
  await page.getByRole('button', { name: 'Fit them' }).click();
  await expect(page.getByText(/items? (is|are) off the pitch/)).toHaveCount(0);
  if (await page.getByRole('dialog').count()) await page.keyboard.press('Escape');
  await expect(canvas).toBeVisible();
  // Export .openpitchai (download on desktop).
  if (!mobile) {
    const dl = page.waitForEvent('download');
    await page.getByRole('button', { name: 'More options' }).click();
    await page.getByRole('menuitem', { name: /Export .openpitchai/ }).click();
    const f = await dl;
    expect(f.suggestedFilename()).toMatch(/\.openpitchai$/);
  }
  await ctx.close();
});
