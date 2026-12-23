// Port of HelpContentTest.kt and SampleNeverSyncsTest.kt: the guide's copy, the topic ids the UI opens, search, the
// welcome gate, and "a sample never reaches IndexedDB or the sync outbox unless it is kept".
import 'fake-indexeddb/auto';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { RAW_HELP, HELP, HelpIds, WelcomeGate, forWeb, searchTopics, topicById, type RawHelp } from '../src/help/content';
import { HELP_ART_KEYS, helpCamera, helpGraphic } from '../src/help/art';
import { HelpSamples, SAMPLE_ID_PREFIX, Sandbox, buildSample, isSampleId, keptTitle } from '../src/help/samples';
import { itemCount } from '../src/model/ops';
import { tidy, tidyChanged } from '../src/model/tidy';
import { toG } from '../src/model/codec';
import { STORES, getAll, openDb, useDatabase } from '../src/store/db';
import { SampleNotSavedError, getRecord, listLibrary, onLocalSave, saveRecord, type LibraryRecord } from '../src/store/library';
import type { Exercise } from '../src/model/types';

const sentences = (t: string) => t.split(/(?<=[.!?])\s+/).filter((s) => s.trim()).length;

describe('the topics the UI opens exist in docs/help-content.json (HelpContentTest.everyTopicTheUiNamesExists)', () => {
  it('every id, in the guide order', () => {
    for (const id of HelpIds.ALL) expect(topicById(id), `no topic "${id}"`).toBeDefined();
    expect(HELP.topics.map((t) => t.id)).toEqual([...HelpIds.ALL]);
    expect(topicById(HelpIds.FROM_EDITOR)).toBeDefined();
    expect(HelpIds.FROM_EDITOR).toBe('drawing');
  });

  it('the Try it samples are the same four as Android, each owned by a topic', () => {
    const withSample = Object.fromEntries(HELP.topics.filter((t) => t.trySample).map((t) => [t.id, t.trySample]));
    expect(withSample).toEqual({ drawing: 'drawing-rondo', editing: 'editing-possession', tidy: 'tidy-messy', teams: 'teams-buildout' });
    for (const [key, topic] of Object.entries(HelpSamples.TOPIC)) {
      expect(buildSample(key), key).not.toBeNull();
      expect(topicById(topic)?.trySample).toBe(key);
    }
    expect(buildSample('nope')).toBeNull();
  });

  it('topics are complete, and every picture exists', () => {
    for (const t of HELP.topics) {
      expect(t.title.trim(), `${t.id}: title`).not.toBe('');
      expect(t.summary.trim(), `${t.id}: summary`).not.toBe('');
      expect(HELP_ART_KEYS as readonly string[], `${t.id}: illustration ${t.illustration}`).toContain(t.illustration);
      expect(t.items.length, `${t.id}: items`).toBeGreaterThan(0);
      for (const i of t.items) {
        expect(i.heading.trim(), `${t.id}: heading`).not.toBe('');
        const n = sentences(i.text);
        expect(n >= 2 && n <= 4, `${t.id}/${i.heading}: ${n} sentences, want 2 to 4`).toBe(true);
      }
    }
    expect(new Set(HELP.topics.map((t) => t.id)).size).toBe(HELP.topics.length);
    expect(HELP.welcome.map((c) => c.title)).toEqual(['Draw a drill', 'Plan a session', 'Share with your team']);
    for (const c of HELP.welcome) { expect(HELP_ART_KEYS as readonly string[]).toContain(c.illustration); expect(c.body.trim()).not.toBe(''); }
  });

  it('every picture has something to show and a camera that frames it', () => {
    for (const key of HELP_ART_KEYS) {
      const g = helpGraphic(key);
      if (key !== 'pitch') expect(itemCount(g), `${key} should show something`).toBeGreaterThan(0);
      const tr = helpCamera(g, 300, 180);
      expect(Number.isFinite(tr.k) && tr.k > 0, key).toBe(true);
    }
    // Drawing shows the plain cyan Line under the drill.
    const plain = helpGraphic('drawing').lines.filter((l) => l.hasArrow === false);
    expect(plain.length).toBe(1);
    expect(plain[0].colorHex).toBe('#22D3EE');
  });
});

describe('web wording', () => {
  it('leaves the Android-facing text alone: web fields are extra and optional', () => {
    const stripped = JSON.parse(JSON.stringify(RAW_HELP, (k, v) => (k === 'web' ? undefined : v))) as RawHelp;
    const plain = forWeb(stripped);
    expect(plain.topics.map((t) => t.id)).toEqual(HELP.topics.map((t) => t.id));
    for (const t of plain.topics) for (const i of t.items) { expect(i.heading).toBeTruthy(); expect(i.text).toBeTruthy(); }
    // Every override replaces text of the same item: the shared item count never changes.
    RAW_HELP.topics.forEach((raw, k) => expect(HELP.topics[k].items.length).toBe(raw.items.length + (raw.web?.extraItems?.length ?? 0)));
  });

  it('does not tell a browser user to do phone-only things', () => {
    const phoneOnly = [/on this phone/i, /lift your finger/i, /Share image/, /Generate with AI/, /Connect agent/, /Reset invite code/, /New exercise.*tap/i];
    for (const t of HELP.topics) {
      if (t.id === 'cocoach') continue;
      for (const i of t.items) for (const re of phoneOnly) expect(re.test(i.text), `${t.id}/${i.heading}: ${re}`).toBe(false);
    }
    for (const c of HELP.welcome) expect(/(?<!or )\btap the pitch\b/i.test(c.body)).toBe(false);
  });

  it('Co-Coach says what works on the web and what needs the Android app', () => {
    const t = topicById('cocoach')!;
    expect(t.summary).not.toMatch(/Android/);
    expect(t.items[1].text).toMatch(/inside your browser with no key and no internet/);
    expect(t.items[2].text).toMatch(/forgotten when you close the tab/);
    expect(t.trySample).toBeNull();
    expect(t.items.map((i) => i.text).join(' ')).toMatch(/never put in exports or team sync/);
  });

  it('the web editing topic documents the keyboard', () => {
    expect(topicById('editing')!.items.some((i) => i.heading === 'Keyboard shortcuts')).toBe(true);
    expect(topicById('drawing')!.items.find((i) => i.heading === 'Lines')!.text).toMatch(/Line, Dashed line, Pass, Run, Dribble, Shot and Counter/);
  });
});

