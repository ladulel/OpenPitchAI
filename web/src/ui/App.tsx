// App shell: hash routes, library state, import/export, team item views (MainActivity.kt for the web).
import { useEffect, useRef, useState } from 'preact/hooks';
import type { Exercise, Session } from '../model/types';
import { exerciseTitle, sessionTitle } from '../model/types';
import { newExercise, newSession } from '../model/blank';
import { deleteRecord, getRecord, listLibrary, onLibraryChange, saveRecord, type LibraryRecord } from '../store/library';
import { exportExercisePng, exportFile, exportStoryboard, importFiles, printSession } from '../io/files';
import { sync, type SpaceState, type TeamItem } from '../sync/engine';
import { EditorScreen } from './editor/EditorScreen';
import { HelpGuideScreen, HelpTopicScreen, WelcomeCards } from './HelpScreens';
import { HelpIds, WelcomeGate } from '../help/content';
import { SupportNote } from './SupportUi';
import { offerSupportNote } from './support';
import { HelpSamples, Sandbox, buildSample } from '../help/samples';
import { SessionScreen } from './SessionScreen';
import { StartScreen, recordTitle } from './StartScreen';
import { CreateTeamScreen, DevicesScreen, JoinScreen, TeamScreen } from './TeamScreens';
import { ToastHost, toast, type MenuItem, ICON } from './kit';
import { prefs, setPrefs, usePrefs } from './prefs';
import { useSync } from './useSync';

const readHash = () => (location.hash.startsWith('#/') ? location.hash.slice(1) : '/');
/** A join link arrives as /join#v=1&... (secrets only in the fragment). */
const readJoinLink = () => (/\/join\/?$/.test(location.pathname) && location.hash.startsWith('#v=') ? location.href : null);

/** Samples opened with "Try it": edits live here and nowhere else until Keep a copy. */
const sandboxes = new Map<string, Sandbox>();
/** Where the guide's Back goes when it was opened from the editor menu (null: the guide's own list). */
let helpReturn: string | null = null;

export function go(hash: string) {
  if (/\/join\/?$/.test(location.pathname)) { history.replaceState(null, '', '/' + hash); dispatchEvent(new HashChangeEvent('hashchange')); return; }
  if (location.hash === hash || (hash === '#/' && !location.hash)) { dispatchEvent(new HashChangeEvent('hashchange')); return; }
  location.hash = hash;
}

