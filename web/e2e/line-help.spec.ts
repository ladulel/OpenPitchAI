// The plain Line tool with angle snapping, and the in-app tutorial (guide, welcome cards, Try it samples).
import { expect, test } from '@playwright/test';
import { resolve } from 'node:path';
import { ctxOpts, device, dragOnBoard, importExample, libraryRecords } from './helpers';

/** Drawing a line selects it (its pill shows); the Pass cell brings the tray back. */
const lineChoice = async (page: import('@playwright/test').Page, name: string) => {
  await page.getByRole('tab', { name: /^(Pass|Line|Counter) tool/ }).click();
  await page.getByRole('toolbar', { name: /options$/ }).getByRole('radio', { name, exact: true }).click();
};

const lines = async (page: import('@playwright/test').Page) => {
  await page.waitForTimeout(800); // autosave runs 300 ms after the last edit
  const recs = await libraryRecords(page);
  return recs.flatMap((r) => (r.data.graphic?.lines ?? []) as any[]);
};

test('plain Line: draws without an arrowhead, saves hasArrow false, snaps level, leaves a 30 degree diagonal alone @iphone', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, ctxOpts(info.project.use as Record<string, unknown>));
  await page.getByRole('button', { name: 'New exercise' }).click();
  await expect(page.locator('canvas.board')).toBeVisible();
  await page.getByRole('tab', { name: /^Pass tool/ }).click();

  // The tray: Line and Dashed line first, then the five arrow styles, with 1-2-3 pinned.
  const tray = page.getByRole('toolbar', { name: /options$/ });
  await expect(tray.getByRole('radio')).toHaveText(['Line', 'Dashed', 'Pass', 'Run', 'Dribble', 'Shot', 'Counter']);
  await expect(tray.getByRole('switch', { name: /1-2-3/ })).toBeVisible();
  const minTouch = info.project.name.includes('iphone') ? 44 : 0;
  for (const r of await tray.getByRole('radio').all()) expect((await r.boundingBox())!.height).toBeGreaterThanOrEqual(minTouch);

  await tray.getByRole('radio', { name: 'Line', exact: true }).click();
  await expect(tray.getByRole('radio', { name: 'Line', exact: true })).toHaveAttribute('aria-checked', 'true');
  // 1.5 degrees off level: snaps to exactly level, and has no arrowhead.
  await dragOnBoard(page, [0.2, 0.3], [0.7, 0.3 + 0.014]);
  // A deliberate 30 degree diagonal stays as drawn.
  const box = (await page.locator('canvas.board').boundingBox())!;
  await dragOnBoard(page, [0.2, 0.4], [0.2 + 0.4, 0.4 + (0.4 * box.width * Math.tan(Math.PI / 6)) / box.height]);
  // A dashed plain line.
  await lineChoice(page, 'Dashed line');
  await dragOnBoard(page, [0.2, 0.2], [0.65, 0.2]);
  // An ordinary pass keeps its arrowhead.
  await lineChoice(page, 'Pass');
  await dragOnBoard(page, [0.2, 0.5], [0.65, 0.5]);

  const saved = await lines(page);
  expect(saved.length).toBe(4);
  const [level, diag, dashed, pass] = saved;
  expect(level.hasArrow).toBe(false);
  expect(level.style).toBe('SOLID_PASS');
  expect(level.colorHex).toBe('#22D3EE');
  expect(level.endY).toBe(level.startY);
  expect(level.endX).toBeGreaterThan(level.startX);
  expect(diag.hasArrow).toBe(false);
  const ang = (Math.atan2(diag.endY - diag.startY, diag.endX - diag.startX) * 180) / Math.PI;
  expect(ang).toBeGreaterThan(28); expect(ang).toBeLessThan(32);
  expect(dashed.hasArrow).toBe(false);
  expect(dashed.style).toBe('DASHED_RUN');
  expect(pass.hasArrow ?? true).toBe(true);

  // The Arrow switch still adds and removes the arrowhead, and the pill names the real plain style.
  await page.getByRole('tab', { name: /^Move tool/ }).click();
  const b = (await page.locator('canvas.board').boundingBox())!;
  await page.mouse.click(b.x + b.width * 0.45, b.y + b.height * 0.3);
  const pill = page.getByRole('toolbar', { name: 'Selection actions' });
  await expect(pill.getByRole('radio', { name: 'Line, current' })).toBeVisible();
  await expect(pill.getByRole('radio', { name: 'Pass', exact: true })).toHaveAttribute('aria-checked', 'false');
  await pill.getByRole('button', { name: /^Arrow/ }).click();
  expect((await lines(page))[0].hasArrow ?? true).toBe(true);
  await pill.getByRole('button', { name: /^Arrow/ }).click();
  expect((await lines(page))[0].hasArrow).toBe(false);
  await ctx.close();
});

