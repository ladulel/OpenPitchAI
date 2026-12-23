// A relay in poll mode (PUSH_MODE=poll, started on :8790): the app must sync by short polling, hold no connection, and
// still make joining and approving feel quick. Every device here points at that relay.
import { expect, test, type Page } from '@playwright/test';
import { POLL_RELAY, createTeam, ctxOpts, device, importExample, joinByLink, teamTab } from './helpers';

const SEES = 6500; // "within about 6 s": a 4 s poll interval, +10 % jitter, plus the request and a render

/** Records everything that would hold a connection open. */
function watchConnections(page: Page) {
  const seen = { ws: 0, sse: 0, held: 0, polls: 0, config: 0 };
  page.on('websocket', () => { seen.ws++; });
  page.on('request', (r) => {
    const u = r.url();
    if (u.includes('/v1/ws')) seen.ws++;
    if (u.includes('/v1/sse') || u.includes('/v1/stream-ticket')) seen.sse++;
    if (u.endsWith('/v1/config')) seen.config++;
    if (u.endsWith('/v1/poll')) { seen.polls++; try { if ((r.postDataJSON()?.wait ?? 0) > 0) seen.held++; } catch { /* no body */ } }
    if (u.includes('/v1/pins/') && u.includes('/answer') && /wait=([1-9])/.test(u)) seen.held++;
  });
  return seen;
}


async function enterPin(b: Page, digits: string, me: string) {
  await b.goto('/#/join');
  await teamTab(b, 'Enter PIN').click();
  await b.getByLabel('Your name, as team mates see it').fill(me);
  await b.getByLabel('6-digit PIN').fill(digits);
  await b.locator('#pin-join').click();
  await expect(b.locator('#pin-waiting')).toBeVisible({ timeout: 20_000 });
}

test('poll relay: team create, PIN join with approval, share; the other browser sees it within about 6 s @iphone', async ({ browser }, info) => {
  const opts = ctxOpts(info.project.use as Record<string, unknown>);
  const a = await device(browser, {}, false, POLL_RELAY);
  const b = await device(browser, opts, false, POLL_RELAY);
  const seenB = watchConnections(b.page);
  await importExample(a.page);
  await a.page.goto('/#/');
  await createTeam(a.page, 'Poll FC', 'Coach Mary');

  // PIN intro and approval
  await a.page.locator('#make-pin').click();
  const digits = (await a.page.locator('#pin-digits').innerText()).replace(/\D/g, '');
  expect(digits).toMatch(/^\d{6}$/);
  await enterPin(b.page, digits, 'Coach Lual');
  await expect(b.page.locator('#pin-waiting')).toContainText('Waiting for approval');
  // The inviter's screen is open and waiting: it follows fast, so the request shows up in a couple of seconds.
  await expect(a.page.locator('#request-name')).toHaveText('Coach Lual wants to join', { timeout: 5000 });
  const sas = (await b.page.locator('#sas-code').innerText()).trim();
  await expect(a.page.locator('#inviter-sas')).toHaveText(sas);
  const approvedAt = Date.now();
  await a.page.locator('#pin-approve').click();
  await expect(b.page.getByRole('heading', { name: 'Poll FC' })).toBeVisible({ timeout: 6000 });
  console.log(`approve to joined: ${Date.now() - approvedAt} ms`);
  await teamTab(a.page, /Coaches/).click();
  await expect(a.page.getByText('Coach Lual')).toBeVisible({ timeout: SEES });

  // Share: the other browser sees it within about 6 s.
  await teamTab(a.page, 'Library').click();
  await a.page.locator('#share-from-library').click();
  const sharedAt = Date.now();
  await a.page.getByRole('button', { name: /10.30 Sequential Passing Ladder/ }).click();
  await expect(b.page.getByRole('button', { name: /Open 10.30 Sequential Passing Ladder by Coach Mary/ })).toBeVisible({ timeout: SEES });
  console.log(`share to visible on the other browser: ${Date.now() - sharedAt} ms`);
  await expect(b.page.getByText(/Up to date · polling/)).toBeVisible();

  // Nothing was ever held: no WebSocket, no stream, no waiting poll.
  expect(seenB.ws).toBe(0);
  expect(seenB.sse).toBe(0);
  expect(seenB.held).toBe(0);
  expect(seenB.polls).toBeGreaterThan(1);
  expect(seenB.config).toBeGreaterThan(0);
  await a.ctx.close(); await b.ctx.close();
});

test('poll relay: join by link, and the team shows both coaches and shared work both ways', async ({ browser }) => {
  const a = await device(browser, {}, false, POLL_RELAY);
  const b = await device(browser, {}, false, POLL_RELAY);
  await importExample(a.page);
  await a.page.goto('/#/');
  const link = await createTeam(a.page, 'Link FC', 'Coach Ana');
  const t0 = Date.now();
  await joinByLink(b.page, link, 'Coach Ben');
  await expect(b.page.getByRole('heading', { name: 'Link FC' })).toBeVisible({ timeout: 8000 });
  console.log(`link join: ${Date.now() - t0} ms`);
  // The inviter learns of the new coach by polling.
  await teamTab(a.page, /Coaches/).click();
  await expect(a.page.getByText('Coach Ben')).toBeVisible({ timeout: SEES });
  // Ben shares; Ana sees it.
  await importExample(b.page);
  await b.page.goto('/#/');
  await b.page.getByRole('button', { name: /Link FC/ }).click();
  await teamTab(b.page, 'Library').click();
  await b.page.locator('#share-from-library').click();
  await b.page.getByRole('button', { name: /10.30 Sequential Passing Ladder/ }).click();
  await teamTab(a.page, 'Library').click();
  await expect(a.page.getByRole('button', { name: /Open 10.30 Sequential Passing Ladder by Coach Ben/ })).toBeVisible({ timeout: SEES });
  await a.ctx.close(); await b.ctx.close();
});

test('poll relay: linked devices sync the library both ways', async ({ browser }) => {
  const pc = await device(browser, {}, false, POLL_RELAY);
  const phone = await device(browser, {}, false, POLL_RELAY);
  const seen = watchConnections(phone.page);
  await importExample(pc.page);
  await pc.page.goto('/#/devices');
  await pc.page.locator('#pair-create').click();
  const link = (await pc.page.locator('.qr-card[data-link]').getAttribute('data-link'))!;
  expect(link).toContain('t=pair');
  await phone.page.goto('/join' + new URL(link).hash);
  await phone.page.locator('#join-confirm').click();
  await expect(phone.page.getByRole('heading', { name: 'Your devices' })).toBeVisible();
  await phone.page.goto('/#/');
  await expect(phone.page.locator('.lib-grid').getByText(/10.30 Sequential Passing Ladder/)).toBeVisible({ timeout: SEES });
  // The PC lists the phone by polling.
  await pc.page.goto('/#/devices');
  await expect(pc.page.locator('.member-row')).toHaveCount(1, { timeout: SEES });
  // The other way: the phone adds a session, the PC gets it.
  await importExample(phone.page, 'session-with-rondo-and-full-pitch.openpitchai');
  await pc.page.goto('/#/');
  await expect(pc.page.locator('.lib-grid').getByText('Tuesday build-up')).toBeVisible({ timeout: SEES });
  await expect(pc.page.getByRole('button', { name: /Linked devices/ })).toBeVisible();
  expect(seen.ws + seen.sse + seen.held).toBe(0);
  await pc.ctx.close(); await phone.ctx.close();
});
