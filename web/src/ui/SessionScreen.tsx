// SessionScreen.kt: Session Plan Overview. Header details, time budget with intensity flow, packing list, reorderable slots.
import { useEffect, useRef, useState } from 'preact/hooks';
import type { EquipmentType, Exercise, Session, Team } from '../model/types';
import { EQUIPMENT_LABEL, EQUIPMENT_TYPES, INTENSITY_LABEL, PITCH_LABEL, exerciseTitle } from '../model/types';
import { newId } from '../model/ids';
import { toG } from '../model/codec';
import { PitchThumb, ThumbBox, ToolArt } from './art';
import { colourName, Dialog, DIVIDER, Icon, ICON, IconButton, InlineTitle, MenuButton, Sheet, TextButton, type MenuItem } from './kit';
import { SavedTags, setPrefs, usePrefs } from './prefs';
import { KITS } from './theme';
import { PRESET_SHORT } from './editor/Sheets';
import { teamName } from './editor/SelectionBar';

const DEFAULT_TARGET = 60, STEP = 5;
export const AGE_GROUP_BANDS: [string, string[]][] = [
  ['Mini', [5, 6, 7, 8].map((n) => `U${n}`)],
  ['Youth', [9, 10, 11, 12].map((n) => `U${n}`)],
  ['Teen', [13, 14, 15, 16, 17, 18, 19].map((n) => `U${n}`)],
  ['Adult', ['U21', 'U23', 'Adult', 'O30', 'O35', 'O40+']],
];
const AGE_GROUPS = AGE_GROUP_BANDS.flatMap(([, v]) => v);
const TOPIC_SUGGESTIONS = ['Build-up', 'Pressing', 'Finishing', 'Transition', 'Set pieces', 'Possession', 'Defending'];
export const playersLabel = (n: number) => (n === 1 ? '1 player' : `${n} players`);

function prettyDate(iso: string) {
  const d = new Date(iso + 'T00:00:00');
  return isNaN(d.getTime()) ? iso : d.toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'short' });
}
const intensityLevel = (e: Exercise) => (e.intensityLoad === 'LOW_TECHNICAL' ? 1 : e.intensityLoad === 'MEDIUM_TACTICAL' ? 2 : e.intensityLoad === 'HIGH_CONDITIONING' ? 3 : 0);
const intensityColor = (lvl: number) => (lvl === 1 ? KITS.intensity.LOW : lvl === 2 ? KITS.intensity.MEDIUM : lvl === 3 ? KITS.intensity.HIGH : 'var(--outline)');

export interface SessionProps {
  session: Session;
  library: () => Promise<Exercise[]>;
  onChange: (s: Session) => void;
  onOpenExercise: (e: Exercise) => void;
  onCreateExercise: () => void;
  onBack: () => void;
  onExportFile: () => void;
  onExportStoryboard: () => void;
  onPrint: () => void;
  extraMenu?: MenuItem[];
  readOnly?: { author: string; onCopy: () => void };
}

