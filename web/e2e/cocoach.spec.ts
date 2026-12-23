import { expect, test, type Page } from '@playwright/test';
import { ctxOpts, device, importExample } from './helpers';

const board = (page: Page) => page.locator('canvas[role="img"], .board canvas').first();
const ask = async (page: Page, text: string) => {
  await page.getByLabel('Ask Co-Coach for a drill or a change').fill(text);
  await page.getByRole('button', { name: 'Send to Co-Coach' }).click();
};
const suggestion = (page: Page) => page.getByRole('group', { name: 'Co-Coach suggestion' });
const newExercise = async (page: Page) => {
  await page.getByRole('button', { name: 'New exercise' }).click();
  await expect(page.getByLabel('Ask Co-Coach for a drill or a change')).toBeVisible();
};

test('Co-Coach: preview, reject, accept, undo, change, question @iphone', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, ctxOpts(info.project.use));
  const sent: string[] = [];
  page.on('request', (r) => { if (!/^(http:\/\/(localhost:4173|127\.0\.0\.1:8788)|blob:|data:)/.test(r.url())) sent.push(r.url()); });
  await newExercise(page);
  const undo = page.getByRole('button', { name: 'Undo', exact: true }).first();

  await ask(page, '5v2 rondo, 15x15');
  await expect(suggestion(page)).toContainText('5v2 rondo in a 15 x 15 yd box');
  await expect(suggestion(page)).toContainText('0 removed');
  await expect(page.getByRole('button', { name: 'Save as progression' })).toHaveCount(0); // nothing to progress from yet
  await expect(undo).toBeDisabled();
  await suggestion(page).getByRole('button', { name: 'Reject' }).click();
  await expect(suggestion(page)).toHaveCount(0);
  await expect(undo).toBeDisabled();

  await ask(page, '5v2 rondo, 15x15');
  await suggestion(page).getByRole('button', { name: 'Accept' }).click();
  await expect(page.getByText(/^Applied: \d+ added/)).toBeVisible();
  await expect(undo).toBeEnabled();
  await undo.click();
  await expect(undo).toBeDisabled();
  await page.getByRole('button', { name: 'Redo', exact: true }).first().click();

  await ask(page, 'add 2 defenders');
  await expect(suggestion(page)).toContainText('2 added');
  await suggestion(page).getByRole('button', { name: 'Accept' }).click();
  await expect(suggestion(page)).toHaveCount(0);

  // A question is answered in words, with nothing to accept.
  await ask(page, 'What is a third-man run?');
  await expect(page.locator('.co-reply')).toContainText('Third-man run');
  await page.getByRole('button', { name: 'Dismiss reply' }).click();
  await expect(page.locator('.co-reply')).toHaveCount(0);
  expect(sent).toEqual([]);
  await expect(board(page)).toBeVisible();
  await ctx.close();
});

test('Co-Coach: a progression is saved as a new exercise and the original stays as it was @iphone', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, ctxOpts(info.project.use));
  await newExercise(page);
  await ask(page, '4v2 rondo');
  await suggestion(page).getByRole('button', { name: 'Accept' }).click();
  const url = page.url();
  await ask(page, 'add a defender');
  await page.getByRole('button', { name: 'Save as progression' }).click();
  await expect(page.getByText(/^Saved “.* – progression”$/)).toBeVisible();
  await page.getByRole('button', { name: 'Open', exact: true }).click();
  await expect(page).not.toHaveURL(url);
  await expect(page).toHaveURL(/#\/e\//);
  await ask(page, 'rebalance for 5 players');
  await expect(suggestion(page)).toContainText('Re-balanced from 7 to 5 players');
  await page.goto(url);
  await ask(page, 'rebalance for 5 players');
  await expect(suggestion(page)).toContainText('Re-balanced from 6 to 5 players');
  await ctx.close();
});

