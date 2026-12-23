import { expect, test } from '@playwright/test';
import { device, importExample } from './helpers';

test('link two devices: the library syncs both ways', async ({ browser }) => {
  const pc = await device(browser);
  const phone = await device(browser);
  await importExample(pc.page);
  await pc.page.goto('/#/devices');
  await pc.page.locator('#pair-create').click();
  const link = (await pc.page.locator('.qr-card[data-link]').getAttribute('data-link'))!;
  expect(link).toContain('t=pair');

  await phone.page.goto('/join' + new URL(link).hash);
  await phone.page.locator('#join-confirm').click();
  await expect(phone.page.getByRole('heading', { name: 'Your devices' })).toBeVisible();
  await phone.page.goto('/#/');
  await expect(phone.page.locator('.lib-grid').getByText(/10.30 Sequential Passing Ladder/)).toBeVisible({ timeout: 30_000 });

  // The other way: the phone adds a session, the PC gets it.
  await importExample(phone.page, 'session-with-rondo-and-full-pitch.openpitchai');
  await pc.page.goto('/#/');
  await expect(pc.page.locator('.lib-grid').getByText('Tuesday build-up')).toBeVisible({ timeout: 30_000 });
  await expect(pc.page.getByRole('button', { name: /Linked devices/ })).toBeVisible();
  await pc.ctx.close(); await phone.ctx.close();
});