export function SessionScreen(p: SessionProps) {
  const pr = usePrefs();
  const s = p.session;
  const cur = useRef(s);
  cur.current = s;
  const ro = !!p.readOnly;
  const update = (patch: Partial<Session>) => { if (!ro) p.onChange({ ...cur.current, ...patch }); };
  const setExercises = (list: Exercise[]) => update({ exercises: list });
  const move = (from: number, to: number) => {
    const list = [...cur.current.exercises];
    if (from < 0 || to < 0 || from >= list.length || to >= list.length || from === to) return;
    list.splice(to, 0, list.splice(from, 1)[0]);
    setExercises(list);
  };
  const [addSheet, setAddSheet] = useState(false);
  const [dialog, setDialog] = useState<'date' | 'age' | 'players' | 'topic' | null>(null);
  const autoPlayers = Math.max(0, ...s.exercises.map((e) => toG(e.graphic).players.length));
  const empty = s.exercises.length === 0;

  const menu: (MenuItem | null)[] = [
    { label: 'Print or save as PDF', icon: ICON.print, onClick: p.onPrint, disabled: empty },
    { label: 'Export storyboard image', icon: ICON.image, onClick: p.onExportStoryboard, disabled: empty },
    { label: 'Export .openpitchai file', icon: ICON.share, onClick: p.onExportFile },
    ...(p.extraMenu?.length ? [DIVIDER, ...p.extraMenu] : []),
  ];

  return (
    <div class="session">
      <div class="bar top">
        <div class="topbar">
          <IconButton path={ICON.back} label="Back" onClick={p.onBack} />
          <InlineTitle value={s.title ?? ''} placeholder="Untitled session" label="Session title" readOnly={ro} onChange={(v) => update({ title: v.trim() ? v : undefined })} />
          {p.readOnly && (
            <>
              <span class="author-chip t-label-medium"><Icon path={ICON.view} size={16} />{p.readOnly.author}</span>
              <button type="button" class="filled-btn t-label-large" style={{ margin: '0 4px', minHeight: '40px' }} onClick={p.readOnly.onCopy}><Icon path={ICON.copy} size={18} />Copy to my work</button>
            </>
          )}
          <MenuButton label="Share and export" items={menu} id="session-menu" />
        </div>
      </div>
      {p.readOnly && <div class="readonly-banner t-body-small"><Icon path={ICON.info} size={18} />Shared by {p.readOnly.author}. Only they can edit it; copy it to plan your own version.</div>}
      <div class="session-body">
        <div class="session-inner">
          <div class="row wrap gap-8" style={{ marginTop: '14px' }}>
            <DetailChip icon={ICON.calendar} label={s.date ? prettyDate(s.date) : 'Date'} set={!!s.date} onClick={() => !ro && setDialog('date')} />
            <DetailChip icon={ICON.school} label={s.ageGroup ?? 'Age group'} set={!!s.ageGroup} onClick={() => !ro && setDialog('age')} />
            <DetailChip icon={ICON.group} label={s.playerCount ? playersLabel(s.playerCount) : autoPlayers > 0 ? playersLabel(autoPlayers) : 'Players'} set={!!s.playerCount} onClick={() => !ro && setDialog('players')} />
            {(s.topicTags ?? []).map((tag) => (
              <DetailChip key={tag} label={tag} set trailing={ro ? undefined : ICON.close} desc={`Remove topic ${tag}`} onClick={() => !ro && update({ topicTags: (cur.current.topicTags ?? []).filter((t) => t !== tag) })} />
            ))}
            {!ro && <DetailChip icon={ICON.tag} label="Topic" set={false} onClick={() => setDialog('topic')} />}
          </div>
          <Budget session={s} readOnly={ro} onTarget={(t) => update({ targetDurationMinutes: t })} />
          <PackingList session={s} night={pr.night} style={pr.iconStyle} />
          <h2 class="t-title-medium section-title" style={{ marginTop: '22px' }}>Exercises</h2>
          <Slots exercises={s.exercises} readOnly={ro} night={pr.night} style={pr.iconStyle} onMove={move} onOpen={p.onOpenExercise}
            onMinutes={(ex, m) => setExercises(cur.current.exercises.map((e) => (e.id === ex.id ? { ...e, durationMinutes: m } : e)))}
            onClone={(i, ex) => { const list = [...cur.current.exercises]; list.splice(i + 1, 0, { ...ex, id: newId('ex'), title: `${exerciseTitle(ex)} – progression`, parentExerciseId: ex.id }); setExercises(list); }}
            onRemove={(ex) => setExercises(cur.current.exercises.filter((e) => e.id !== ex.id))} />
          {!ro && Array.from({ length: empty ? 3 : 1 }, (_, k) => (
            <button key={k} type="button" class="add-slot" style={{ marginTop: '10px' }} onClick={() => setAddSheet(true)} aria-label={`Add exercise ${s.exercises.length + k + 1}`}>
              <span class="plus"><Icon path={ICON.plus} size={18} /></span>
              <span class="t-label-large">Add exercise</span>
              <span class="t-label-medium muted">· slot {s.exercises.length + k + 1}</span>
            </button>
          ))}
          <h2 class="t-title-medium section-title" style={{ marginTop: '26px' }}>Debrief</h2>
          <Debrief key={s.id} value={s.debriefNotes ?? ''} readOnly={ro} onChange={(v) => update({ debriefNotes: v.trim() ? v : undefined })} />
        </div>
      </div>
      {addSheet && <AddExerciseSheet library={p.library} night={pr.night} style={pr.iconStyle} onClose={() => setAddSheet(false)}
        onCreate={() => { setAddSheet(false); p.onCreateExercise(); }}
        onPick={(ex) => { setAddSheet(false); setExercises([...cur.current.exercises, { ...ex, id: newId('ex'), durationMinutes: ex.durationMinutes ?? 15 }]); }} />}
      {dialog === 'date' && <DateDialog current={s.date} onClose={() => setDialog(null)} onPick={(d) => { update({ date: d }); setDialog(null); }} />}
      {dialog === 'players' && <PlayersDialog current={s.playerCount} onClose={() => setDialog(null)} onPick={(n) => { update({ playerCount: n }); setDialog(null); }} />}
      {dialog === 'age' && (
        <TagPicker title="Age group" bands={AGE_GROUP_BANDS} saved={pr.savedAgeGroups} chosen={s.ageGroup ? [s.ageGroup] : []} compact customHint="Or type your own, e.g. U15 girls"
          onClose={() => setDialog(null)} onClear={s.ageGroup ? () => { update({ ageGroup: undefined }); setDialog(null); } : undefined}
          onSavedChange={(l) => setPrefs({ savedAgeGroups: l })}
          onPick={(v, custom) => { if (custom) setPrefs({ savedAgeGroups: SavedTags.add(pr.savedAgeGroups, v, AGE_GROUPS) }); update({ ageGroup: SavedTags.clean(v) }); setDialog(null); }} />
      )}
      {dialog === 'topic' && (
        <TagPicker title="Topic" bands={[['Suggested', TOPIC_SUGGESTIONS]]} saved={pr.savedTopics} chosen={s.topicTags ?? []} customHint="Or type your own"
          onClose={() => setDialog(null)} onSavedChange={(l) => setPrefs({ savedTopics: l })}
          onPick={(v, custom) => {
            const tag = SavedTags.clean(v);
            if (custom) setPrefs({ savedTopics: SavedTags.add(pr.savedTopics, tag, TOPIC_SUGGESTIONS) });
            const tags = cur.current.topicTags ?? [];
            if (tag && !tags.some((t) => t.toLowerCase() === tag.toLowerCase())) update({ topicTags: [...tags, tag].slice(0, 12) });
            setDialog(null);
          }} />
      )}
    </div>
  );
}