test('Co-Coach: in a session, a progression lands right after the exercise it grew from', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, ctxOpts(info.project.use));
  await importExample(page, 'session-with-rondo-and-full-pitch.openpitchai');
  const session = page.url();
  await page.goto(`${session}/e/ex-rondo-4v2`);
  await ask(page, 'add a defender');
  await page.getByRole('button', { name: 'Save as progression' }).click();
  await expect(page.getByText(/^Saved “/)).toBeVisible();
  await page.goto(session);
  const text = await page.locator('.session').innerText();
  const [a, b, c] = ['4v2 Directional Box Rondo', '4v2 Directional Box Rondo – progression', '11v11 shape'].map((t) => text.indexOf(t));
  expect([a >= 0, b > a, c > b]).toEqual([true, true, true]);
  await ctx.close();
});

test('Co-Coach: ideas, keyboard, and hiding the bar', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, ctxOpts(info.project.use));
  await newExercise(page);
  await page.keyboard.press('/');
  await expect(page.getByLabel('Ask Co-Coach for a drill or a change')).toBeFocused();
  await page.getByRole('button', { name: '4v4 small-sided game' }).click();
  await expect(suggestion(page)).toBeFocused();
  // Tool shortcuts and undo do nothing until the suggestion is answered; Esc turns it down.
  await page.keyboard.press('Control+z');
  await expect(suggestion(page)).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(suggestion(page)).toHaveCount(0);
  await page.getByRole('button', { name: /more|menu/i }).first().click();
  await page.getByText('Co-Coach bar').click();
  await expect(page.getByLabel('Ask Co-Coach for a drill or a change')).toHaveCount(0);
  await ctx.close();
});

test('Co-Coach: works with no connection', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, ctxOpts(info.project.use));
  await newExercise(page);
  await ctx.setOffline(true);
  await ask(page, '6v3 rondo');
  await suggestion(page).getByRole('button', { name: 'Accept' }).click();
  await expect(page.getByText(/^Applied:/)).toBeVisible();
  await ctx.close();
});

// The bar and the choices fit on screen, clear of each other and of the tools, in every layout.
for (const [w, h, phone] of [[360, 640, true], [393, 852, true], [820, 1180, true], [852, 393, true], [1280, 800, false]] as const)
  for (const floating of [false, true])
    test(`Co-Coach layout ${w}x${h}${floating ? ' floating' : ''}`, async ({ browser }) => {
      const { ctx, page } = await device(browser, { viewport: { width: w, height: h }, hasTouch: phone });
      await page.evaluate((f) => { const p = JSON.parse(localStorage.getItem('openpitchai.prefs') || '{}'); localStorage.setItem('openpitchai.prefs', JSON.stringify({ ...p, floating: f, night: f })); }, floating);
      await page.reload();
      await newExercise(page);
      const inside = async (sel: string) => {
        const b = (await page.locator(sel).first().boundingBox())!;
        expect(b.x, sel).toBeGreaterThanOrEqual(0); expect(b.y, sel).toBeGreaterThanOrEqual(0);
        expect(b.x + b.width, sel).toBeLessThanOrEqual(w + 0.5); expect(b.y + b.height, sel).toBeLessThanOrEqual(h + 0.5);
        return b;
      };
      expect((await inside('.co-form')).width).toBeGreaterThan(260);
      await page.screenshot({ path: `test-results/cocoach-${w}x${h}-${floating ? 'float' : 'dock'}-bar.png` });
      await ask(page, '8v6 build-out with two mini-goals');
      const bar = await inside('.co-diff');
      expect(bar.y).toBeGreaterThan(h * 0.4);
      for (const n of ['Reject', 'Accept']) expect((await suggestion(page).getByRole('button', { name: n }).boundingBox())!.height).toBeGreaterThanOrEqual(44);
      await page.waitForTimeout(300);
      await page.screenshot({ path: `test-results/cocoach-${w}x${h}-${floating ? 'float' : 'dock'}-new.png` });
      await suggestion(page).getByRole('button', { name: 'Accept' }).click();
      await ask(page, 'remove 2 defenders and add an attacker');
      await inside('.co-diff');
      await expect(page.locator('.toast')).toHaveCount(0);
      await page.waitForTimeout(300);
      await page.screenshot({ path: `test-results/cocoach-${w}x${h}-${floating ? 'float' : 'dock'}-edit.png` });
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(w);
      await ctx.close();
    });