export function App() {
  usePrefs();
  useSync();
  const [route, setRoute] = useState(readHash());
  const [joinLink, setJoinLink] = useState(readJoinLink());
  const [records, setRecords] = useState<LibraryRecord[] | null>(null);
  /** New, untouched items: saved only once the coach changes something (as on Android). */
  const pending = useRef(new Map<string, { kind: 'session' | 'exercise'; data: Session | Exercise }>());
  const [teamItem, setTeamItem] = useState<TeamItem | null>(null);
  const [dragging, setDragging] = useState(false);
  const fileInput = useRef<HTMLInputElement>(null);

  const [welcome, setWelcome] = useState(false);
  const welcomeChecked = useRef(false);
  const refresh = () => listLibrary().then(setRecords);
  useEffect(() => {
    void refresh();
    const off = onLibraryChange(() => { void refresh(); });
    const onHash = () => { setRoute(readHash()); setJoinLink(readJoinLink()); };
    addEventListener('hashchange', onHash);
    if (JSON.stringify(readHash()) !== JSON.stringify(route)) onHash(); // the address changed before anyone was listening
    return () => { off(); removeEventListener('hashchange', onHash); };
  }, []);
  // The three welcome cards: only a truly fresh browser profile (never seen, empty library) at the start screen.
  // A profile that already has items is marked as having seen them, silently.
  useEffect(() => {
    if (records === null || welcomeChecked.current) return;
    welcomeChecked.current = true;
    const d = WelcomeGate.decide(prefs().welcomeSeen, records.length);
    if (d === 'MARK_SEEN_SILENTLY') setPrefs({ welcomeSeen: true });
    else if (d === 'SHOW' && !readJoinLink() && readHash() === '/') setWelcome(true);
  }, [records]);
  const closeWelcome = () => { setWelcome(false); setPrefs({ welcomeSeen: true }); };
  useEffect(() => sync.subscribe(() => { const n = sync.status.notice; if (n) { sync.status = { ...sync.status, notice: null }; toast(n, undefined, 6000); } }), []);

  // Files: drop anywhere, the Open button, and (installed desktop app) "Open with".
  const doImport = async (files: File[]) => {
    if (!files.length) return;
    const r = await importFiles(files, getRecord);
    if (r.errors.length) toast(r.errors[0], undefined, 7000);
    if (r.count === 1 && r.opened) { await refresh(); openRecord(r.opened); }
    else if (r.count > 1) toast(`Imported ${r.count} items`);
  };
  useEffect(() => {
    const over = (e: DragEvent) => { if (e.dataTransfer?.types.includes('Files')) { e.preventDefault(); setDragging(true); } };
    const leave = (e: DragEvent) => { if (!e.relatedTarget) setDragging(false); };
    const drop = (e: DragEvent) => { e.preventDefault(); setDragging(false); void doImport([...(e.dataTransfer?.files ?? [])]); };
    addEventListener('dragover', over); addEventListener('dragleave', leave); addEventListener('drop', drop);
    const lq = (window as any).launchQueue;
    lq?.setConsumer?.(async (params: { files: FileSystemFileHandle[] }) => { const fs = await Promise.all(params.files.map((h) => h.getFile())); void doImport(fs); });
    return () => { removeEventListener('dragover', over); removeEventListener('dragleave', leave); removeEventListener('drop', drop); };
  }, []);

  const openHelpFromEditor = () => { helpReturn = location.hash; go(`#/help/${HelpIds.FROM_EDITOR}`); };
  const openRecord = (r: LibraryRecord) => go(r.kind === 'session' ? `#/s/${r.id}` : `#/e/${r.id}`);
  const pickFile = () => fileInput.current?.click();
  const style = () => prefs().iconStyle;

  const shareTo = async (r: LibraryRecord, sid: string) => { await sync.share(sid, r); toast(`Shared “${recordTitle(r)}” with ${sync.space(sid)?.name || 'the team'}`); offerSupportNote(); };
  const unshareFrom = async (r: LibraryRecord, sid: string) => { const id = r.shared?.[sid]; if (id) { await sync.unshare(sid, id); toast('No longer shared'); } };
  const teamMenu = async (id: string): Promise<MenuItem[]> => {
    const rec = await getRecord(id);
    if (!rec) return [];
    return sync.teams().filter((t) => !t.removed && !t.gone).map((t) => rec.shared?.[t.sid]
      ? { label: `Stop sharing with ${t.name || 'team'}`, icon: ICON.unlink, onClick: () => void unshareFrom(rec, t.sid) }
      : { label: `Share with ${t.name || 'team'}`, icon: ICON.group, onClick: () => void shareTo(rec, t.sid) });
  };

  const onOpenTeamItem = async (s: SpaceState, it: TeamItem) => {
    if (it.author === s.memberId) {
      const mine = (await listLibrary()).find((r) => r.shared?.[s.sid] === it.id);
      if (mine) { openRecord(mine); return; }
    }
    setTeamItem(it);
    go(`#/team/${s.sid}/i/${it.id}`);
  };
  const copied = (r: LibraryRecord) => toast(`Copied “${recordTitle(r)}” to your library`, { label: 'Open', run: () => openRecord(r) });

  if (joinLink) return <Shell><JoinScreen go={go} link={joinLink} /></Shell>;
  if (records === null) return <Shell><div /></Shell>;
  const parts = route.split('/').filter(Boolean);
  /** Leaves a route only if the record is really gone (not merely newer than the last library refresh). */
  const ifMissing = (id: string, to: string) => setTimeout(() => { void getRecord(id).then((r) => { if (r) void refresh(); else go(to); }); }, 0);
  const byId = (id: string) => records.find((r) => r.id === id) ?? (pending.current.has(id) ? ({ id, ...pending.current.get(id)!, createdAt: '', updatedAt: '' } as LibraryRecord) : undefined);
  const save = async (kind: 'session' | 'exercise', data: Session | Exercise) => { pending.current.delete(data.id); await saveRecord(kind, data); };

  let screen: preact.ComponentChildren = null;
  const p0 = parts[0];
  if (p0 === 'e' && parts[1]) {
    const r = byId(parts[1]);
    if (!r || r.kind !== 'exercise') ifMissing(parts[1], '#/');
    else {
      const ex = r.data as Exercise;
      screen = <ExerciseRoute key={ex.id} ex={ex} teamMenu={teamMenu} onHelp={openHelpFromEditor}
        onChange={(e) => void save('exercise', e)}
        onBack={() => go('#/')}
        onStartSession={async (e) => {
          await save('exercise', e);
          const s: Session = { ...newSession(), exercises: [{ ...e, id: e.id, durationMinutes: e.durationMinutes ?? 15 }] };
          await save('session', s);
          go(`#/s/${s.id}`);
        }}
        onSaveProgression={async (e) => { await save('exercise', e); return () => go(`#/e/${e.id}`); }} />;
    }
  } else if (p0 === 's' && parts[1]) {
    const r = byId(parts[1]);
    if (!r || r.kind !== 'session') ifMissing(parts[1], '#/');
    else {
      const s = r.data as Session;
      if (parts[2] === 'e' && parts[3]) {
        const ex = s.exercises.find((e) => e.id === parts[3]);
        if (!ex) setTimeout(() => go(`#/s/${s.id}`), 0);
        else screen = (
          <EditorScreen key={ex.id} exercise={ex} inSession
            onChange={async (changed) => { const cur = (await getRecord(s.id))?.data as Session | undefined ?? s; await save('session', { ...cur, exercises: cur.exercises.map((e) => (e.id === changed.id ? changed : e)) }); }}
            onBack={() => go(`#/s/${s.id}`)} onHelp={openHelpFromEditor}
            onSaveProgression={async (e) => {
              // Right after the exercise it grew from.
              const cur = (await getRecord(s.id))?.data as Session | undefined ?? s;
              const i = cur.exercises.findIndex((x) => x.id === e.parentExerciseId), at = i < 0 ? cur.exercises.length : i + 1;
              await save('session', { ...cur, exercises: [...cur.exercises.slice(0, at), e, ...cur.exercises.slice(at)] });
              return () => go(`#/s/${s.id}/e/${e.id}`);
            }}
            onExportPng={(e) => void exportExercisePng(e, style())} onExportFile={(e) => void exportFile('exercise', e)} />
        );
      } else {
        screen = <SessionRoute key={s.id} session={s} teamMenu={teamMenu}
          onChange={(next) => void save('session', next)}
          onOpenExercise={(e) => go(`#/s/${s.id}/e/${e.id}`)}
          onCreateExercise={async () => {
            const cur = (await getRecord(s.id))?.data as Session | undefined ?? s;
            const ex = newExercise(10);
            await save('session', { ...cur, exercises: [...cur.exercises, ex] });
            go(`#/s/${s.id}/e/${ex.id}`);
          }} />;
      }
    }
  } else if (p0 === 'help') {
    const topicId = parts[1];
    const night = prefs().night;
    const leave = () => { const to = helpReturn; helpReturn = null; go(to ?? '#/'); };
    screen = topicId
      ? <HelpTopicScreen key={topicId} id={topicId} night={night}
          onBack={() => { const to = helpReturn; helpReturn = null; go(to ?? '#/help'); }}
          onTry={(key) => { const ex = buildSample(key); if (!ex) return; sandboxes.set(key, new Sandbox(ex, (e) => saveRecord('exercise', e))); go(`#/sample/${key}`); }} />
      : <HelpGuideScreen night={night} onBack={leave} onOpen={(t) => go(`#/help/${t.id}`)} onWelcome={() => setWelcome(true)} />;
  } else if (p0 === 'sample' && parts[1] && HelpSamples.ALL.includes(parts[1] as never)) {
    const key = parts[1];
    let sb = sandboxes.get(key);
    if (!sb) { const ex = buildSample(key)!; sb = new Sandbox(ex, (e) => saveRecord('exercise', e)); sandboxes.set(key, sb); }
    const box = sb;
    screen = <EditorScreen key={box.sample.id} exercise={box.current} inSession={false}
      onChange={(e) => box.edited(e)}
      onBack={() => { sandboxes.delete(key); go(`#/help/${HelpSamples.TOPIC[key]}`); }}
      sample={{ onKeep: async (e) => {
        box.edited(e);
        const copy = await box.keep();
        sandboxes.delete(key);
        toast('Saved a copy to your library');
        go(`#/e/${copy.id}`);
      } }}
      onHelp={() => { helpReturn = location.hash; go(`#/help/${HelpIds.FROM_EDITOR}`); }}
      onExportPng={(e) => void exportExercisePng(e, style())} onExportFile={(e) => void exportFile('exercise', e)} />;
  } else if (p0 === 'team-new') screen = <CreateTeamScreen go={go} />;
  else if (p0 === 'join') screen = <JoinScreen go={go} link={null} />;
  else if (p0 === 'devices') screen = <DevicesScreen go={go} />;
  else if (p0 === 'team' && parts[1]) {
    const sid = parts[1];
    if (parts[2] === 'i' && parts[3]) {
      screen = <TeamItemRoute sid={sid} itemId={parts[3]} exId={parts[4] === 'e' ? parts[5] : undefined} initial={teamItem} onCopied={copied} />;
    } else screen = <TeamScreen sid={sid} tab={parts[2] ?? 'library'} go={go} onOpenItem={(s, it) => void onOpenTeamItem(s, it)} onCopied={copied} />;
  } else {
    screen = (
      <StartScreen records={records} go={go}
        onNewExercise={() => { const e = newExercise(); pending.current.set(e.id, { kind: 'exercise', data: e }); go(`#/e/${e.id}`); }}
        onNewSession={() => { const s = newSession(); pending.current.set(s.id, { kind: 'session', data: s }); go(`#/s/${s.id}`); }}
        onOpen={openRecord}
        onDelete={async (r) => {
          await deleteRecord(r.id);
          toast(`Deleted ${recordTitle(r)}`, { label: 'Undo', run: () => void saveRecord(r.kind, r.data) });
        }}
        onExport={(r) => void exportFile(r.kind, r.data)}
        onExportPng={(r) => void exportExercisePng(r.data as Exercise, style())}
        onImport={pickFile}
        onShare={(r, sid) => void shareTo(r, sid)}
        onUnshare={(r, sid) => void unshareFrom(r, sid)} />
    );
  }
  return (
    <Shell>
      {screen}
      {/* iOS Safari greys out files whose type it does not know, so the accept list stays permissive there. */}
      <input ref={fileInput} type="file" multiple class="visually-hidden" tabIndex={-1} aria-hidden="true"
        accept={/iPhone|iPad|iPod/.test(navigator.userAgent) ? undefined : '.openpitchai,.json,application/json,application/vnd.openpitchai+json'}
        onChange={(e) => { const t = e.target as HTMLInputElement; void doImport([...(t.files ?? [])]); t.value = ''; }} />
      {welcome && <WelcomeCards night={prefs().night} onClose={closeWelcome} />}
      {dragging && <div class="drop-hint"><span class="t-title-large">Drop .openpitchai files to open them</span></div>}
    </Shell>
  );
}

