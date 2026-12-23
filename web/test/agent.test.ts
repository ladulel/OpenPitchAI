// The coach's own AI: replies are never trusted (AgentProtocolTest.kt), and the key goes only where it belongs.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { readFileSync } from 'node:fs';
import { ask, friendly, interpret, listModels, plainBody, readModels, readPlain } from '../src/cocoach/agent';
import { alternate, takesEffort } from '../src/cocoach/claude';
import { badge, connect, connection, goOffline, isRemembered, keyFor, prettyModel, removeKey } from '../src/cocoach/connection';
import { respond } from '../src/cocoach/engine';
import { applyPatch, decodeReply, extractJson } from '../src/cocoach/protocol';
import { liveContext, REPLY_SCHEMA, systemPrompt } from '../src/cocoach/prompt';
import { blankG } from '../src/model/blank';
import { fileOf, fromG, validate } from '../src/model/codec';
import type { Exercise, G } from '../src/model/types';

const REPLY = readFileSync(new URL('../../app/src/test/resources/fixtures/drill_reply.json', import.meta.url), 'utf8');
const valid = (g: G) => expect(validate(fileOf.exercise({ id: 'x', graphic: fromG(g) }))).toEqual([]);
const rondo = (): G => { const o = respond('5v2 rondo in a 15x15 yard square', blankG('HALF_PITCH', false)); if (o.kind === 'CHAT_ONLY') throw new Error(); return o.graphic; };
const meta: Exercise = { id: 'live-1', title: 'Mine', authorId: 'member-7', updatedAt: '2026-01-01T00:00:00Z', graphic: { pitch: 'HALF_PITCH' } };

class Mem { m = new Map<string, string>(); getItem(k: string) { return this.m.get(k) ?? null; } setItem(k: string, v: string) { this.m.set(k, v); } removeItem(k: string) { this.m.delete(k); } }
let local: Mem, session: Mem;
beforeEach(() => { local = new Mem(); session = new Mem(); vi.stubGlobal('localStorage', local); vi.stubGlobal('sessionStorage', session); });
afterEach(() => vi.unstubAllGlobals());

describe('reading a reply', () => {
  it('repairs a messy reply instead of rejecting it', () => {
    const r = decodeReply(`Sure! {not json} Here's the drill:
      \`\`\`json
      {"mode": "exercise", "reply": "Rondo {with braces} in text", "exercise": {"title": "R", "durationMinutes": 900, "extra": 1,
        "graphic": {"pitch": "blank grass", "players": [{"x": 500, "y": 500, "team": "home"}, {"x": "520", "y": 2000, "team": "away", "label": 9},
          {"x": 1, "y": 1, "team": "striker", "label": "x"}, {"id": "dup", "x": 300, "y": 300, "team": "HOME", "label": "2"}, {"id": "dup", "x": 700, "y": 300, "team": "HOME", "label": "3"}],
         "equipment": [{"type": "ball", "x": 500, "y": 520, "attachedToPlayerId": "ghost"}, {"type": "cone", "x": 10, "y": 10, "colorHex": "orange"}],
         "lines": [{"style": "solid pass", "startX": 500, "startY": 500, "endX": 520, "endY": 900}]}}}
      \`\`\` Let me know!`)!;
    expect(r).toMatchObject({ kind: 'EXERCISE', message: 'Rondo {with braces} in text', dropped: 1 });
    const { graphic: g, details } = r.exercise!;
    expect(details).toMatchObject({ title: 'R', durationMinutes: 300 });
    expect(g.pitch).toBe('BLANK_GRASS');
    expect(g.players.map((p) => p.label)).toEqual(['1', '9', '2', '3']);
    expect(g.players[1].y).toBe(1000);
    expect(new Set(g.players.map((p) => p.id)).size).toBe(4);
    expect(g.equipment[0].attachedToPlayerId).toBeUndefined();
    expect(g.equipment[1].colorHex).toBeUndefined();
    valid(g);
  });
  it('a declared kind must be backed by its payload', () => {
    expect(decodeReply('{"actionType":"EXERCISE","message":"oops"}')!.kind).toBe('CHAT_ONLY');
    expect(decodeReply('{"actionType":"PATCH","message":"x","patch":{}}')!.kind).toBe('CHAT_ONLY');
    expect(decodeReply('{"message":"x","exercise":{"graphic":{"pitch":"HALF_PITCH"}}}')!.kind).toBe('EXERCISE');
    for (const bad of ['no json here', '{ broken', '', '{"a": {"b": 1}']) expect(extractJson(bad)).toBeNull();
    for (const odd of ['{"exercise":[],"patch":7}', '{"exercise":{"graphic":{"players":"x","lines":[null,3]}}}', '{"patch":{"update":[null,{"id":1}],"add":null,"headcount":"many"}}']) expect(decodeReply(odd)).not.toBeNull();
  });
  it('a patch moves, removes, adds and re-balances', () => {
    const base = rondo(), carrier = base.players.find((p) => p.team === 'HOME')!, defender = base.players.find((p) => p.team === 'AWAY')!, clash = base.players[1].id;
    const r = decodeReply(JSON.stringify({ actionType: 'PATCH', message: 'm', patch: {
      remove: [defender.id, 'nope'], update: [{ id: carrier.id, x: 520, y: 700 }], tidy: false, headcount: 0,
      add: { players: [{ id: clash, x: 500, y: 500, team: 'NEUTRAL' }], equipment: [{ id: 'nb', type: 'BALL', x: 505, y: 505, attachedToPlayerId: clash }] } } }))!;
    const g = applyPatch(base, r.patch!);
    expect(g.players.some((p) => p.id === defender.id)).toBe(false);
    expect(g.players.find((p) => p.id === carrier.id)).toMatchObject({ x: 520, y: 700 });
    const neutral = g.players.find((p) => p.team === 'NEUTRAL')!;
    expect(neutral.id).not.toBe(clash);
    expect(g.equipment.find((e) => e.id === 'nb')!.attachedToPlayerId).toBe(neutral.id);
    valid(g);
    expect(applyPatch(base, { ...r.patch!, remove: [], moves: [], add: { players: [], equipment: [], lines: [], zones: [], labels: [] }, headcount: 9, tidy: true }).players).toHaveLength(9);
  });
  it('becomes a suggestion, and plain prose becomes a chat answer', () => {
    const live = { ...blankG('HALF_PITCH', false), displayUnit: 'METERS' as const };
    const o = interpret(REPLY, live, 'Claude · Opus 5.6');
    if (o.kind !== 'EXERCISE') throw new Error(o.kind);
    expect(o).toMatchObject({ source: 'Claude · Opus 5.6', details: { title: '4v2 Rondo' } });
    expect(o.graphic.players).toHaveLength(6);
    expect(o.graphic.displayUnit).toBe('METERS');
    valid(o.graphic);
    expect(interpret('Just talk.', live, 's')).toMatchObject({ kind: 'CHAT_ONLY', message: 'Just talk.' });
  });
});

