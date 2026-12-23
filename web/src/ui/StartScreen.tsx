// StartScreen.kt for the web: two big choices, resume strip, library; plus teams and linked devices.
import { useEffect, useState } from 'preact/hooks';
import type { Exercise, Session } from '../model/types';
import { exerciseTitle, sessionTitle } from '../model/types';
import { toG } from '../model/codec';
import type { LibraryRecord } from '../store/library';
import { sync, type SpaceState } from '../sync/engine';
import { ThumbBox } from './art';
import { Icon, ICON, IconButton, MenuButton, SectionTitle, DIVIDER, type MenuItem } from './kit';
import { setPrefs, usePrefs } from './prefs';
import { PRESET_SHORT } from './editor/Sheets';
import { playersLabel } from './SessionScreen';
import { useSync } from './useSync';
import { HEADER_LOGO, PRODUCT_NAME } from './brand';
import { SupportFoot } from './SupportUi';
import { downloadUrl } from './download';

type Filter = 'ALL' | 'SESSIONS' | 'EXERCISES';

export function recordTitle(r: LibraryRecord) { return r.kind === 'session' ? sessionTitle(r.data as Session) : exerciseTitle(r.data as Exercise); }
export function recordMeta(r: LibraryRecord) {
  if (r.kind === 'exercise') {
    const e = r.data as Exercise;
    const n = e.graphic.players?.length ?? 0;
    return [PRESET_SHORT[e.graphic.pitch], n ? playersLabel(n) : '', e.durationMinutes ? `${e.durationMinutes} min` : ''].filter(Boolean).join(' · ');
  }
  const s = r.data as Session;
  const mins = s.exercises.reduce((a, e) => a + (e.durationMinutes ?? 0), 0);
  return [s.ageGroup, `${s.exercises.length} exercise${s.exercises.length === 1 ? '' : 's'}`, mins ? `${mins} min` : '', s.topicTags?.[0]].filter(Boolean).join(' · ');
}
export const previewGraphic = (r: { kind: string; data: Session | Exercise }) => (r.kind === 'exercise' ? (r.data as Exercise).graphic : (r.data as Session).exercises[0]?.graphic);

function SessionGlyph({ w = 64, h = 52 }: { w?: number; h?: number }) {
  const rowH = h / 3.4, widths = [0.55, 0.9, 0.72];
  return (
    <svg width={w} height={h} viewBox={`0 0 ${w} ${h}`} aria-hidden="true">
      {widths.map((f, i) => {
        const y = i * rowH * 1.2;
        return (
          <g key={i}>
            <rect x="0" y={y} width={w} height={rowH} rx={rowH / 2} fill="var(--accent-soft)" />
            <rect x="0" y={y} width={w * f} height={rowH} rx={rowH / 2} fill={i === 1 ? 'var(--accent)' : 'var(--hairline)'} />
            <circle cx={rowH / 2} cy={y + rowH / 2} r={rowH * 0.22} fill="#fff" />
          </g>
        );
      })}
    </svg>
  );
}

function ExerciseGlyph() {
  const w = 64, h = 52;
  const dot = (x: number, y: number, c: string) => <><circle cx={x} cy={y} r="6" fill="#fff" /><circle cx={x} cy={y} r="4.6" fill={c} /></>;
  return (
    <svg width={w} height={h} viewBox={`0 0 ${w} ${h}`} aria-hidden="true">
      <rect width={w} height={h} rx="10" fill="#2E8B57" />
      <rect x={w * 0.3} y="0.7" width={w * 0.4} height={h * 0.28} fill="none" stroke="rgba(255,255,255,.9)" stroke-width="1.4" />
      <line x1={w * 0.28} y1={h * 0.7} x2={w * 0.64} y2={h * 0.48} stroke="#fff" stroke-width="2" />
      {dot(w * 0.25, h * 0.72, '#2563EB')}{dot(w * 0.72, h * 0.44, '#2563EB')}{dot(w * 0.5, h * 0.84, '#FACC15')}
    </svg>
  );
}

export function KindTag({ kind }: { kind: 'session' | 'exercise' }) {
  return <span class={'kind-tag t-label-small' + (kind === 'session' ? ' is-session' : '')}>{kind === 'session' ? 'Session' : 'Exercise'}</span>;
}

export function Thumb({ r, w, h, night, style }: { r: { kind: string; data: Session | Exercise }; w: number; h: number; night: boolean; style: import('../render/art').PlayerIconStyle }) {
  const g = previewGraphic(r);
  return g ? <ThumbBox graphic={g} w={w} h={h} night={night} style={style} /> : <span class="thumb-empty" style={{ width: w + 'px', height: h + 'px' }}><SessionGlyph w={w * 0.55} h={h * 0.55} /></span>;
}

