// HelpUi.kt for the web: the "How to use" guide (searchable topics with live pictures), a topic page with Try it,
// and the three welcome cards. Pictures are drawn by the board's own renderer from small generated drills.
import { useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks';
import { HELP, searchTopics, topicById, type HelpTopic } from '../help/content';
import { helpCamera, helpGraphic } from '../help/art';
import { PitchLayout } from '../model/pitch';
import { rendererFor, useHiDpiCanvas } from './art';
import { Icon, ICON, overlayOpen, useFocusFirst, useLayer } from './kit';
import { usePrefs } from './prefs';
import { Header } from './TeamScreens';
import { AboutCard } from './SupportUi';

/** One live picture. [w] and [h] are CSS px; the renderer scale is w / 440 so item art stays small (HelpArt on Android). */
export function HelpPicture(p: { art: string; w: number; h: number; night: boolean; radius?: number }) {
  const { iconStyle } = usePrefs();
  const g = useMemo(() => helpGraphic(p.art), [p.art]);
  const ref = useHiDpiCanvas(p.w, p.h, (c) => {
    // Scale by the narrower side so a wide, short picture does not blow the players up.
    const dp = Math.max(0.35, Math.min(p.w, p.h * 2.4) / 440);
    rendererFor(dp).draw(c, g, PitchLayout.of(g), helpCamera(g, p.w, p.h), { night: p.night, dp, iconStyle, itemScale: 1, rulers: false });
  }, [g, p.night, iconStyle, p.w, p.h]);
  return <canvas ref={ref} class="help-picture" style={{ width: p.w + 'px', height: p.h + 'px', borderRadius: (p.radius ?? 10) + 'px' }} aria-hidden="true" />;
}

/** A picture that takes the width of its container. */
function FluidPicture(p: { art: string; h: number; night: boolean; radius?: number }) {
  const host = useRef<HTMLDivElement>(null);
  const [w, setW] = useState(0);
  useLayoutEffect(() => {
    const el = host.current;
    if (!el) return;
    // clientWidth, not getBoundingClientRect: the welcome dialog is scaled while it animates in.
    setW(el.clientWidth);
    const ro = new ResizeObserver(() => setW(el.clientWidth));
    ro.observe(el);
    return () => ro.disconnect();
  }, []);
  return <div ref={host} class="help-fluid" style={{ height: p.h + 'px' }}>{w > 0 && <HelpPicture art={p.art} w={w} h={p.h} night={p.night} radius={p.radius} />}</div>;
}

/** Esc leaves the guide (one level up), unless a dialog, menu or the welcome cards are open. */
function useEscape(back: () => void) {
  const fn = useRef(back);
  fn.current = back;
  useLayoutEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape' && !e.defaultPrevented && !overlayOpen()) { e.preventDefault(); fn.current(); } };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);
}

export function HelpGuideScreen(p: { night: boolean; onBack: () => void; onOpen: (t: HelpTopic) => void; onWelcome: () => void }) {
  const [q, setQ] = useState('');
  const shown = searchTopics(HELP.topics, q);
  useEscape(() => { if (q) setQ(''); else p.onBack(); });
  return (
    <div class="page help-page">
      <Header title="How to use" sub="Ten short topics" onBack={p.onBack} />
      <div class="page-body"><div class="page-inner">
        <label class="help-search">
          <Icon path={ICON.search} size={22} class="muted" />
          <input type="search" class="t-body-large" value={q} placeholder="Search the guide" aria-label="Search the guide" enterKeyHint="search" autocomplete="off" spellcheck={false}
            onInput={(e) => setQ((e.target as HTMLInputElement).value)}
            onKeyDown={(e) => { if (e.key === 'Escape' && q) { e.preventDefault(); e.stopPropagation(); setQ(''); } }} />
          {q && <button type="button" class="icon-btn" aria-label="Clear search" onClick={() => setQ('')}><Icon path={ICON.close} size={20} /></button>}
        </label>
        {shown.length === 0 ? (
          <div class="empty-card help-none" role="status">
            <p class="t-title-small">Nothing matches “{q.trim()}”</p>
            <p class="t-body-medium muted" style={{ marginTop: '4px' }}>Try a shorter word.</p>
          </div>
        ) : (
          <ul class="help-list" aria-label="Topics">
            {shown.map((t) => (
              <li key={t.id}>
                <button type="button" class="help-card" onClick={() => p.onOpen(t)} data-topic={t.id}>
                  <HelpPicture art={t.illustration} w={84} h={60} night={p.night} />
                  <span class="body">
                    <span class="t-title-medium help-title">{t.title}</span>
                    <span class="t-body-medium muted">{t.summary}</span>
                  </span>
                  <Icon path={ICON.right} size={22} class="muted" />
                </button>
              </li>
            ))}
          </ul>
        )}
        {!q.trim() && <AboutCard />}
        <div class="help-foot"><button type="button" class="text-btn t-label-large" onClick={p.onWelcome}>Show welcome again</button></div>
      </div></div>
    </div>
  );
}

export function HelpTopicScreen(p: { id: string; night: boolean; onBack: () => void; onTry: (sample: string) => void }) {
  const t = topicById(p.id);
  useEscape(p.onBack);
  if (!t) return (
    <div class="page help-page"><Header title="How to use" onBack={p.onBack} />
      <div class="page-body"><div class="page-inner"><div class="empty-card"><p class="t-title-small">That topic is not in the guide.</p></div></div></div></div>
  );
  return (
    <div class="page help-page" data-topic={t.id}>
      <Header title={t.title} onBack={p.onBack} />
      <div class="page-body"><div class="page-inner help-topic">
        <FluidPicture art={t.illustration} h={180} night={p.night} />
        <p class="t-body-large help-summary">{t.summary}</p>
        {t.trySample && (
          <div class="help-try">
            <button type="button" class="filled-btn t-label-large" onClick={() => p.onTry(t.trySample!)}><Icon path={ICON.play} size={20} /><span>Try it</span></button>
            <span class="t-body-small muted">Opens a sample drill. Nothing you change in it is saved.</span>
          </div>
        )}
        <div class="help-items">
          {t.items.map((it) => (
            <section key={it.heading} class="help-item">
              <h2 class="t-title-medium">{it.heading}</h2>
              <p class="t-body-large">{it.text}</p>
            </section>
          ))}
        </div>
      </div></div>
    </div>
  );
}

/** Three swipeable cards for a fresh browser profile: Skip and Done both mark the cards as seen. */
export function WelcomeCards(p: { night: boolean; onClose: () => void }) {
  useLayer(p.onClose);
  const ref = useRef<HTMLDivElement>(null);
  const pager = useRef<HTMLDivElement>(null);
  useFocusFirst(ref);
  const cards = HELP.welcome;
  const [page, setPage] = useState(0);
  const last = page === cards.length - 1;
  // While the pager animates to a page chosen with Next or the arrow keys, scroll events must not move the page back.
  const settling = useRef(0);
  const go = (i: number) => {
    const el = pager.current;
    if (!el) return;
    const n = Math.max(0, Math.min(cards.length - 1, i));
    const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
    el.scrollTo({ left: n * el.clientWidth, behavior: calm ? 'auto' : 'smooth' });
    setPage(n);
    settling.current = Date.now() + 500;
    window.setTimeout(() => { if (el.isConnected && Math.round(el.scrollLeft / el.clientWidth) !== n) el.scrollTo({ left: n * el.clientWidth, behavior: 'auto' }); }, 520);
  };
  const onScroll = () => {
    const el = pager.current;
    if (el && el.clientWidth && Date.now() > settling.current) setPage(Math.round(el.scrollLeft / el.clientWidth));
  };
  return (
    <div class="scrim scrim-center welcome-scrim">
      <div ref={ref} class="welcome" role="dialog" aria-modal="true" aria-label="Welcome to OpenPitchAI"
        onKeyDown={(e) => { if (e.key === 'ArrowRight') { e.preventDefault(); go(page + 1); } else if (e.key === 'ArrowLeft') { e.preventDefault(); go(page - 1); } }}>
        <div ref={pager} class="welcome-pager" onScroll={onScroll}>
          {cards.map((c, i) => (
            <section key={c.id} class="welcome-card" aria-hidden={i !== page} aria-label={`${i + 1} of ${cards.length}: ${c.title}`}>
              <FluidPicture art={c.illustration} h={220} night={p.night} radius={18} />
              <h2 class="t-headline-small">{c.title}</h2>
              <p class="t-body-large muted">{c.body}</p>
            </section>
          ))}
        </div>
        <div class="welcome-bar">
          <button type="button" class="text-btn t-label-large" onClick={p.onClose}>Skip</button>
          <div class="welcome-dots" role="img" aria-label={`Page ${page + 1} of ${cards.length}`}>
            {cards.map((c, i) => <span key={c.id} class={i === page ? 'on' : ''} />)}
          </div>
          <button type="button" class="filled-btn t-label-large" data-autofocus onClick={() => (last ? p.onClose() : go(page + 1))}>{last ? 'Done' : 'Next'}</button>
        </div>
      </div>
    </div>
  );
}