describe('what the AI is told', () => {
  it('carries the contract, the geometry, the dictionary and the drill, but not who made it', () => {
    const s = systemPrompt(), live = liveContext(meta, rondo());
    for (const must of ['REPLY CONTRACT', 'Third-man', 'SHOT', 'PLAIN LINE', 'unitsPerYard 25', 'U5']) expect(s).toContain(must);
    expect(s).not.toMatch(/undefined|NaN|\[object/);
    expect(live).toContain('"id":"live-1"');
    expect(live).not.toMatch(/member-7|updatedAt/);
  });
  it('the schema closes every object and avoids keywords providers reject', () => {
    const walk = (n: any) => { if (!n || typeof n !== 'object') return; if (n.type === 'object') { expect(n.additionalProperties).toBe(false); for (const r of n.required) expect(n.properties).toHaveProperty(r); } Object.values(n).forEach(walk); };
    walk(REPLY_SCHEMA);
    expect(JSON.stringify(REPLY_SCHEMA)).not.toMatch(/nullable|minimum|maximum|maxItems|maxLength/);
  });
  it('shapes the conversation for each provider', () => {
    const r = { system: 'S', live: 'L', history: [{ fromCoach: true, text: 'a' }, { fromCoach: false, text: 'b' }], prompt: 'c' };
    expect((plainBody('OPENAI', 'm', r) as any).messages.map((m: any) => m.role)).toEqual(['system', 'user', 'assistant', 'user']);
    expect((plainBody('GEMINI', 'm', r) as any).contents.map((m: any) => m.role)).toEqual(['user', 'model', 'user']);
    expect(alternate([{ fromCoach: false, text: 'x' }, { fromCoach: true, text: 'a' }, { fromCoach: true, text: 'b' }, { fromCoach: false, text: 'c' }, { fromCoach: true, text: 'd' }]))
      .toEqual([{ fromCoach: true, text: 'a\n\nb' }, { fromCoach: false, text: 'c' }]);
    expect(['claude-opus-5-6', 'claude-haiku-4-5', 'claude-opus-4-6'].map(takesEffort)).toEqual([true, false, false]);
  });
});

describe('the key', () => {
  it('lives in the tab by default, on the device only when asked, and can be removed', () => {
    connect({ provider: 'OPENAI', model: 'gpt-x', effort: 'medium' }, 'sk-secret', false);
    expect([...local.m.values()].join()).not.toContain('sk-secret');
    expect(keyFor('OPENAI')).toBe('sk-secret');
    connect({ provider: 'OPENAI', model: 'gpt-x', effort: 'medium' }, 'sk-secret', true);
    expect(session.m.size).toBe(0);
    expect(isRemembered('OPENAI')).toBe(true);
    connect({ provider: 'OPENAI', model: 'gpt-x', effort: 'medium' }, 'sk-secret', false); // unticking takes it off the device
    expect(isRemembered('OPENAI')).toBe(false);
    removeKey('OPENAI');
    expect(keyFor('OPENAI')).toBeNull();
    goOffline();
    expect(connection()).toBeNull();
    local.setItem('openpitchai.ai', '{"provider":"EVIL","model":"m"}');
    expect(connection()).toBeNull();
  });
  it('goes in a header to its own provider only, never in the address', async () => {
    const calls: [string, RequestInit][] = [];
    vi.stubGlobal('fetch', async (u: string, i: RequestInit) => { calls.push([u, i]); return new Response(JSON.stringify({ data: [], models: [] })); });
    for (const [p, host] of [['OPENAI', 'api.openai.com'], ['GEMINI', 'generativelanguage.googleapis.com'], ['OPENROUTER', 'openrouter.ai']] as const) {
      calls.length = 0;
      expect(await listModels(p, 'k-1')).toEqual({ models: [] });
      for (const [u, i] of calls) { expect(new URL(u).host).toBe(host); expect(u).not.toContain('k-1'); expect(JSON.stringify(i.headers)).toContain('k-1'); }
    }
  });
});

describe('asking', () => {
  const conn = { provider: 'OPENAI', model: 'gpt-x', effort: 'medium' } as const;
  const go = (prompt: string, signal = new AbortController().signal) => ask(prompt, conn, 'k', () => ({ meta, graphic: blankG('HALF_PITCH', false) }), [], signal);
  const answer = (status: number, body: unknown) => vi.stubGlobal('fetch', async () => new Response(JSON.stringify(body), { status }));

  it('draws the reply, and falls back to the offline engine without a network', async () => {
    answer(200, { choices: [{ message: { content: REPLY }, finish_reason: 'stop' }] });
    expect(await go('4v2')).toMatchObject({ kind: 'EXERCISE', source: 'OpenAI · gpt-x' });
    vi.stubGlobal('fetch', async () => { throw new TypeError('offline'); });
    const drawn = await go('5v2 rondo, 15x15');
    expect(drawn).toMatchObject({ kind: 'EXERCISE' });
    expect((drawn as any).note).toContain("Couldn't reach OpenAI");
    expect((drawn as any).source).toBeUndefined();
    expect(await go('Why rondos?')).toMatchObject({ kind: 'CHAT_ONLY', failed: true });
  });
  it('explains failures in plain words and never repeats a rejected key', async () => {
    answer(401, { error: { message: 'Incorrect API key provided: sk-abc***' } });
    const out = await go('x');
    expect(out).toMatchObject({ failed: true });
    expect(out!.message).toContain('did not accept the key');
    expect(out!.message).not.toContain('sk-abc');
    answer(429, { error: { message: 'Quota reached.' } });
    expect((await go('x'))!.message).toBe('OpenAI: Quota reached.');
    expect(friendly('GEMINI', 'MODEL', 'No such model.')).toContain('Pick another model');
  });
  it('a stopped request says nothing', async () => {
    const stop = new AbortController();
    vi.stubGlobal('fetch', (_: string, i: RequestInit) => new Promise((_ok, no) => i.signal!.addEventListener('abort', () => no(new Error('aborted')))));
    const p = go('5v2 rondo', stop.signal);
    stop.abort();
    expect(await p).toBeNull();
  });
  it('reads each provider’s endings and model lists', () => {
    expect(readPlain('GEMINI', { promptFeedback: { blockReason: 'SAFETY' } })).toHaveProperty('refused');
    expect(readPlain('GEMINI', { candidates: [{ finishReason: 'STOP', content: { parts: [{ text: 'hm', thought: true }, { text: '{}' }] } }] })).toEqual({ text: '{}' });
    expect(readPlain('OPENAI', { choices: [{ finish_reason: 'length', message: { content: '{' } }] })).toMatchObject({ failed: 'TRUNCATED' });
    expect(readPlain('OPENAI', {})).toMatchObject({ failed: 'SERVER' });
    expect(readModels('OPENAI', { data: [{ id: 'gpt-x' }, { id: 'whisper-1' }] })).toEqual([{ id: 'gpt-x', label: 'gpt-x' }]);
    expect(readModels('GEMINI', { models: [{ name: 'models/g', displayName: 'G', supportedGenerationMethods: ['generateContent'] }, { name: 'models/e' }] })).toEqual([{ id: 'g', label: 'G' }]);
    expect(prettyModel('anthropic/claude-opus-5-6')).toBe('Opus 5.6');
    expect(badge({ provider: 'ANTHROPIC', model: 'claude-opus-5-6', effort: 'medium' })).toBe('Claude · Opus 5.6');
  });
});
