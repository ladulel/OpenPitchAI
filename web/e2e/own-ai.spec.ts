// "Connect your AI" with made-up keys and mocked providers: no real provider is ever called.
import { readFileSync } from 'node:fs';
import { expect, test, type Page, type Route, type TestInfo } from '@playwright/test';
import { ctxOpts, device } from './helpers';

const REPLY = readFileSync(new URL('../../app/src/test/resources/fixtures/drill_reply.json', import.meta.url), 'utf8');
const KEY = 'sk-made-up-1234';
const CORS = { 'access-control-allow-origin': '*', 'access-control-allow-headers': '*' };
// Without this, WebKit sends a page's requests through the service worker, past the mocks and on to the real provider.
const opts = (info: TestInfo) => ({ ...ctxOpts(info.project.use), serviceWorkers: 'block' as const });
const json = (r: Route, body: unknown, status = 200) => r.fulfill({ status, headers: CORS, contentType: 'application/json', body: JSON.stringify(body) });
const bar = (page: Page) => page.getByLabel('Ask Co-Coach for a drill or a change');
const ask = async (page: Page, text: string) => { await bar(page).fill(text); await page.getByRole('button', { name: 'Send to Co-Coach' }).click(); };
const suggestion = (page: Page) => page.getByRole('group', { name: 'Co-Coach suggestion' });
const sheet = (page: Page) => page.getByRole('dialog', { name: 'Connect your AI' });
const open = (page: Page) => page.getByRole('button', { name: /^Connect your AI\. Now:/ }).click();
const stored = (page: Page) => page.evaluate(() => ({ local: JSON.stringify({ ...localStorage }), session: JSON.stringify({ ...sessionStorage }) }));

test('own AI: connect, draw, ask, stop, and the key stays in the tab @iphone', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, opts(info));
  const leaks: string[] = [];
  page.on('request', (r) => { if (!r.url().startsWith('https://api.openai.com/') && (r.url() + JSON.stringify(r.headers()) + (r.postData() ?? '')).includes(KEY)) leaks.push(r.url()); });
  let bodies: any[] = [], hold = false, bad = true;
  await page.route('https://api.openai.com/**', async (r) => {
    if (r.request().method() === 'OPTIONS') return r.fulfill({ status: 204, headers: CORS });
    expect(r.request().headers().authorization).toBe(`Bearer ${KEY}`);
    if (r.request().url().endsWith('/models')) return bad ? json(r, { error: { message: `Incorrect key ${KEY}` } }, 401) : json(r, { data: [{ id: 'gpt-made-up' }, { id: 'whisper-1' }] });
    bodies.push(r.request().postDataJSON());
    if (hold) return; // never answers
    const chat = bodies.length > 1;
    return json(r, { choices: [{ finish_reason: 'stop', message: { content: chat ? '{"actionType":"CHAT_ONLY","message":"Because it teaches support angles."}' : REPLY } }] });
  });

  await page.getByRole('button', { name: 'New exercise' }).click();
  await open(page);
  await sheet(page).getByRole('radio', { name: 'OpenAI' }).click();
  await expect(sheet(page).getByRole('button', { name: 'Connect', exact: true })).toBeDisabled();
  await sheet(page).locator('#ai-key').fill(KEY);
  await sheet(page).getByRole('button', { name: 'Check key' }).click();
  await expect(sheet(page).getByRole('status')).toContainText('did not accept the key');
  await expect(sheet(page).getByRole('status')).not.toContainText(KEY);
  bad = false;
  await sheet(page).getByRole('button', { name: 'Check key' }).click();
  await expect(sheet(page).getByRole('status')).toContainText('The key works. 1 model to choose from.');
  await sheet(page).locator('#ai-model').selectOption('gpt-made-up');
  await sheet(page).getByRole('button', { name: 'Connect', exact: true }).click();
  await expect(sheet(page)).toHaveCount(0);

  await ask(page, 'something with four attackers');
  await expect(suggestion(page)).toContainText('OpenAI · gpt-made-up');
  await expect(suggestion(page)).toContainText('A 4v2 rondo');
  await suggestion(page).getByRole('button', { name: 'Accept' }).click();
  await ask(page, 'why this one?');
  await expect(page.locator('.co-reply')).toContainText('support angles');
  expect(bodies[1].messages.map((m: any) => m.role)).toEqual(['system', 'user', 'assistant', 'user']);
  expect(JSON.stringify(bodies)).not.toContain(KEY);

  hold = true;
  await ask(page, 'one more');
  await page.getByRole('button', { name: 'Stop' }).click();
  await expect(page.getByRole('button', { name: 'Send to Co-Coach' })).toBeVisible();
  await expect(suggestion(page)).toHaveCount(0);

  const s = await stored(page);
  expect(s.local).not.toContain(KEY);
  expect(s.session).toContain(KEY);
  expect(await page.evaluate(async () => { // nor in the drills saved on the device
    const out: string[] = [];
    for (const { name } of await indexedDB.databases()) await new Promise<void>((done) => {
      const q = indexedDB.open(name!);
      q.onsuccess = () => { const db = q.result, names = [...db.objectStoreNames]; if (!names.length) return done(); const t = db.transaction(names); names.forEach((n) => { const g = t.objectStore(n).getAll(); g.onsuccess = () => out.push(JSON.stringify(g.result)); }); t.oncomplete = () => { db.close(); done(); }; };
    });
    return out.join();
  })).not.toContain(KEY);
  expect(leaks).toEqual([]);

  // A new tab of the same browser does not have the key: the offline engine answers and says why.
  const again = await ctx.newPage();
  await again.goto(page.url());
  await ask(again, '5v2 rondo, 15x15');
  await expect(suggestion(again)).toContainText('key is no longer in this browser');
  await ctx.close();
});

