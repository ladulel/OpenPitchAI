// Documentation screenshots (opt-in: SHOTS=1 npx playwright test e2e/screens.spec.ts).
// Writes docs/screenshots/web/<size>_<theme>_<screen>.png using real flows against the e2e relay.
import { expect, test, type Page } from '@playwright/test';
import { resolve } from 'node:path';
import { createTeam, device, importExample, joinByLink, teamTab } from './helpers';

test.skip(!process.env.SHOTS, 'set SHOTS=1 to regenerate the documentation screenshots');
test.setTimeout(240_000);

const OUT = resolve(import.meta.dirname, '../../docs/screenshots/web');
const DESKTOP = [[1440, 900], [1280, 800], [1024, 768]] as const;
const PHONE = [[390, 844], [430, 932]] as const;
const THEMES = ['daylight', 'night'] as const;

async function shot(page: Page, name: string) {
  await page.waitForTimeout(450);
  await page.screenshot({ path: resolve(OUT, `${name}.png`) });
}

for (const theme of THEMES) {
  for (const [w, h] of [...DESKTOP, ...PHONE]) {
    const phone = w < 600;
    test(`${w}x${h} ${theme}${phone ? ' @iphone' : ''}`, async ({ browser }, info) => {
      test.skip(phone !== info.project.name.includes('iphone'), 'phones run in WebKit, desktops in Chromium');
      const tag = `${w}x${h}_${theme}`;
      const night = theme === 'night';
      const opts = phone ? { viewport: { width: w, height: h }, deviceScaleFactor: 3, isMobile: true, hasTouch: true,
        userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1' }
        : { viewport: { width: w, height: h } };
      const a = await device(browser, opts);
      const b = await device(browser, opts);
      for (const d of [a, b]) await d.page.evaluate((n) => {
        const p = JSON.parse(localStorage.getItem('openpitchai.prefs') || '{}');
        localStorage.setItem('openpitchai.prefs', JSON.stringify({ ...p, night: n }));
      }, night);
      const { page } = a;
      await page.reload();

      // Start screen, empty, then with a library.
      await shot(page, `${tag}_01_start_empty`);
      await importExample(page, 'session-with-rondo-and-full-pitch.openpitchai');
      await shot(page, `${tag}_03_session_overview`);
      await importExample(page);
      await shot(page, `${tag}_04_editor_ladder`);
      await page.goto('/#/');
      await expect(page.locator('.lib-grid')).toBeVisible();
      await shot(page, `${tag}_02_start_library`);

      // Editor on the full-pitch exercise from the session (vertical 11v11): "Turn to fit" where it helps.
      await page.locator('.lib-grid .lib-row').filter({ hasText: 'Tuesday build-up' }).click();
      await page.getByRole('button', { name: /Open exercise 2: 11v11 shape/ }).click();
      await expect(page.locator('canvas.board')).toBeVisible();
      await shot(page, `${tag}_05_editor_full_pitch`);
      await page.locator('.pitch-chip').first().click();
      await shot(page, `${tag}_06_pitch_sheet`);
      await page.keyboard.press('Escape');

      // Team: create, invite (QR + PIN), a coach joins, shares, the library and a read-only view.
      await page.goto('/#/');
      const link = await createTeam(page, 'U12 coaches', 'Coach Deng');
      await page.locator('#make-pin').click();
      await expect(page.locator('#pin-digits')).toBeVisible();
      await shot(page, `${tag}_07_team_invite_qr_pin`);
      await importExample(b.page);
      await b.page.goto('/#/');
      await joinByLink(b.page, link, 'Coach Akol');
      await teamTab(b.page, 'Library').click();
      await b.page.locator('#share-from-library').click();
      await b.page.getByRole('button', { name: /10.30 Sequential Passing Ladder/ }).click();
      await teamTab(page, 'Library').click();
      await page.locator('#share-from-library').click();
      await page.getByRole('button', { name: /Tuesday build-up/ }).click();
      await expect(page.getByRole('button', { name: /by Coach Akol/ })).toBeVisible({ timeout: 30_000 });
      await shot(page, `${tag}_08_team_library`);
      await teamTab(page, /Coaches/).click();
      await expect(page.getByText('Coach Akol')).toBeVisible();
      await shot(page, `${tag}_09_team_coaches`);
      await teamTab(page, 'Library').click();
      await page.getByRole('button', { name: /by Coach Akol/ }).click();
      await expect(page.getByRole('button', { name: 'Copy to my work' })).toBeVisible();
      await shot(page, `${tag}_10_team_item_read_only`);

      // Join by PIN: the joining side waits; the inviting side sees the name and safety code and decides.
      const sid = new URLSearchParams(new URL(link).hash.slice(1)).get('s');
      await page.goto(`/#/team/${sid}/invite`);
      if (!(await page.locator('#pin-digits').isVisible())) await page.locator('#make-pin').click();
      const digits = (await page.locator('#pin-digits').innerText()).replace(/\D/g, '');
      await b.page.goto('/#/join');
      await teamTab(b.page, 'Enter PIN').click();
      await shot(b.page, `${tag}_11_join_pin`);
      await b.page.getByLabel('6-digit PIN').fill(digits);
      await b.page.locator('#pin-join').click();
      await expect(b.page.locator('#pin-waiting')).toBeVisible();
      await b.page.locator('#pin-waiting').scrollIntoViewIfNeeded();
      await shot(b.page, `${tag}_13_join_waiting_for_approval`);
      await expect(page.locator('#request-name')).toBeVisible({ timeout: 20_000 });
      await page.locator('#join-request').scrollIntoViewIfNeeded();
      await shot(page, `${tag}_14_team_join_request`);
      await page.locator('#pin-deny').click();
      await expect(b.page.locator('#join-error')).toBeVisible({ timeout: 30_000 });
      await b.page.locator('#join-error').scrollIntoViewIfNeeded();
      await shot(b.page, `${tag}_15_join_denied`);
      // An admin who leaves hands over first.
      await page.locator('#team-menu').click();
      await page.getByRole('menuitem', { name: 'Leave team' }).click();
      await expect(page.getByRole('dialog').getByRole('radio', { name: 'Coach Akol' })).toBeVisible();
      await shot(page, `${tag}_16_team_hand_over`);
      await page.getByRole('dialog').getByRole('button', { name: 'Cancel' }).click();
      await page.goto('/#/devices');
      await page.locator('#pair-create').click();
      await expect(page.locator('.qr-card[data-link]')).toBeVisible();
      await shot(page, `${tag}_12_link_devices`);
      await a.ctx.close(); await b.ctx.close();
    });
  }
}