test('plain Line is reachable from the keyboard and the Pass cell remembers it', async ({ browser }, info) => {
  test.skip(info.project.name.includes('iphone'), 'keyboard');
  const { ctx, page } = await device(browser, ctxOpts(info.project.use as Record<string, unknown>));
  await page.getByRole('button', { name: 'New exercise' }).click();
  await page.locator('canvas.board').focus();
  await page.keyboard.press('l');
  await expect(page.getByRole('tab', { name: /^Line tool/ })).toHaveAttribute('aria-selected', 'true');
  await page.keyboard.press('l');
  await expect(page.getByRole('radio', { name: 'Dashed line' })).toHaveAttribute('aria-checked', 'true');
  await page.keyboard.press('h');
  await expect(page.getByRole('tab', { name: /^Line tool/ })).toHaveAttribute('aria-selected', 'false');
  await ctx.close();
});

test('guide: the ? button, ten topics, search, a topic, Esc and the editor menu entry @iphone', async ({ browser }, info) => {
  const mobile = info.project.name.includes('iphone');
  const { ctx, page } = await device(browser, ctxOpts(info.project.use as Record<string, unknown>));
  const help = page.getByRole('button', { name: 'How to use' });
  await expect(help).toBeVisible();
  if (mobile) expect((await help.boundingBox())!.height).toBeGreaterThanOrEqual(44);
  await help.click();
  await expect(page).toHaveURL(/#\/help$/);
  await expect(page.getByRole('heading', { name: 'How to use' })).toBeVisible();
  await expect(page.locator('.help-card')).toHaveCount(10);
  if (mobile) for (const c of await page.locator('.help-card').all()) expect((await c.boundingBox())!.height).toBeGreaterThanOrEqual(44);

  // Search: all words must match; no match says so; Esc clears the search first.
  const search = page.getByRole('searchbox', { name: 'Search the guide' });
  await search.fill('offside');
  await expect(page.locator('.help-card')).toHaveCount(3); // Drawing (Lines), Keeping it tidy (plain lines stay put), Co-Coach (things to try)
  await expect(page.locator('.help-card').first()).toContainText('Drawing');
  await search.fill('zzzz');
  await expect(page.getByText('Nothing matches “zzzz”')).toBeVisible();
  await expect(page.getByText('Try a shorter word.')).toBeVisible();
  await search.fill('safety code');
  await expect(page.locator('.help-card').first()).toContainText('Teams');
  await page.getByRole('button', { name: 'Clear search' }).click();
  await expect(page.locator('.help-card')).toHaveCount(10);

  // A topic, with its live picture, the Try it button and its items.
  await page.locator('.help-card', { hasText: 'Drawing' }).click();
  await expect(page).toHaveURL(/#\/help\/drawing$/);
  await expect(page.getByRole('heading', { name: 'Lines', exact: true })).toBeVisible();
  await expect(page.getByText('Line and Dashed line are plain markings with none')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Try it' })).toBeVisible();
  await expect(page.locator('canvas.help-picture')).toBeVisible();
  // The Co-Coach topic is honest about the web.
  await page.goBack();
  await page.locator('.help-card', { hasText: 'Co-Coach' }).click();
  await expect(page.locator('.page[data-topic="cocoach"]')).toBeVisible();
  await expect(page.locator('.help-item').nth(1)).toContainText('inside your browser with no key');
  await expect(page.locator('.help-item').nth(2)).toContainText('forgotten when you close the tab');
  await expect(page.getByRole('button', { name: 'Try it' })).toHaveCount(0);

  if (!mobile) {
    // Esc goes up one level at a time: topic, list, start screen.
    await page.keyboard.press('Escape');
    await expect(page).toHaveURL(/#\/help$/);
    await expect(page.getByRole('searchbox', { name: 'Search the guide' })).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page).toHaveURL(/#\/$|\/$/);
    await expect(page.getByRole('button', { name: 'New exercise' })).toBeVisible();
  }

  // From the editor's menu: the Drawing topic, and Back returns to the editor.
  await page.goto('/#/');
  await page.getByRole('button', { name: 'New exercise' }).click();
  await expect(page.locator('canvas.board')).toBeVisible();
  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: 'How to use' }).click();
  await expect(page).toHaveURL(/#\/help\/drawing$/);
  await page.getByRole('button', { name: 'Back' }).click();
  await expect(page).toHaveURL(/#\/e\//);
  await expect(page.locator('canvas.board')).toBeVisible();
  await ctx.close();
});

test('welcome cards: a fresh profile sees them once; Skip or Done is remembered; an existing library never sees them @iphone', async ({ browser }, info) => {
  const mobile = info.project.name.includes('iphone');
  const opts = ctxOpts(info.project.use as Record<string, unknown>);
  const { ctx, page } = await device(browser, opts, true);
  const dlg = page.getByRole('dialog', { name: 'Welcome to OpenPitchAI' });
  await expect(dlg).toBeVisible();
  await expect(dlg.getByRole('heading', { name: 'Draw a drill' })).toBeVisible();
  await expect(dlg.getByText('click or tap the pitch')).toBeVisible();
  await expect(dlg.getByRole('img', { name: 'Page 1 of 3' })).toBeVisible();
  if (mobile) for (const name of ['Skip', 'Next']) expect((await dlg.getByRole('button', { name }).boundingBox())!.height).toBeGreaterThanOrEqual(44);
  await dlg.getByRole('button', { name: 'Next' }).click();
  await expect(dlg.getByRole('img', { name: 'Page 2 of 3' })).toBeVisible();
  await expect(dlg.getByRole('heading', { name: 'Plan a session' })).toBeVisible();
  await dlg.getByRole('button', { name: 'Next' }).click();
  await expect(dlg.getByRole('heading', { name: 'Share with your team' })).toBeVisible();
  await dlg.getByRole('button', { name: 'Done' }).click();
  await expect(dlg).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole('button', { name: 'New exercise' })).toBeVisible();
  await expect(dlg).toHaveCount(0);
  // "Show welcome again" from the guide; Esc skips it and the guide is still there.
  await page.getByRole('button', { name: 'How to use' }).click();
  await page.getByRole('button', { name: 'Show welcome again' }).click();
  await expect(dlg).toBeVisible();
  await dlg.getByRole('button', { name: 'Skip' }).click();
  await expect(dlg).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'How to use' })).toBeVisible();
  await ctx.close();

  // Skip alone is enough, and it is remembered.
  const skip = await device(browser, opts, true);
  await expect(skip.page.getByRole('dialog', { name: 'Welcome to OpenPitchAI' })).toBeVisible();
  await skip.page.getByRole('button', { name: 'Skip' }).click();
  await skip.page.reload();
  await expect(skip.page.getByRole('button', { name: 'New exercise' })).toBeVisible();
  await expect(skip.page.getByRole('dialog')).toHaveCount(0);
  await skip.ctx.close();

  // A browser that already has a library (it used the web app before the cards existed): never shown, flag set silently.
  const old = await device(browser, opts, true);
  await old.page.setInputFiles('input[type=file]', resolve(import.meta.dirname, '../../schema/examples/passing-ladder-10x30.openpitchai'));
  await old.page.waitForURL(/#\/e\//);
  await old.page.goto('/#/');
  await old.page.reload();
  await expect(old.page.getByRole('button', { name: 'New exercise' })).toBeVisible();
  await expect(old.page.getByRole('dialog')).toHaveCount(0);
  expect(await old.page.evaluate(() => JSON.parse(localStorage.getItem('openpitchai.prefs') || '{}').welcomeSeen)).toBe(true);
  await old.ctx.close();
});

test('Try it: a sample opens in the editor, edits are not saved, Keep a copy saves a new exercise @iphone', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, ctxOpts(info.project.use as Record<string, unknown>));
  await page.getByRole('button', { name: 'How to use' }).click();
  await page.locator('.help-card', { hasText: 'Drawing' }).click();
  await page.getByRole('button', { name: 'Try it' }).click();
  await expect(page).toHaveURL(/#\/sample\/drawing-rondo$/);
  const strip = page.locator('.sample-strip');
  await expect(strip).toContainText("Sample: changes aren't saved");
  await expect(page.getByRole('textbox', { name: 'Exercise title' })).toHaveValue('Sample: 5v2 rondo');
  await expect(page.locator('canvas.board')).toBeVisible();
  // The sample has no Start session / Add to new session.
  await page.getByRole('button', { name: 'More options' }).click();
  await expect(page.getByRole('menuitem', { name: 'Add to new session' })).toHaveCount(0);
  await page.keyboard.press('Escape');

  // Edit it: draw a plain line. Nothing reaches IndexedDB.
  await lineChoice(page, 'Line');
  await dragOnBoard(page, [0.15, 0.12], [0.85, 0.12]);
  await page.waitForTimeout(900);
  expect(await libraryRecords(page)).toEqual([]);

  // Back goes to the topic that owns the sample; still nothing saved.
  await page.getByRole('button', { name: 'Back' }).click();
  await expect(page).toHaveURL(/#\/help\/drawing$/);
  expect(await libraryRecords(page)).toEqual([]);

  // Try it again, edit, Keep a copy.
  await page.getByRole('button', { name: 'Try it' }).click();
  await lineChoice(page, 'Dashed line');
  await dragOnBoard(page, [0.15, 0.1], [0.85, 0.1]);
  await page.getByRole('button', { name: 'Keep a copy' }).click();
  await expect(page.getByText('Saved a copy to your library')).toBeVisible();
  await expect(page).toHaveURL(/#\/e\/ex[0-9a-f]+$/);
  await expect(page.locator('.sample-strip')).toHaveCount(0);
  await page.waitForTimeout(600);
  const recs = await libraryRecords(page);
  expect(recs.length).toBe(1);
  expect(recs[0].id.startsWith('sample-')).toBe(false);
  expect(recs[0].data.title).toBe('5v2 rondo');
  const plain = recs[0].data.graphic.lines.filter((l: any) => l.hasArrow === false);
  expect(plain.length).toBe(1); // the one drawn in this sample; the picture's own marking is not part of the sample
  expect(plain[0].style).toBe('DASHED_RUN');
  // The kept copy is a normal library item.
  await page.goto('/#/');
  await expect(page.locator('.lib-row', { hasText: '5v2 rondo' })).toBeVisible();
  await ctx.close();
});

test('the other three samples open', async ({ browser }, info) => {
  test.skip(info.project.name.includes('iphone'), 'covered on desktop');
  const { ctx, page } = await device(browser, ctxOpts(info.project.use as Record<string, unknown>));
  for (const [topic, title] of [['editing', 'Sample: 5v5 small-sided game'], ['tidy', 'Sample: Messy layout'], ['teams', 'Sample: 8v6 build-out']]) {
    await page.goto(`/#/help/${topic}`);
    await page.getByRole('button', { name: 'Try it' }).click();
    await expect(page.getByRole('textbox', { name: 'Exercise title' })).toHaveValue(title);
    await expect(page.locator('.sample-strip')).toBeVisible();
  }
  // Tidy layout works inside the Tidy sample, still without saving.
  await page.goto('/#/help/tidy');
  await page.getByRole('button', { name: 'Try it' }).click();
  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: /^Tidy layout/ }).click();
  await expect(page.getByText(/straightened|lined up|reconnected|moved/i).first()).toBeVisible();
  expect(await libraryRecords(page)).toEqual([]);
  await ctx.close();
});

test('an exercise opened from a file still shows no welcome and imports as before', async ({ browser }, info) => {
  test.skip(info.project.name.includes('iphone'), 'desktop');
  const { ctx, page } = await device(browser, ctxOpts(info.project.use as Record<string, unknown>));
  await importExample(page);
  await expect(page.locator('canvas.board')).toBeVisible();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await ctx.close();
});