test('own AI: remember on this device, remove the key, back to offline', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, opts(info));
  await page.route('https://generativelanguage.googleapis.com/**', (r) => json(r, { models: [{ name: 'models/gem', displayName: 'Gem', supportedGenerationMethods: ['generateContent'] }] }));
  await page.getByRole('button', { name: 'New exercise' }).click();
  await open(page);
  await sheet(page).getByRole('radio', { name: 'Google Gemini' }).click();
  await sheet(page).locator('#ai-key').fill(KEY);
  await sheet(page).getByRole('button', { name: 'Check key' }).click();
  await sheet(page).locator('#ai-model').selectOption('gem');
  await sheet(page).getByLabel('Remember the key on this device').check();
  await sheet(page).getByRole('button', { name: 'Connect', exact: true }).click();
  expect((await stored(page)).local).toContain(KEY);
  await open(page);
  await expect(sheet(page)).toContainText('saved, ends in 1234');
  await sheet(page).getByRole('button', { name: 'Remove key' }).click();
  expect(JSON.stringify(await stored(page))).not.toContain(KEY);
  await sheet(page).getByRole('radio', { name: 'Offline engine' }).click();
  await sheet(page).getByRole('button', { name: 'Use offline engine' }).click();
  await expect(page.getByRole('button', { name: 'Connect your AI. Now: Offline engine' })).toBeVisible();
  await ctx.close();
});

test('own AI: Claude streams a drill through its SDK @iphone', async ({ browser }, info) => {
  const { ctx, page } = await device(browser, opts(info));
  let sent: any = null, refuse = false;
  await page.route('https://api.anthropic.com/**', (r) => {
    if (r.request().method() === 'OPTIONS') return r.fulfill({ status: 204, headers: CORS });
    expect(r.request().headers().authorization).toBe(`Bearer ${KEY}`);
    if (r.request().url().includes('/v1/models')) return json(r, { data: [{ type: 'model', id: 'claude-opus-5-6', display_name: 'Claude Opus 5.6', created_at: '2026-01-01T00:00:00Z' }], has_more: false, first_id: null, last_id: null });
    sent = r.request().postDataJSON();
    const ev = (o: any) => `event: ${o.type}\ndata: ${JSON.stringify(o)}\n\n`;
    return r.fulfill({ headers: CORS, contentType: 'text/event-stream', body: [
      { type: 'message_start', message: { id: 'msg_1', type: 'message', role: 'assistant', model: 'claude-opus-5-6', content: [], stop_reason: null, stop_sequence: null, usage: { input_tokens: 1, output_tokens: 1 } } },
      ...(refuse ? [] : [{ type: 'content_block_start', index: 0, content_block: { type: 'text', text: '' } }, { type: 'content_block_delta', index: 0, delta: { type: 'text_delta', text: REPLY } }, { type: 'content_block_stop', index: 0 }]),
      { type: 'message_delta', delta: { stop_reason: refuse ? 'refusal' : 'end_turn', stop_sequence: null }, usage: { output_tokens: 9 } }, { type: 'message_stop' },
    ].map(ev).join('') });
  });
  await page.getByRole('button', { name: 'New exercise' }).click();
  await open(page);
  await sheet(page).getByRole('radio', { name: 'Anthropic Claude' }).click();
  await sheet(page).locator('#ai-key').fill(KEY);
  await sheet(page).getByRole('button', { name: 'Check key' }).click();
  await expect(sheet(page).getByRole('status')).toContainText('The key works');
  await expect(sheet(page).locator('#ai-model')).toHaveValue('claude-opus-5-6');
  await sheet(page).getByRole('radio', { name: 'High' }).click();
  await sheet(page).getByRole('button', { name: 'Connect', exact: true }).click();
  await ask(page, 'a small rondo');
  await expect(suggestion(page)).toContainText('Claude · Opus 5.6');
  expect(sent).toMatchObject({ model: 'claude-opus-5-6', stream: true, output_config: { effort: 'high' }, fallbacks: 'default' });
  await suggestion(page).getByRole('button', { name: 'Reject' }).click();
  refuse = true;
  await ask(page, 'something odd');
  await expect(page.locator('.co-reply')).toContainText('declined this request');
  await expect(bar(page)).toHaveValue('something odd');
  if (process.env.SHOTS) for (const night of [false, true]) {
    await page.evaluate((n) => localStorage.setItem('openpitchai.prefs', JSON.stringify({ ...JSON.parse(localStorage.getItem('openpitchai.prefs') || '{}'), night: n })), night);
    await page.goto('/');
    await page.reload();
    await page.getByRole('button', { name: 'New exercise' }).click();
    await open(page);
    await page.waitForTimeout(600);
    await sheet(page).locator('#ai-model').scrollIntoViewIfNeeded();
    await page.screenshot({ path: `${process.env.SHOTS}/ai-${info.project.name}-${night ? 'night' : 'day'}.png` });
    await sheet(page).getByRole('button', { name: 'Cancel' }).click();
  }
  await ctx.close();
});
