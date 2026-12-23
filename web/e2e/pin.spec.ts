import { expect, test, type Page } from '@playwright/test';
import { createTeam, ctxOpts, device, teamTab } from './helpers';

/** B types A's PIN; returns B's safety code as soon as B shows it (B is then waiting for approval). */
async function enterPin(b: Page, digits: string, me: string) {
  await b.goto('/#/join');
  await teamTab(b, 'Enter PIN').click();
  await b.getByLabel('Your name, as team mates see it').fill(me);
  await b.getByLabel('6-digit PIN').fill(digits);
  await b.locator('#pin-join').click();
  await expect(b.locator('#pin-waiting')).toBeVisible({ timeout: 20_000 });
  await expect(b.locator('#pin-waiting')).toContainText('Waiting for approval');
  return (await b.locator('#sas-code').innerText()).trim();
}

async function showPin(a: Page) {
  await a.locator('#make-pin').click();
  const digits = (await a.locator('#pin-digits').innerText()).replace(/\D/g, '');
  expect(digits).toMatch(/^\d{6}$/);
  return digits;
}

test('PIN join waits for approval: name and safety code on the inviter, then Approve lets them in @iphone', async ({ browser }, info) => {
  const opts = ctxOpts(info.project.use as Record<string, unknown>);
  const a = await device(browser);
  const b = await device(browser, opts);
  await createTeam(a.page, 'Seniors', 'Coach Mary');
  const digits = await showPin(a.page);

  const sasB = await enterPin(b.page, digits, 'Coach Lual');
  expect(sasB).toMatch(/^\d{4}$/);
  // The inviter sees who is asking and the same safety code, and decides.
  await expect(a.page.locator('#request-name')).toHaveText('Coach Lual wants to join', { timeout: 20_000 });
  await expect(a.page.locator('#inviter-sas')).toHaveText(sasB);
  // Nothing is sent before approval: B is still waiting, not in the team.
  await b.page.waitForTimeout(1500);
  await expect(b.page.locator('#pin-waiting')).toBeVisible();
  await a.page.locator('#pin-approve').click();
  await expect(a.page.locator('#pin-outcome')).toContainText('Coach Lual can now join');
  await expect(b.page.getByRole('heading', { name: 'Seniors' })).toBeVisible({ timeout: 30_000 });
  await teamTab(a.page, /Coaches/).click();
  await expect(a.page.getByText('Coach Lual')).toBeVisible({ timeout: 15_000 });

  // A PIN works once.
  await b.page.goto('/#/join');
  await teamTab(b.page, 'Enter PIN').click();
  await b.page.getByLabel('6-digit PIN').fill(digits);
  await b.page.locator('#pin-join').click();
  await expect(b.page.getByText(/wrong or has expired/)).toBeVisible();
  await a.ctx.close(); await b.ctx.close();
});

test('PIN join denied: the joiner is told clearly and gets nothing @iphone', async ({ browser }, info) => {
  const opts = ctxOpts(info.project.use as Record<string, unknown>);
  const a = await device(browser);
  const b = await device(browser, opts);
  await createTeam(a.page, 'Under 15', 'Coach Mary');
  const digits = await showPin(a.page);
  await enterPin(b.page, digits, 'Stranger');
  await expect(a.page.locator('#request-name')).toHaveText('Stranger wants to join', { timeout: 20_000 });
  await a.page.locator('#pin-deny').click();
  await expect(a.page.locator('#pin-outcome')).toContainText('Denied');
  await expect(b.page.locator('#join-error')).toContainText('The other device said no', { timeout: 30_000 });
  await expect(b.page.locator('#pin-waiting')).toHaveCount(0);
  await b.page.goto('/#/');
  await expect(b.page.getByRole('button', { name: /Under 15/ })).toHaveCount(0);
  await teamTab(a.page, /Coaches/).click();
  await expect(a.page.locator('.member-row')).toHaveCount(1);
  await a.ctx.close(); await b.ctx.close();
});