function Debrief(p: { value: string; readOnly: boolean; onChange: (v: string) => void }) {
  const [v, setV] = useState(p.value);
  return <textarea class="input t-body-large" rows={3} value={v} readOnly={p.readOnly} placeholder="What worked, what to change next time" aria-label="Debrief notes"
    onInput={(e) => { const t = (e.target as HTMLTextAreaElement).value.slice(0, 4000); setV(t); p.onChange(t); }} />;
}

function DetailChip(p: { icon?: string; label: string; set: boolean; trailing?: string; desc?: string; onClick: () => void }) {
  return (
    <button type="button" class={'detail-chip t-label-large' + (p.set ? ' set' : '')} onClick={p.onClick} aria-label={p.desc ?? p.label}>
      {p.icon && <Icon path={p.icon} size={16} />}<span>{p.label}</span>{p.trailing && <Icon path={p.trailing} size={16} class="muted" />}
    </button>
  );
}

function RoundStep(p: { icon: string; desc: string; onClick: () => void; disabled?: boolean }) {
  return <button type="button" class="round-step" aria-label={p.desc} title={p.desc} onClick={p.onClick} disabled={p.disabled}><span><Icon path={p.icon} size={18} /></span></button>;
}

function Budget(p: { session: Session; readOnly: boolean; onTarget: (t: number) => void }) {
  const ex = p.session.exercises;
  const planned = ex.reduce((a, e) => a + (e.durationMinutes ?? 0), 0);
  const target = p.session.targetDurationMinutes ?? DEFAULT_TARGET;
  const left = target - planned;
  const total = Math.max(1, Math.max(target, planned));
  const desc = ex.length ? ex.map((e, i) => `${i + 1}: ${e.durationMinutes ?? 0} min, ${e.intensityLoad ? INTENSITY_LABEL[e.intensityLoad] : 'intensity not set'}`).join('; ') : 'No exercises yet';
  let x = 0;
  return (
    <div class="budget">
      <div class="row">
        <div style={{ flex: 1 }}>
          <div class="t-headline-small">{planned} / {target} min</div>
          <div class="t-label-large" style={{ color: left < 0 ? 'var(--danger)' : left === 0 ? 'var(--accent)' : 'var(--ink-muted)' }}>
            {left > 0 ? `${left}m open` : left === 0 ? 'Right on time' : `${-left}m over`}
          </div>
        </div>
        {!p.readOnly && <>
          <span class="t-label-medium muted" style={{ marginRight: '2px' }}>Target</span>
          <RoundStep icon={ICON.minus} desc={`Shorten target by ${STEP} minutes`} onClick={() => p.onTarget(Math.max(STEP, target - STEP))} />
          <RoundStep icon={ICON.plus} desc={`Lengthen target by ${STEP} minutes`} onClick={() => p.onTarget(Math.min(300, target + STEP))} />
        </>}
      </div>
      <svg width="100%" height="44" style={{ marginTop: '10px', display: 'block' }} role="img" aria-label={`Timeline. ${desc}`} viewBox="0 0 1000 44" preserveAspectRatio="none">
        <rect x="0" y="38" width="1000" height="6" rx="4" fill="var(--surface-variant)" />
        {ex.map((e, i) => {
          const w = (1000 * (e.durationMinutes ?? 0)) / total;
          const lvl = intensityLevel(e);
          const h = 44 * (lvl === 0 ? 0.25 : 0.3 + 0.233 * lvl);
          const el = w > 6 ? <rect key={i} x={x} y={44 - h} width={w - 6} height={h} rx="4" fill={intensityColor(lvl)} /> : null;
          x += w;
          return el;
        })}
        {(1000 * target) / total < 999 && <line x1={(1000 * target) / total} y1="0" x2={(1000 * target) / total} y2="44" stroke="#DC2626" stroke-width="3" vector-effect="non-scaling-stroke" />}
      </svg>
      <div class="row gap-12" style={{ marginTop: '6px' }}>
        <span class="t-label-small muted" style={{ flex: 1 }}>Intensity flow</span>
        {([['Low', 1], ['Med', 2], ['High', 3]] as const).map(([t, l]) => (
          <span key={t} class="row" style={{ gap: '4px' }}>
            <span style={{ width: '8px', height: 4 + l * 3 + 'px', borderRadius: '2px', background: intensityColor(l) }} />
            <span class="t-label-small muted">{t}</span>
          </span>
        ))}
      </div>
    </div>
  );
}