describe('search (HelpContentTest.searchFindsTopicsByWordsAnywhere)', () => {
  const all = HELP.topics;
  it('finds topics by words anywhere, title first', () => {
    expect(searchTopics(all, '  ')).toEqual(all);
    expect(searchTopics(all, 'safety code')[0].id).toBe('teams');
    expect(searchTopics(all, 'fingerprint')[0].id).toBe('look');
    expect(searchTopics(all, 'tidy')[0].id).toBe('tidy');
    expect(searchTopics(all, 'fingerprint offside')).toEqual([]);
    expect(searchTopics(all, 'zzzz')).toEqual([]);
    expect(searchTopics(all, 'OLLAMA').map((t) => t.id)).toContain('cocoach');
    expect(searchTopics(all, 'offside')[0].id).toBe('drawing');
    expect(searchTopics(all, 'shortcut').map((t) => t.id)).toContain('editing');
  });
});

describe('the welcome gate (WelcomeGate.decide)', () => {
  it('a truly fresh profile sees the cards', () => expect(WelcomeGate.decide(false, 0)).toBe('SHOW'));
  it('an existing profile with items never does: the flag is set silently', () => expect(WelcomeGate.decide(false, 3)).toBe('MARK_SEEN_SILENTLY'));
  it('once seen, never again', () => {
    expect(WelcomeGate.decide(true, 0)).toBe('ALREADY_SEEN');
    expect(WelcomeGate.decide(true, 5)).toBe('ALREADY_SEEN');
  });
});

describe('samples', () => {
  it('carry the sample- id and the "Sample: " title, and the Tidy sample really needs tidying', () => {
    for (const key of HelpSamples.ALL) {
      const ex = buildSample(key)!;
      expect(isSampleId(ex.id)).toBe(true);
      expect(ex.id).toBe(SAMPLE_ID_PREFIX + key);
      expect(ex.title!.startsWith('Sample: ')).toBe(true);
      expect(itemCount(toG(ex.graphic)), key).toBeGreaterThan(5);
    }
    expect(tidyChanged(tidy(toG(buildSample('tidy-messy')!.graphic)))).toBe(true);
    // Each call builds a fresh copy.
    expect(buildSample('drawing-rondo')!.graphic.players![0].id).not.toBe(buildSample('drawing-rondo')!.graphic.players![0].id);
    expect(keptTitle('Sample: 5v2 rondo')).toBe('5v2 rondo');
    expect(keptTitle(undefined)).toBe('Untitled exercise');
  });
});

describe('a sample never reaches IndexedDB or the sync outbox unless it is kept (SampleNeverSyncsTest)', () => {
  let saved: LibraryRecord[];
  let off = () => {};
  afterEach(() => off());
  beforeEach(async () => {
    useDatabase('help-' + Math.random().toString(36).slice(2));
    await openDb();
    saved = [];
    off = onLocalSave((r) => saved.push(r));
  });
  const state = async () => ({ lib: await listLibrary(), outbox: await getAll(STORES.outbox) });

  it('refuses to save a sample, in the library and in a session', async () => {
    const ex = buildSample('drawing-rondo')!;
    await expect(saveRecord('exercise', ex)).rejects.toBeInstanceOf(SampleNotSavedError);
    await expect(saveRecord('session', { id: 's1', exercises: [ex] })).rejects.toBeInstanceOf(SampleNotSavedError);
    expect(await getRecord(ex.id)).toBeUndefined();
    expect((await state()).lib).toEqual([]);
    expect(saved).toEqual([]);
  });

  it('editing a sample touches nothing', async () => {
    const sb = new Sandbox(buildSample('tidy-messy')!, (e) => saveRecord('exercise', e));
    sb.edited({ ...sb.current, title: 'Sample: edited', graphic: { ...sb.current.graphic, players: [] } });
    sb.edited({ ...sb.current, durationMinutes: 99 });
    const s = await state();
    expect(s.lib).toEqual([]);
    expect(s.outbox).toEqual([]);
    expect(saved).toEqual([]);
    expect(sb.current.durationMinutes).toBe(99);
    expect(sb.kept).toBeNull();
  });

  it('Keep a copy saves one new ordinary exercise, once', async () => {
    const sb = new Sandbox(buildSample('drawing-rondo')!, (e) => saveRecord('exercise', e));
    sb.edited({ ...sb.current, setupNotes: 'my note', parentExerciseId: 'x', updatedAt: '2026-01-01T00:00:00.000Z', authorId: 'someone' });
    const copy = await sb.keep();
    expect(isSampleId(copy.id)).toBe(false);
    expect(copy.id).not.toBe(sb.sample.id);
    expect(copy.title).toBe('5v2 rondo');
    expect(copy.setupNotes).toBe('my note');
    expect(copy.parentExerciseId).toBeUndefined();
    expect(copy.authorId).toBeUndefined();
    const s = await state();
    expect(s.lib.length).toBe(1);
    expect((s.lib[0].data as Exercise).id).toBe(copy.id);
    expect(saved.map((r) => r.id)).toEqual([copy.id]);
    expect(sb.kept).toEqual(copy);
  });
});
