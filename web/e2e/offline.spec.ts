import { expect, test } from '@playwright/test';
import { createTeam, device, importExample, joinByLink, teamTab } from './helpers';

test('offline: a share made offline waits in the outbox and reaches the team when back online', async ({ browser }) => {
  const a = await device(browser);
  const b = await device(browser);
  await importExample(a.page);
  await a.page.goto('/#/');
  const link = await createTeam(a.page, 'Offline FC', 'Coach Ana');
  await joinByLink(b.page, link, 'Coach Bol');
  await expect(b.page.getByRole('heading', { name: 'Offline FC' })).toBeVisible();

  await a.ctx.setOffline(true);
  await teamTab(a.page, 'Library').click();
  await a.page.locator('#share-from-library').click();
  await a.page.getByRole('button', { name: /10.30 Sequential Passing Ladder/ }).click();
  await expect(a.page.getByText(/change.? waiting|Offline/).first()).toBeVisible({ timeout: 15_000 });
  // Nothing reaches B while A is offline.
  await b.page.waitForTimeout(2500);
  await expect(b.page.getByRole('button', { name: /Open 10.30 Sequential Passing Ladder/ })).toHaveCount(0);

  await a.ctx.setOffline(false);
  await expect(b.page.getByRole('button', { name: /Open 10.30 Sequential Passing Ladder by Coach Ana/ })).toBeVisible({ timeout: 40_000 });
  await expect(a.page.getByText('Up to date')).toBeVisible({ timeout: 30_000 });
  await a.ctx.close(); await b.ctx.close();
});

test('the app opens offline from the service worker cache', async ({ browser }) => {
  const { ctx, page } = await device(browser);
  await page.evaluate(async () => { await navigator.serviceWorker.ready; });
  await page.reload();
  await ctx.setOffline(true);
  await page.reload();
  await expect(page.getByRole('button', { name: 'New exercise' })).toBeVisible();
  await page.getByRole('button', { name: 'New exercise' }).click();
  await expect(page.locator('canvas.board')).toBeVisible();
  await ctx.close();
});