function PackingList(p: { session: Session; night: boolean; style: import('../render/art').PlayerIconStyle }) {
  const s = p.session;
  if (!s.exercises.length) return null;
  const groups = new Map<string, { type: EquipmentType; colour: string; n: number }>();
  for (const e of s.exercises) for (const q of e.graphic.equipment ?? []) {
    const colour = q.type === 'CONE' || q.type === 'DISC_MARKER' ? (q.colorHex ?? '').toUpperCase() : '';
    const key = q.type + colour;
    const gr = groups.get(key) ?? { type: q.type, colour, n: 0 };
    gr.n++; groups.set(key, gr);
  }
  const sorted = [...groups.values()].sort((a, b) => EQUIPMENT_TYPES.indexOf(a.type) - EQUIPMENT_TYPES.indexOf(b.type));
  const bibs = (['HOME', 'AWAY', 'NEUTRAL', 'GOALKEEPER'] as Team[]).map((team) => {
    const n = Math.max(0, ...s.exercises.map((e) => (e.graphic.players ?? []).filter((x) => x.team === team).length));
    return n ? { team, n } : null;
  }).filter(Boolean) as { team: Team; n: number }[];
  if (!sorted.length && !bibs.length) return null;
  const sample = toG(s.exercises[0].graphic);
  return (
    <>
      <h2 class="t-title-medium section-title" style={{ marginTop: '22px' }}>Packing list</h2>
      <div class="row wrap gap-8">
        {sorted.map((gr) => {
          const label = gr.colour ? `${colourName(gr.colour)} ${EQUIPMENT_LABEL[gr.type].toLowerCase()}s` : `${EQUIPMENT_LABEL[gr.type].toLowerCase()}${gr.n === 1 ? '' : 's'}`;
          return (
            <span key={gr.type + gr.colour} class="pack-item" aria-label={`${gr.n} ${label}`}>
              <ToolArt tool={{ t: 'equipment', type: gr.type }} g={sample} size={20} style={p.style} colorHex={gr.colour || undefined} night={p.night} />
              <span class="t-label-large">{gr.n}</span><span class="t-label-medium muted">{label}</span>
            </span>
          );
        })}
        {bibs.map(({ team, n }) => {
          const g = toG(s.exercises.find((e) => (e.graphic.players ?? []).some((x) => x.team === team))!.graphic);
          return (
            <span key={team} class="pack-item" aria-label={`${n} ${teamName(team).toLowerCase()} bibs`}>
              <ToolArt tool={{ t: 'player', team }} g={g} size={20} style={p.style} night={p.night} />
              <span class="t-label-large">{n}</span><span class="t-label-medium muted">{teamName(team).toLowerCase()} bibs</span>
            </span>
          );
        })}
      </div>
    </>
  );
}

