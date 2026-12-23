import { expect, test, type Page } from '@playwright/test';
import { createTeam, device, importExample, joinByLink, teamTab } from './helpers';

async function shareAndSee(a: Page, b: Page, team: string, query = '') {
  await importExample(a);
  await a.goto('/#/');
  const link = await createTeam(a, team, 'Coach A');
  await joinByLink(b, link, 'Coach B', query);
  await expect(b.getByRole('heading', { name: team })).toBeVisible();
  await teamTab(a, 'Library').click();
  await a.locator('#share-from-library').click();
  await a.getByRole('button', { name: /10.30 Sequential Passing Ladder/ }).click();
  await expect(b.getByRole('button', { name: /Open 10.30 Sequential Passing Ladder by Coach A/ })).toBeVisible({ timeout: 40_000 });
}

test('WebSocket blocked by the host: falls back to a stream and still syncs live', async ({ browser }) => {
  const a = await device(browser);
  const b = await device(browser);
  // Simulate a proxy that refuses WebSocket upgrades on B.
  await b.page.routeWebSocket(/\/v1\/ws/, (ws) => ws.close({ code: 1006 }));
  await b.page.reload();
  await shareAndSee(a.page, b.page, 'No WS FC');
  await expect(b.page.getByText(/Up to date · (stream|polling)/)).toBeVisible({ timeout: 30_000 });
  await a.ctx.close(); await b.ctx.close();
});

test('long-poll only (?transport=poll) still syncs', async ({ browser }) => {
  const a = await device(browser);
  const b = await device(browser);
  await shareAndSee(a.page, b.page, 'Poll FC', '?transport=poll');
  await expect(b.page.getByText(/Up to date · polling/)).toBeVisible({ timeout: 30_000 });
  await a.ctx.close(); await b.ctx.close();
});
