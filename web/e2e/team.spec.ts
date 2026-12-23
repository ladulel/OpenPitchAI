import { expect, test } from '@playwright/test';
import { createTeam, device, importExample, joinByLink, teamTab } from './helpers';

test('team: create, join by link, share, view read-only, copy to my work, admin removes member', async ({ browser }) => {
  const a = await device(browser);
  const b = await device(browser);
  await importExample(a.page);
  // Back to start after the import opened the exercise.
  await a.page.goto('/#/');

  const link = await createTeam(a.page, 'U12 coaches', 'Coach Deng');
  expect(link).toMatch(/\/join#v=1&t=team&/);
  expect(link).not.toContain('Coach Deng');

  await joinByLink(b.page, link, 'Coach Akol');
  await expect(b.page.getByRole('heading', { name: 'U12 coaches' })).toBeVisible();

  // A shares an exercise from the library.
  await teamTab(a.page, 'Library').click();
  await a.page.locator('#share-from-library').click();
  await a.page.getByRole('button', { name: /10.30 Sequential Passing Ladder/ }).click();

  // B sees it, authored by A, and opens it read-only.
  const row = b.page.getByRole('button', { name: /Open 10.30 Sequential Passing Ladder by Coach Deng/ });
  await expect(row).toBeVisible({ timeout: 20_000 });
  await row.click();
  await expect(b.page.getByText(/Coach Deng/).first()).toBeVisible();
  await expect(b.page.getByRole('button', { name: 'Copy to my work' })).toBeVisible();
  await expect(b.page.getByRole('toolbar', { name: /tools/i })).toHaveCount(0);
  await b.page.getByRole('button', { name: 'Copy to my work' }).click();
  await expect(b.page.getByText(/Copied .10.30 Sequential Passing Ladder./)).toBeVisible();
  await b.page.goto('/#/');
  await expect(b.page.locator('.lib-grid').getByText(/10.30 Sequential Passing Ladder/)).toBeVisible();

  // Both see both coaches.
  await a.page.goto('/#/');
  await a.page.getByRole('button', { name: /U12 coaches/ }).click();
  await teamTab(a.page, /Coaches/).click();
  await expect(a.page.getByText('Coach Akol')).toBeVisible({ timeout: 15_000 });

  // The admin removes B: B loses access straight away.
  await a.page.getByRole('button', { name: 'Options for Coach Akol' }).click();
  await a.page.getByRole('menuitem', { name: 'Remove from team' }).click();
  await a.page.getByRole('dialog').getByRole('button', { name: 'Remove' }).click();
  await expect(a.page.getByText('Coach Akol')).toHaveCount(0, { timeout: 15_000 });
  await b.page.getByRole('button', { name: /U12 coaches/ }).click();
  await expect(b.page.getByText('The admin removed you from this team.')).toBeVisible({ timeout: 20_000 });
  await a.ctx.close(); await b.ctx.close();
});

test('team: only the author can stop sharing; the admin can remove anyone\'s item but not edit it', async ({ browser }) => {
  const a = await device(browser);
  const b = await device(browser);
  const link = await createTeam(a.page, 'Juniors', 'Admin Ana');
  await importExample(b.page);
  await b.page.goto('/#/');
  await joinByLink(b.page, link, 'Coach Ben');
  await teamTab(b.page, 'Library').click();
  await b.page.locator('#share-from-library').click();
  await b.page.getByRole('button', { name: /10.30 Sequential Passing Ladder/ }).click();

  await a.page.goto('/#/');
  await a.page.getByRole('button', { name: /Juniors/ }).click();
  const row = a.page.getByRole('button', { name: /Open 10.30 Sequential Passing Ladder by Coach Ben/ });
  await expect(row).toBeVisible({ timeout: 20_000 });
  // The admin's item menu: copy or remove, never edit or stop sharing.
  await a.page.getByRole('button', { name: 'Item options' }).click();
  await expect(a.page.getByRole('menuitem', { name: 'Copy to my work' })).toBeVisible();
  await expect(a.page.getByRole('menuitem', { name: 'Stop sharing' })).toHaveCount(0);
  await a.page.getByRole('menuitem', { name: 'Remove from team' }).click();
  await a.page.getByRole('dialog').getByRole('button', { name: 'Remove' }).click();
  await expect(row).toHaveCount(0, { timeout: 15_000 });
  // B's own copy is untouched.
  await b.page.goto('/#/');
  await expect(b.page.locator('.lib-grid').getByText(/10.30 Sequential Passing Ladder/)).toBeVisible();
  await a.ctx.close(); await b.ctx.close();
});