function Slots(p: {
  exercises: Exercise[]; readOnly: boolean; night: boolean; style: import('../render/art').PlayerIconStyle;
  onMove: (a: number, b: number) => void; onOpen: (e: Exercise) => void; onMinutes: (e: Exercise, m: number | undefined) => void;
  onClone: (i: number, e: Exercise) => void; onRemove: (e: Exercise) => void;
}) {
  const [drag, setDrag] = useState<{ id: string; dy: number } | null>(null);
  const refs = useRef(new Map<string, HTMLElement>());
  const list = useRef(p.exercises);
  list.current = p.exercises;
  const start = (e: PointerEvent, id: string) => {
    if (p.readOnly || (e.pointerType === 'mouse' && e.button !== 0)) return;
    e.preventDefault();
    const el = e.currentTarget as HTMLElement;
    el.setPointerCapture(e.pointerId);
    let lastY = e.clientY, dy = 0;
    setDrag({ id, dy: 0 });
    const onMove = (ev: PointerEvent) => {
      dy += ev.clientY - lastY; lastY = ev.clientY;
      const i = list.current.findIndex((x) => x.id === id);
      const h = (k: number) => (refs.current.get(list.current[k]?.id)?.offsetHeight ?? 0) + 10;
      if (dy > 0 && i < list.current.length - 1 && dy > h(i + 1) / 2) { p.onMove(i, i + 1); dy -= h(i + 1); }
      else if (dy < 0 && i > 0 && -dy > h(i - 1) / 2) { p.onMove(i, i - 1); dy += h(i - 1); }
      setDrag({ id, dy });
    };
    const end = () => { setDrag(null); el.removeEventListener('pointermove', onMove); el.removeEventListener('pointerup', end); el.removeEventListener('pointercancel', end); };
    el.addEventListener('pointermove', onMove);
    el.addEventListener('pointerup', end);
    el.addEventListener('pointercancel', end);
  };
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '10px' }}>
      {p.exercises.map((ex, i) => {
        const dragging = drag?.id === ex.id;
        const g = toG(ex.graphic);
        const meta = [
          ex.sets ? `${ex.sets} set${ex.sets === 1 ? '' : 's'}${ex.repsOrInterval ? ` · ${ex.repsOrInterval}` : ''}` : ex.repsOrInterval,
          g.players.length ? playersLabel(g.players.length) : undefined,
          ex.fieldDimensions,
          ex.intensityLoad ? INTENSITY_LABEL[ex.intensityLoad].split(' /')[0] : undefined,
        ].filter(Boolean).join(' · ');
        const detail = ex.rulesAndScoring ?? ex.coachingPoints?.[0];
        const cp = ex.coachingPoints?.length ?? 0, tr = ex.triggers?.length ?? 0;
        const m = ex.durationMinutes;
        return (
          <div key={ex.id} ref={(el) => { if (el) refs.current.set(ex.id, el); else refs.current.delete(ex.id); }}
            class={'slot' + (dragging ? ' dragging' : '')} style={dragging ? { transform: `translateY(${drag!.dy}px)` } : undefined}>
            <div class="slot-main">
              {!p.readOnly && (
                <button type="button" class="grip" aria-label={`Reorder exercise ${i + 1}. Drag, or use the arrow keys`} title="Drag to reorder"
                  onPointerDown={(e) => start(e as unknown as PointerEvent, ex.id)}
                  onKeyDown={(e) => { if (e.key === 'ArrowUp') { e.preventDefault(); p.onMove(i, i - 1); } if (e.key === 'ArrowDown') { e.preventDefault(); p.onMove(i, i + 1); } }}>
                  <Icon path={ICON.drag} size={20} />
                </button>
              )}
              <button type="button" class="open" onClick={() => p.onOpen(ex)} aria-label={`Open exercise ${i + 1}: ${exerciseTitle(ex)}`}>
                <span style={{ position: 'relative', flex: 'none' }}>
                  <ThumbBox graphic={ex.graphic} w={104} h={80} night={p.night} style={p.style} />
                  <span class="num t-label-medium">{i + 1}</span>
                </span>
                <span style={{ flex: 1, minWidth: 0, padding: '0 8px 0 12px', display: 'flex', flexDirection: 'column' }}>
                  <span class="t-title-small clamp2">{exerciseTitle(ex)}</span>
                  {meta && <span class="t-label-medium muted clamp2" style={{ marginTop: '2px' }}>{meta}</span>}
                  {detail && <span class="t-body-small muted clamp2" style={{ marginTop: '4px' }}>{detail}</span>}
                  {(cp > 1 || tr > 0) && <span class="t-label-small accent" style={{ marginTop: '4px' }}>
                    {[cp ? `${cp} coaching point${cp === 1 ? '' : 's'}` : '', tr ? `${tr} trigger${tr === 1 ? '' : 's'}` : ''].filter(Boolean).join(' · ')}</span>}
                </span>
              </button>
            </div>
            <div class="row" style={{ paddingLeft: p.readOnly ? '8px' : '20px', marginTop: '4px' }}>
              {p.readOnly ? <span class="t-label-large">{m ? `${m} min` : '– min'}</span> : <>
                <RoundStep icon={ICON.minus} desc={`Shorten exercise ${i + 1} by ${STEP} minutes`} onClick={() => p.onMinutes(ex, m === undefined ? undefined : m - STEP < 1 ? undefined : m - STEP)} />
                <span class="t-label-large" style={{ minWidth: '52px', textAlign: 'center' }}>{m ? `${m} min` : '– min'}</span>
                <RoundStep icon={ICON.plus} desc={`Lengthen exercise ${i + 1} by ${STEP} minutes`} onClick={() => p.onMinutes(ex, Math.min(300, (m ?? 0) + STEP))} />
              </>}
              <span class="spacer" />
              {!p.readOnly && <>
                <button type="button" class="text-btn t-label-large row gap-6" onClick={() => p.onClone(i, ex)}><Icon path={ICON.copy} size={16} />Progression</button>
                <MenuButton label={`More for exercise ${i + 1}`} items={[
                  i > 0 ? { label: 'Move up', icon: ICON.up, onClick: () => p.onMove(i, i - 1) } : null,
                  i < p.exercises.length - 1 ? { label: 'Move down', icon: ICON.down, onClick: () => p.onMove(i, i + 1) } : null,
                  { label: 'Remove from session', icon: ICON.trash, danger: true, onClick: () => p.onRemove(ex) },
                ]} />
              </>}
            </div>
          </div>
        );
      })}
    </div>
  );
}