function Shell({ children }: { children: preact.ComponentChildren }) {
  return <>{children}<SupportNote /><ToastHost /></>;
}

function useAsyncMenu(id: string, teamMenu: (id: string) => Promise<MenuItem[]>) {
  const [items, setItems] = useState<MenuItem[]>([]);
  useSync();
  useEffect(() => { void teamMenu(id).then(setItems); }, [id, sync.teams().length]);
  return items;
}

function ExerciseRoute(p: { ex: Exercise; teamMenu: (id: string) => Promise<MenuItem[]>; onHelp: () => void; onChange: (e: Exercise) => void; onBack: () => void; onStartSession: (e: Exercise) => void; onSaveProgression: (e: Exercise) => Promise<() => void> }) {
  const items = useAsyncMenu(p.ex.id, p.teamMenu);
  return <EditorScreen exercise={p.ex} inSession={false} onChange={p.onChange} onBack={p.onBack} onStartSession={p.onStartSession} onHelp={p.onHelp} onSaveProgression={p.onSaveProgression}
    extraMenu={() => items} onExportPng={(e) => void exportExercisePng(e, prefs().iconStyle)} onExportFile={(e) => void exportFile('exercise', e)} />;
}

function SessionRoute(p: { session: Session; teamMenu: (id: string) => Promise<MenuItem[]>; onChange: (s: Session) => void; onOpenExercise: (e: Exercise) => void; onCreateExercise: () => void }) {
  const items = useAsyncMenu(p.session.id, p.teamMenu);
  const s = p.session;
  return <SessionScreen session={s} onChange={p.onChange} onOpenExercise={p.onOpenExercise} onCreateExercise={p.onCreateExercise} onBack={() => go('#/')}
    library={async () => (await listLibrary()).filter((r) => r.kind === 'exercise').map((r) => r.data as Exercise)}
    onExportFile={() => void exportFile('session', s)} onExportStoryboard={() => void exportStoryboard(s, prefs().iconStyle)} onPrint={() => printSession(s, prefs().iconStyle)}
    extraMenu={items} />;
}

