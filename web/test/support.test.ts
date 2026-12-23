// "Support Future Stars": the donate link and the gentle note's gate. OpenPitchAI stays free; the note is only ever a card.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { RAW_HELP } from '../src/help/content';
import { setPrefs, prefs } from '../src/ui/prefs';
import { SUPPORT, canShowNote, donateUrl, markFirstUse, offerSupportNote, onSupportNote, stopSupportNotes } from '../src/ui/support';

const DAY = 24 * 3600 * 1000;
const URL = 'https://futurestarsjuba.org/donate/';
const T0 = Date.UTC(2027, 0, 10);
const gate = (o: Partial<Parameters<typeof canShowNote>[0]> = {}) => ({ now: T0 + 10 * DAY, firstUseAt: T0, supportNoteAt: 0, supportNoteOff: false, url: URL, ...o });

describe('donateUrl (config.js)', () => {
  it('missing means the default page', () => {
    expect(donateUrl(undefined)).toBe(URL);
    expect(donateUrl({})).toBe(URL);
    expect(donateUrl({ relayUrl: '' })).toBe(URL);
  });
  it('an empty donateUrl hides everything', () => {
    expect(donateUrl({ donateUrl: '' })).toBe('');
    expect(donateUrl({ donateUrl: '   ' })).toBe('');
  });
  it('a custom address is used; anything that is not http(s) is treated as empty', () => {
    expect(donateUrl({ donateUrl: 'https://example.org/give' })).toBe('https://example.org/give');
    expect(donateUrl({ donateUrl: 'javascript:alert(1)' })).toBe('');
    expect(donateUrl({ donateUrl: 'not a url' })).toBe('');
  });
});

describe('canShowNote', () => {
  it('never in the first 3 days after first use, then yes', () => {
    expect(canShowNote(gate({ now: T0 + 1 * DAY }))).toBe(false);
    expect(canShowNote(gate({ now: T0 + 3 * DAY - 1 }))).toBe(false);
    expect(canShowNote(gate({ now: T0 + 3 * DAY }))).toBe(true);
  });
  it('an unknown first use never shows it', () => expect(canShowNote(gate({ firstUseAt: 0 }))).toBe(false));
  it('at most once every 30 days', () => {
    const shown = T0 + 10 * DAY;
    expect(canShowNote(gate({ now: shown + 1 * DAY, supportNoteAt: shown }))).toBe(false);
    expect(canShowNote(gate({ now: shown + 30 * DAY - 1, supportNoteAt: shown }))).toBe(false);
    expect(canShowNote(gate({ now: shown + 30 * DAY, supportNoteAt: shown }))).toBe(true);
  });
  it('"Don\'t show again" is final', () => expect(canShowNote(gate({ supportNoteOff: true, now: T0 + 500 * DAY }))).toBe(false));
  it('never during a sample or Try it', () => expect(canShowNote(gate({ inSample: true }))).toBe(false));
  it('hidden when the donate link is empty', () => expect(canShowNote(gate({ url: '' }))).toBe(false));
  it('uses the shared numbers (3 and 30) from help-content.json', () => {
    expect(SUPPORT.firstUseGraceDays).toBe(3);
    expect(SUPPORT.minDaysBetweenNotes).toBe(30);
  });
});

describe('offerSupportNote', () => {
  beforeEach(() => { vi.useFakeTimers(); setPrefs({ firstUseAt: 0, supportNoteAt: 0, supportNoteOff: false }); });
  afterEach(() => vi.useRealTimers());

  it('markFirstUse records the first day only once', () => {
    markFirstUse(T0);
    markFirstUse(T0 + 5 * DAY);
    expect(prefs().firstUseAt).toBe(T0);
  });

  it('follows the gate over a month, records the time, and tells the card to open', () => {
    const opened = vi.fn();
    const off = onSupportNote(opened);
    markFirstUse(T0);
    expect(offerSupportNote({ now: T0 + 1 * DAY, url: URL, inSample: false })).toBe(false); // first 3 days
    expect(prefs().supportNoteAt).toBe(0);
    expect(offerSupportNote({ now: T0 + 4 * DAY, url: URL, inSample: false })).toBe(true);
    expect(prefs().supportNoteAt).toBe(T0 + 4 * DAY);
    vi.advanceTimersByTime(1000);
    expect(opened).toHaveBeenCalledTimes(1);
    expect(offerSupportNote({ now: T0 + 5 * DAY, url: URL, inSample: false })).toBe(false);  // the next export the same week
    expect(offerSupportNote({ now: T0 + 33 * DAY, url: URL, inSample: false })).toBe(false); // 29 days later
    expect(offerSupportNote({ now: T0 + 34 * DAY, url: URL, inSample: false })).toBe(true);  // 30 days later
    off();
  });

  it('nothing in a sample, nothing with an empty link, and the time is not spent on a refusal', () => {
    markFirstUse(T0);
    expect(offerSupportNote({ now: T0 + 9 * DAY, url: URL, inSample: true })).toBe(false);
    expect(offerSupportNote({ now: T0 + 9 * DAY, url: '', inSample: false })).toBe(false);
    expect(prefs().supportNoteAt).toBe(0);
    expect(offerSupportNote({ now: T0 + 9 * DAY, url: URL, inSample: false })).toBe(true);
  });

  it('"Don\'t show again" stops it for good', () => {
    markFirstUse(T0);
    stopSupportNotes();
    expect(prefs().supportNoteOff).toBe(true);
    expect(offerSupportNote({ now: T0 + 400 * DAY, url: URL, inSample: false })).toBe(false);
  });
});

describe('shared copy (docs/help-content.json, key "support")', () => {
  const s = RAW_HELP.support!;
  it('is there for Android to reuse, with the agreed words', () => {
    expect(s).toBeTruthy();
    for (const k of ['title', 'aboutTitle', 'about', 'aboutLink', 'note', 'supportButton', 'notNowButton', 'dontShowAgain', 'defaultUrl', 'firstUseGraceDays', 'minDaysBetweenNotes']) expect(s).toHaveProperty(k);
    expect(s.about).toBe('OpenPitchAI is free and open source, made by Future Stars, a youth football charity in Juba, South Sudan.');
    expect(s.note).toBe('OpenPitchAI is free, made by Future Stars, a youth football charity in Juba. If it helps your team, consider supporting us.');
    expect(s.supportButton).toBe('Support');
    expect(s.notNowButton).toBe('Not now');
    expect(s.defaultUrl).toBe(URL);
  });
});