function AddExerciseSheet(p: { library: () => Promise<Exercise[]>; onClose: () => void; onCreate: () => void; onPick: (e: Exercise) => void; night: boolean; style: import('../render/art').PlayerIconStyle }) {
  const [lib, setLib] = useState<Exercise[] | null>(null);
  useEffect(() => { p.library().then(setLib); }, []);
  return (
    <Sheet title="Add an exercise" onClose={p.onClose}>
      <button type="button" class="big-choice" onClick={p.onCreate} data-autofocus>
        <Icon path={ICON.draw} />
        <span><span class="t-title-medium" style={{ display: 'block' }}>Draw new on pitch</span><span class="t-body-small" style={{ opacity: 0.85 }}>Blank half pitch, 10 minutes</span></span>
      </button>
      <div class="row gap-8" style={{ margin: '22px 0 6px' }}><Icon path={ICON.library} size={18} class="muted" /><span class="t-title-small">From your exercise library</span></div>
      {lib && !lib.length && <p class="t-body-medium muted" style={{ padding: '8px 0' }}>Exercises you make with New exercise are saved here automatically.</p>}
      {lib?.map((ex) => (
        <button key={ex.id} type="button" class="lib-row" onClick={() => p.onPick(ex)} aria-label={`Add ${exerciseTitle(ex)}`}>
          <ThumbBox graphic={ex.graphic} w={72} h={56} night={p.night} style={p.style} />
          <span class="body">
            <span class="title t-title-small" style={{ display: 'block' }}>{exerciseTitle(ex)}</span>
            <span class="t-label-medium muted">{[PRESET_SHORT[ex.graphic.pitch], ex.graphic.players?.length ? playersLabel(ex.graphic.players.length) : '', ex.durationMinutes ? `${ex.durationMinutes} min` : ''].filter(Boolean).join(' · ')}</span>
          </span>
          <Icon path={ICON.plus} class="accent" style={{ marginRight: '8px' }} />
        </button>
      ))}
    </Sheet>
  );
}