export interface StartProps {
  records: LibraryRecord[];
  onNewExercise: () => void;
  onNewSession: () => void;
  onOpen: (r: LibraryRecord) => void;
  onDelete: (r: LibraryRecord) => void;
  onExport: (r: LibraryRecord) => void;
  onExportPng: (r: LibraryRecord) => void;
  onImport: () => void;
  onShare: (r: LibraryRecord, sid: string) => void;
  onUnshare: (r: LibraryRecord, sid: string) => void;
  go: (hash: string) => void;
}

export function StartScreen(p: StartProps) {
  const pr = usePrefs();
  const st = useSync();
  const [filter, setFilter] = useState<Filter>('ALL');
  const recent = p.records;
  const filtered = recent.filter((r) => filter === 'ALL' || (filter === 'SESSIONS' ? r.kind === 'session' : r.kind === 'exercise'));
  const teams = sync.teams();
  const appUrl = downloadUrl();
  const pairs = sync.pairs().filter((s) => !s.removed && !s.gone);

  const rowMenu = (r: LibraryRecord): (MenuItem | null)[] => [
    { label: 'Export .openpitchai file', icon: ICON.share, onClick: () => p.onExport(r) },
    r.kind === 'exercise' ? { label: 'Export image (PNG)', icon: ICON.image, onClick: () => p.onExportPng(r) } : null,
    ...teams.filter((t) => !t.removed && !t.gone).map((t): MenuItem => r.shared?.[t.sid]
      ? { label: `Stop sharing with ${t.name || 'team'}`, icon: ICON.unlink, onClick: () => p.onUnshare(r, t.sid) }
      : { label: `Share with ${t.name || 'team'}`, icon: ICON.group, onClick: () => p.onShare(r, t.sid) }),
    DIVIDER,
    { label: 'Delete', icon: ICON.trash, danger: true, onClick: () => p.onDelete(r) },
  ];

  return (
    <div class="screen-scroll">
      <main class="start">
        <header class="start-head">
          <h1 class="wordmark t-headline-medium">
            {HEADER_LOGO && <img class="brand-tile" src={HEADER_LOGO} alt="" width={36} height={36} />}
            <span>{PRODUCT_NAME.replace(/AI$/, '')}<span class="accent">{PRODUCT_NAME.endsWith('AI') ? 'AI' : ''}</span></span>
          </h1>
          <IconButton path={ICON.open} label="Open .openpitchai file" onClick={p.onImport} />
          <IconButton path={pr.night ? ICON.sun : ICON.moon} label={pr.night ? 'Switch to Daylight Studio' : 'Switch to Night Studio'} onClick={() => setPrefs({ night: !pr.night })} />
          <IconButton path={ICON.help} label="How to use" onClick={() => p.go('#/help')} id="help-btn" />
        </header>
        <p class="start-sub t-body-medium muted">
          Free session planner. Everything saves on this device{teams.length || pairs.length ? '; teams and linked devices sync end-to-end encrypted.' : '.'}
        </p>
        {appUrl && (
          <a id="android-link" class="app-link t-label-large" href={appUrl} target="_blank" rel="noopener"><Icon path={ICON.download} size={18} />Get the free Android app</a>
        )}
        <div class="choice-row">
          <button type="button" class="choice" onClick={p.onNewSession}>
            <SessionGlyph /><span class="plus"><Icon path={ICON.plus} /></span>
            <span class="grow" />
            <span class="t-title-large">New session</span>
            <span class="sub t-body-small">Plan a full practice, slot by slot</span>
          </button>
          <button type="button" class="choice filled" onClick={p.onNewExercise}>
            <ExerciseGlyph /><span class="plus"><Icon path={ICON.plus} /></span>
            <span class="grow" />
            <span class="t-title-large">New exercise</span>
            <span class="sub t-body-small">Sketch one drill on a blank pitch</span>
          </button>
        </div>
        <div class="start-cols">
          <div>
            {recent.length === 0 ? (
              <>
                <SectionTitle class="">Recent</SectionTitle>
                <div class="empty-card">
                  <p class="t-title-small">Nothing here yet</p>
                  <p class="t-body-medium muted" style={{ marginTop: '4px' }}>
                    Exercises and sessions you make appear here, ready to pick up again. Saved exercises can be dropped into any session. You can also open .openpitchai files from the Android app: drop them on this window.
                  </p>
                </div>
              </>
            ) : (
              <>
                <SectionTitle>Pick up where you left off</SectionTitle>
                <div class="resume-strip">
                  {recent.slice(0, 8).map((r) => (
                    <button key={'r' + r.id} type="button" class="resume-card" onClick={() => p.onOpen(r)} aria-label={`Open ${recordTitle(r)}, ${r.kind}`}>
                      <Thumb r={r} w={158} h={112} night={pr.night} style={pr.iconStyle} />
                      <div class="title t-title-small">{recordTitle(r)}</div>
                      <div class="meta-row"><KindTag kind={r.kind} /><span class="m t-label-small">{recordMeta(r)}</span></div>
                    </button>
                  ))}
                </div>
                <div class="lib-head">
                  <h2 class="t-title-medium">Library</h2>
                  <div role="tablist" aria-label="Show" class="row">
                    {(['ALL', 'SESSIONS', 'EXERCISES'] as Filter[]).map((f) => (
                      <button key={f} type="button" role="tab" aria-selected={filter === f} class="filter-pill t-label-large" onClick={() => setFilter(f)}>
                        <span>{f === 'ALL' ? 'All' : f === 'SESSIONS' ? 'Sessions' : 'Exercises'}</span>
                      </button>
                    ))}
                  </div>
                </div>
                <div class="lib-grid">
                  {filtered.map((r) => (
                    <div key={'l' + r.id} class="row">
                      <button type="button" class="lib-row" onClick={() => p.onOpen(r)} aria-label={`Open ${recordTitle(r)}`}>
                        <Thumb r={r} w={72} h={56} night={pr.night} style={pr.iconStyle} />
                        <span class="body">
                          <span class="title t-title-small" style={{ display: 'block' }}>{recordTitle(r)}</span>
                          <span class="meta-row" style={{ margin: '4px 0 0' }}>
                            <KindTag kind={r.kind} />
                            {Object.keys(r.shared ?? {}).length > 0 && <span class="kind-tag team t-label-small">Shared</span>}
                            <span class="m t-label-medium">{recordMeta(r)}</span>
                          </span>
                        </span>
                      </button>
                      <MenuButton label={`Options for ${recordTitle(r)}`} items={rowMenu(r)} />
                    </div>
                  ))}
                </div>
                {filtered.length === 0 && <p class="t-body-medium muted" style={{ padding: '16px 0' }}>{filter === 'SESSIONS' ? 'No sessions yet. Start one with New session.' : 'No exercises yet.'}</p>}
              </>
            )}
          </div>
          <aside aria-label="Teams and devices">
            <SectionTitle>Teams</SectionTitle>
            <div class="side-card">
              {teams.length === 0 && <p class="t-body-medium muted" style={{ marginBottom: '12px' }}>Share sessions and exercises with the other coaches at your club. No accounts: everyone picks a name, and only team members can read what you share.</p>}
              {teams.map((t) => <TeamRow key={t.sid} t={t} onOpen={() => p.go(`#/team/${t.sid}`)} state={st.state} />)}
              <div class="row wrap gap-8" style={{ marginTop: teams.length ? '8px' : 0 }}>
                <button type="button" class="filled-btn t-label-large" onClick={() => p.go('#/team-new')}><Icon path={ICON.plus} size={20} />Create team</button>
                <button type="button" class="outline-btn t-label-large" onClick={() => p.go('#/join')}><Icon path={ICON.addPerson} size={20} />Join team</button>
              </div>
            </div>
            <SectionTitle>Your devices</SectionTitle>
            <div class="side-card">
              <button type="button" class="team-row" onClick={() => p.go('#/devices')}>
                <span class="team-badge"><Icon path={ICON.pair} /></span>
                <span style={{ flex: 1, minWidth: 0 }}>
                  <span class="t-title-small" style={{ display: 'block' }}>{pairs.length ? 'Linked devices' : 'Link your phone'}</span>
                  <span class="t-body-small muted">{pairs.length ? `${pairs.reduce((a, s) => a + sync.linkedDevices(s).length, 0)} linked · your library stays in step` : 'Scan a QR code to keep this library in step with your phone or another computer'}</span>
                </span>
                {pairs.length > 0 && <span class={'sync-dot ' + st.state} aria-label={`Sync ${st.state}`} />}
              </button>
            </div>
          </aside>
        </div>
        <SupportFoot />
      </main>
    </div>
  );
}

function TeamRow({ t, onOpen, state }: { t: SpaceState; onOpen: () => void; state: string }) {
  const [count, setCount] = useState<number | null>(null);
  useEffect(() => { sync.teamItems(t.sid).then((l) => setCount(l.length)); }, [t.sid, t.since]);
  const status = t.removed ? 'You were removed' : t.gone ? 'Deleted by the admin' : `${t.members.length} coach${t.members.length === 1 ? '' : 'es'}${count !== null ? ` · ${count} shared item${count === 1 ? '' : 's'}` : ''}`;
  return (
    <button type="button" class="team-row" onClick={onOpen}>
      <span class="team-badge">{(t.name || 'T').slice(0, 1).toUpperCase()}</span>
      <span style={{ flex: 1, minWidth: 0 }}>
        <span class="t-title-small" style={{ display: 'block' }}>{t.name || 'Team'}{sync.isAdmin(t) && <Icon path={ICON.admin} size={14} class="muted" style={{ display: 'inline', marginLeft: '6px', verticalAlign: '-2px' }} />}</span>
        <span class="t-body-small muted">{status}</span>
      </span>
      {!t.removed && !t.gone && <span class={'sync-dot ' + state} aria-hidden="true" />}
    </button>
  );
}

export { toG };