/** Read-only view of a team item by another coach (or an item whose local copy is gone). */
function TeamItemRoute(p: { sid: string; itemId: string; exId?: string; initial: TeamItem | null; onCopied: (r: LibraryRecord) => void }) {
  const [it, setIt] = useState<TeamItem | null>(p.initial && p.initial.id === p.itemId ? p.initial : null);
  const s = sync.space(p.sid);
  useEffect(() => { sync.teamItems(p.sid).then((l) => { const f = l.find((x) => x.id === p.itemId); if (f) setIt(f); else if (!it) go(`#/team/${p.sid}`); }); }, [p.sid, p.itemId, s?.since]);
  if (!it || !s) return null;
  const author = it.author === s.memberId ? 'You' : sync.memberName(s, it.author);
  const copy = async () => p.onCopied(await sync.copyToMyWork(it));
  if (it.kind === 'exercise' || p.exId) {
    const ex = it.kind === 'exercise' ? (it.data as Exercise) : (it.data as Session).exercises.find((e) => e.id === p.exId);
    if (!ex) return null;
    return <EditorScreen key={ex.id} exercise={ex} inSession={false} onChange={() => {}} readOnly={{ author, onCopy: () => void copy() }}
      onBack={() => go(p.exId ? `#/team/${p.sid}/i/${p.itemId}` : `#/team/${p.sid}`)}
      onExportPng={(e) => void exportExercisePng(e, prefs().iconStyle)} onExportFile={(e) => void exportFile('exercise', e)} />;
  }
  const sess = it.data as Session;
  return <SessionScreen session={sess} readOnly={{ author, onCopy: () => void copy() }} onChange={() => {}} onCreateExercise={() => {}} library={async () => []}
    onOpenExercise={(e) => go(`#/team/${p.sid}/i/${p.itemId}/e/${e.id}`)} onBack={() => go(`#/team/${p.sid}`)}
    onExportFile={() => void exportFile('session', sess)} onExportStoryboard={() => void exportStoryboard(sess, prefs().iconStyle)} onPrint={() => printSession(sess, prefs().iconStyle)} />;
}

export { exerciseTitle, sessionTitle };