function DateDialog(p: { current?: string; onClose: () => void; onPick: (d: string | undefined) => void }) {
  const [v, setV] = useState(p.current ?? new Date().toISOString().slice(0, 10));
  return (
    <Dialog title="Session date" onClose={p.onClose} actions={<>
      {p.current && <TextButton onClick={() => p.onPick(undefined)}>Clear</TextButton>}
      <TextButton onClick={p.onClose}>Cancel</TextButton>
      <TextButton onClick={() => p.onPick(v || undefined)}>Set date</TextButton>
    </>}>
      <input type="date" class="input t-body-large" data-autofocus value={v} aria-label="Date" onInput={(e) => setV((e.target as HTMLInputElement).value)} />
    </Dialog>
  );
}

function PlayersDialog(p: { current?: number; onClose: () => void; onPick: (n: number | undefined) => void }) {
  const [n, setN] = useState(p.current ?? 14);
  return (
    <Dialog title="Players at practice" onClose={p.onClose} actions={<>
      {p.current && <TextButton onClick={() => p.onPick(undefined)}>Clear</TextButton>}
      <TextButton onClick={p.onClose}>Cancel</TextButton>
      <TextButton onClick={() => p.onPick(n)}>Save</TextButton>
    </>}>
      <div class="row" style={{ justifyContent: 'center' }}>
        <RoundStep icon={ICON.minus} desc="One fewer player" onClick={() => setN(Math.max(1, n - 1))} />
        <span class="t-display-small" style={{ width: '88px', textAlign: 'center' }} aria-live="polite">{n}</span>
        <RoundStep icon={ICON.plus} desc="One more player" onClick={() => setN(Math.min(60, n + 1))} />
      </div>
    </Dialog>
  );
}

