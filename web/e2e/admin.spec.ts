import { expect, test } from '@playwright/test';
import { createTeam, device, importExample, joinByLink, teamTab } from './helpers';
import * as C from '../src/sync/crypto';

const INSPECT = 'http://127.0.0.1:8789'; // test-only view of the e2e relay's store (scripts/e2e-relay.mjs)
const param = (link: string, k: string) => new URLSearchParams(new URL(link).hash.slice(1)).get(k)!;

test('make admin: the admin hands over, the new admin manages the team, the old admin can leave', async ({ browser }) => {
  const a = await device(browser);
  const b = await device(browser);
  const link = await createTeam(a.page, 'Academy', 'Coach Deng');
  await joinByLink(b.page, link, 'Coach Akol');
  await expect(b.page.getByRole('heading', { name: 'Academy' })).toBeVisible();

  // An admin cannot just leave: they pick who takes over (or delete the team).
  await a.page.locator('#team-menu').click();
  await a.page.getByRole('menuitem', { name: 'Leave team' }).click();
  const dlg = a.page.getByRole('dialog');
  await expect(dlg.getByText('Hand over before you leave')).toBeVisible();
  await expect(dlg.getByRole('radio', { name: 'Coach Akol' })).toBeChecked({ timeout: 15_000 });
  await dlg.getByRole('button', { name: 'Cancel' }).click();

  await teamTab(a.page, /Coaches/).click();
  await a.page.getByRole('button', { name: 'Options for Coach Akol' }).click();
  await a.page.getByRole('menuitem', { name: 'Make admin' }).click();
  await a.page.getByRole('dialog').getByRole('button', { name: 'Make admin' }).click();
  await expect(a.page.getByText('Coach Akol is now the admin')).toBeVisible();
  await expect(a.page.getByRole('button', { name: 'Options for Coach Akol' })).toHaveCount(0);

  // B is the admin now: badge, member controls, and it rewrites the team details as admin.
  await expect(b.page.locator('.author-chip', { hasText: 'Admin' })).toBeVisible({ timeout: 20_000 });
  await teamTab(b.page, /Coaches/).click();
  await expect(b.page.getByRole('button', { name: 'Options for Coach Deng' })).toBeVisible();

  // The old admin is an ordinary coach and leaves normally; the team lives on.
  await a.page.locator('#team-menu').click();
  await a.page.getByRole('menuitem', { name: 'Leave team' }).click();
  await a.page.getByRole('dialog').getByRole('button', { name: 'Leave' }).click();
  await expect(a.page).toHaveURL(/#\/$/);
  await expect(b.page.locator('.member-row')).toHaveCount(1, { timeout: 20_000 });
  await expect(b.page.getByRole('heading', { name: 'Academy' })).toBeVisible();
  await a.ctx.close(); await b.ctx.close();
});

test('reset invite rotates the key: the old link no longer joins, and its key opens nothing new', async ({ browser, request }) => {
  const a = await device(browser);
  const b = await device(browser);
  const c = await device(browser);
  await importExample(a.page);
  await a.page.goto('/#/');
  const link = await createTeam(a.page, 'First team', 'Coach Deng');
  await joinByLink(b.page, link, 'Coach Akol');
  await expect(b.page.getByRole('heading', { name: 'First team' })).toBeVisible();
  const sid = param(link, 's');

  await teamTab(a.page, 'Invite').click();
  await a.page.locator('#reset-invite').click();
  await a.page.getByRole('dialog').getByRole('button', { name: 'Reset' }).click();
  await expect(a.page.getByText('Invite reset.')).toBeVisible({ timeout: 15_000 });
  await expect(a.page.locator('.qr-card[data-link]')).not.toHaveAttribute('data-link', link);
  const fresh = (await a.page.locator('.qr-card[data-link]').getAttribute('data-link'))!;
  expect(Number(param(fresh, 'e'))).toBe(Number(param(link, 'e')) + 1);
  expect(param(fresh, 'i')).not.toBe(param(link, 'i'));

  // The leaked old link: refused by the relay.
  await joinByLink(c.page, link, 'Leaker');
  await expect(c.page.getByText(/no longer valid/)).toBeVisible({ timeout: 15_000 });

  // Something shared after the reset is sealed with the new key; the old link's key cannot open it.
  await teamTab(a.page, 'Library').click();
  await a.page.locator('#share-from-library').click();
  await a.page.getByRole('button', { name: /10.30 Sequential Passing Ladder/ }).click();
  await expect(b.page.getByRole('button', { name: /Open 10.30 Sequential Passing Ladder by Coach Deng/ })).toBeVisible({ timeout: 20_000 });
  const stored = await (await request.get(`${INSPECT}/space/${sid}`)).json();
  const item = Object.values(stored.envelopes as Record<string, any>).find((e) => e.type === 'item')!;
  expect(item.epoch).toBe(Number(param(fresh, 'e')));
  await expect(C.openItem(C.unb64u(param(link, 'k')), sid, item)).rejects.toThrow();
  const opened = await C.openItem(C.unb64u(param(fresh, 'k')), sid, item);
  expect(opened.type).toBe('item');

  // B stayed and got the new key; a coach with the new link joins.
  await expect(b.page.locator('.notice', { hasText: 'waiting for the new team key' })).toHaveCount(0);
  await joinByLink(c.page, fresh, 'Coach New');
  await expect(c.page.getByRole('heading', { name: 'First team' })).toBeVisible({ timeout: 20_000 });
  await a.ctx.close(); await b.ctx.close(); await c.ctx.close();
});