function TagPicker(p: {
  title: string; bands: [string, string[]][]; saved: string[]; chosen: string[]; compact?: boolean; customHint: string;
  onClose: () => void; onClear?: () => void; onSavedChange: (l: string[]) => void; onPick: (v: string, custom: boolean) => void;
}) {
  const [custom, setCustom] = useState('');
  const [removed, setRemoved] = useState<{ name: string; before: string[] } | null>(null);
  const builtIn = p.bands.flatMap(([, v]) => v);
  const own = p.saved.filter((s) => !builtIn.some((b) => b.toLowerCase() === s.toLowerCase()));
  const chosen = (v: string) => p.chosen.some((c) => c.toLowerCase() === v.toLowerCase());
  const submit = () => { if (custom.trim()) p.onPick(custom, !builtIn.some((b) => b.toLowerCase() === custom.trim().toLowerCase())); };
  return (
    <Dialog title={p.title} onClose={p.onClose} actions={<>
      {p.onClear && <TextButton onClick={p.onClear}>Clear</TextButton>}
      <TextButton onClick={p.onClose}>Cancel</TextButton>
      <TextButton onClick={submit} disabled={!custom.trim()}>Add</TextButton>
    </>}>
      <div style={{ maxHeight: '46dvh', overflowY: 'auto', display: 'flex', flexDirection: 'column', gap: '6px' }}>
        {p.bands.map(([band, opts]) => (
          <div key={band}>
            {(p.bands.length > 1 || own.length > 0 || removed) && <div class="band-label t-label-medium">{band}</div>}
            <div class="row wrap gap-6" style={{ marginTop: '6px' }}>
              {opts.map((o) => <button key={o} type="button" class={'pick-chip t-label-large' + (p.compact ? ' compact' : '') + (chosen(o) ? ' on' : '')} aria-pressed={chosen(o)} onClick={() => p.onPick(o, false)}>{o}</button>)}
            </div>
          </div>
        ))}
        {(own.length > 0 || removed) && (
          <div>
            <div class="band-label t-label-medium">Your own</div>
            <div class="row wrap gap-6" style={{ marginTop: '6px' }}>
              {own.map((o) => (
                <span key={o} class={'pick-chip t-label-large' + (chosen(o) ? ' on' : '')} style={{ paddingRight: 0 }}>
                  <button type="button" onClick={() => p.onPick(o, false)} style={{ minHeight: '48px' }}>{o}</button>
                  <button type="button" class="x" aria-label={`Remove ${o} from your list`} onClick={() => { setRemoved({ name: o, before: p.saved }); p.onSavedChange(SavedTags.remove(p.saved, o)); }}>
                    <Icon path={ICON.close} size={16} />
                  </button>
                </span>
              ))}
            </div>
            {removed && (
              <div class="row" style={{ marginTop: '4px' }}>
                <span class="t-body-small muted" style={{ flex: 1 }}>Removed “{removed.name}” from your list</span>
                <TextButton onClick={() => { p.onSavedChange(removed.before); setRemoved(null); }}>Undo</TextButton>
              </div>
            )}
          </div>
        )}
      </div>
      <form onSubmit={(e) => { e.preventDefault(); submit(); }}>
        <input class="input t-body-large" value={custom} maxLength={SavedTags.MAX_LENGTH} placeholder={p.customHint} aria-label={p.customHint} autoCapitalize="sentences"
          onInput={(e) => setCustom((e.target as HTMLInputElement).value)} />
      </form>
    </Dialog>
  );
}

export { PITCH_LABEL, PitchThumb };
