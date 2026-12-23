// EditorScreen.kt for the web: docked or floating tools, portrait dock or split rails, autosave, shortcuts.
import { useEffect, useLayoutEffect, useMemo, useReducer, useRef, useState } from 'preact/hooks';
import { EditorController, shouldOfferTurnToFit, type Tool } from '../../editor/controller';
import { isTyping } from '../../editor/gestures';
import type { Exercise, G } from '../../model/types';
import { toG, fromG } from '../../model/codec';
import * as Ops from '../../model/ops';
import { tidySummary, tidyChanged } from '../../model/tidy';
import { ITEM_SIZE_MULT } from '../../model/tokens';
import { blankG } from '../../model/blank';
import { PitchThumb, ToolArt } from '../art';
import { DIVIDER, Icon, ICON, IconButton, InlineTitle, MenuButton, MOD, overlayOpen, toast, useMedia, useViewport, type MenuItem } from '../kit';
import { prefs, setPrefs, usePrefs } from '../prefs';
import { DOCK } from '../theme';
import { Board } from './Board';
import { DockMemory, DRAW_RAIL, PLACE_RAIL, PLAIN_DASHED, PLAIN_SOLID, SLOT_KEY, ToolDock, ToolRail, ToolTray, hasTray, slotOf, type Slot } from './Dock';
import { CoCoach } from './CoCoach';
import { ConnectSheet } from './ConnectSheet';
import { SelectionBar } from './SelectionBar';
import { ExerciseDetailsSheet, PitchSheet, PlayerLabelDialog, PRESET_SHORT, ShortcutsSheet, TextPromptDialog } from './Sheets';

export interface EditorProps {
  exercise: Exercise;
  inSession: boolean;
  onChange: (e: Exercise) => void;
  onBack: () => void;
  onStartSession?: (e: Exercise) => void;
  onExportPng: (e: Exercise) => void;
  onExportFile: (e: Exercise) => void;
  extraMenu?: (e: Exercise) => MenuItem[];
  /** Team items by other coaches: view only. */
  readOnly?: { author: string; onCopy: () => void };
  /** A "Try it" sample from the guide: edits stay in memory (onChange is the sandbox, never the library); Keep a copy saves a new exercise. */
  sample?: { onKeep: (e: Exercise) => void };
  /** Saves a Co-Coach suggestion as a new exercise that links back to this one, and says how to open it. */
  onSaveProgression?: (e: Exercise) => Promise<() => void>;
  /** The menu's "How to use" entry (opens the Drawing topic). */
  onHelp?: () => void;
}

const empty = (g: G) => Ops.itemCount(g) === 0;
/** A second press of P walks the Pass cell: Pass, Counter, Line, Dashed line, and round again. */
const nextPassVariant = (t: Extract<Tool, { t: 'line' }>): Tool =>
  t.plain ? (t.style === 'SOLID_PASS' ? PLAIN_DASHED : { t: 'line', style: 'SOLID_PASS' })
    : t.style === 'TRANSITION_COUNTER' ? PLAIN_SOLID : { t: 'line', style: 'TRANSITION_COUNTER' };
const shownHints = new Set<string>();

function useSize(ref: { current: HTMLElement | null }) {
  const [s, setS] = useState({ w: 0, h: 0 });
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    let f = 0;
    const ro = new ResizeObserver(() => { cancelAnimationFrame(f); f = requestAnimationFrame(() => { const r = el.getBoundingClientRect(); setS({ w: r.width, h: r.height }); }); });
    ro.observe(el);
    return () => { cancelAnimationFrame(f); ro.disconnect(); };
  }, [ref.current]);
  return s;
}

export function EditorScreen(p: EditorProps) {
  const pr = usePrefs();
  const ctrl = useMemo(() => {
    const g = toG(p.exercise.graphic);
    const c = new EditorController(g, p.readOnly ? { t: 'select' } : empty(g) ? { t: 'player', team: 'HOME' } : { t: 'select' });
    c.autoOrient = !p.readOnly && empty(g) && !prefs().orientationChosen.includes(p.exercise.id);
    return c;
  }, [p.exercise.id]);
  const mem = useMemo(() => new DockMemory(), [p.exercise.id]);
  const [, bump] = useReducer((x: number) => x + 1, 0);
  const [meta, setMeta] = useState(p.exercise);
  const metaRef = useRef(meta);
  metaRef.current = meta;
  const saved = useRef<{ g: G; meta: Exercise }>({ g: ctrl.graphic, meta: p.exercise });
  const onChange = useRef(p.onChange);
  onChange.current = p.onChange;

  ctrl.night = pr.night;
  ctrl.iconStyle = pr.iconStyle;
  ctrl.itemScale = ITEM_SIZE_MULT[pr.itemSize];

  const snapshot = (): Exercise => {
    const m = metaRef.current;
    const out: Exercise = { ...m, graphic: fromG(ctrl.graphic) };
    if (!out.title?.trim()) delete out.title;
    return out;
  };
  const flush = () => {
    if (p.readOnly) return;
    if (saved.current.g !== ctrl.graphic || saved.current.meta !== metaRef.current) {
      saved.current = { g: ctrl.graphic, meta: metaRef.current };
      onChange.current(snapshot());
    }
  };

  // Re-render on every controller change; autosave 300 ms after the last edit.
  useEffect(() => {
    let timer = 0;
    const unsub = ctrl.subscribe(() => {
      bump(0);
      // An automatic flip of an untouched pitch is not an edit: move the save baseline with it.
      if (empty(ctrl.graphic) && empty(saved.current.g) && saved.current.g !== ctrl.graphic && ctrl.autoOrient) saved.current = { ...saved.current, g: ctrl.graphic };
      if (!ctrl.autoOrient && empty(ctrl.graphic) && ctrl.orientationChosen && !prefs().orientationChosen.includes(p.exercise.id)) {
        setPrefs({ orientationChosen: [...prefs().orientationChosen, p.exercise.id].slice(-200) });
      }
      if (!empty(ctrl.graphic)) ctrl.autoOrient = false;
      clearTimeout(timer);
      timer = window.setTimeout(flush, 300);
    });
    const onHide = () => { if (document.visibilityState === 'hidden') flush(); };
    document.addEventListener('visibilitychange', onHide);
    window.addEventListener('pagehide', flush);
    return () => { unsub(); clearTimeout(timer); flush(); document.removeEventListener('visibilitychange', onHide); window.removeEventListener('pagehide', flush); };
  }, [ctrl]);
  useEffect(() => { const t = setTimeout(flush, 300); return () => clearTimeout(t); }, [meta]);

  const [labelEdit, setLabelEdit] = useState<{ x: number; y: number; id: string | null; initial: string } | null>(null);
  const [playerEdit, setPlayerEdit] = useState<string | null>(null);
  const [sheet, setSheet] = useState<'pitch' | 'details' | 'keys' | 'ai' | null>(null);
  const [transientHint, setTransientHint] = useState<string | null>(null);

  const say = (msg: string, undo = true) => toast(msg, undo ? { label: 'Undo', run: () => ctrl.undo() } : undefined);
  const pick = (t: Tool) => { ctrl.tool = t; mem.note(t); ctrl.radial = null; ctrl.selection = new Set(); ctrl.changed(); };
  const onClear = () => { if (!empty(ctrl.graphic)) { ctrl.clearPitch(); say('Pitch cleared'); } };
  const onDelete = () => { const n = ctrl.selection.size; if (n) { ctrl.deleteSelection(); say(n === 1 ? 'Deleted' : `Deleted ${n} items`); } };
  const onTidy = () => { const r = ctrl.tidy(); say(tidySummary(r), tidyChanged(r)); };
  const onPreset = (preset: import('../../model/types').PitchPreset) => {
    if (preset === ctrl.graphic.pitch) return;
    const off = ctrl.setPreset(preset);
    if (off > 0) {
      toast(off === 1 ? '1 item is off the pitch' : `${off} items are off the pitch`,
        { label: 'Fit them', run: () => ctrl.fitIntoPitch() }, 7000, { label: 'Undo', run: () => ctrl.undo() });
    }
  };
  const turnFitDismissed = pr.turnFitDismissed.includes(p.exercise.id);
  const showTurnFit = !p.readOnly && ctrl.zoom <= 1.001 && !ctrl.dragging && shouldOfferTurnToFit(ctrl.graphic, ctrl.viewW, ctrl.viewH, ctrl.fitInsets, turnFitDismissed, !!ctrl.diff);
  const editSelected = () => {
    if (ctrl.selection.size !== 1) return;
    const id = [...ctrl.selection][0];
    const l = ctrl.graphic.labels.find((x) => x.id === id);
    if (l) setLabelEdit({ x: l.x, y: l.y, id, initial: l.text });
    else if (ctrl.graphic.players.some((x) => x.id === id)) setPlayerEdit(id);
  };

  // Hint pills for Move / Eraser: first pick per app run, and Move again after a tap on empty grass.
  const lastTaps = useRef(ctrl.emptyTaps);
  useEffect(() => {
    const key = ctrl.tool.t;
    if (transientHint !== key) setTransientHint(null);
    if ((key === 'select' || key === 'eraser') && !shownHints.has(key) && !p.readOnly) { shownHints.add(key); setTransientHint(key); }
  }, [ctrl.tool]);
  if (ctrl.emptyTaps !== lastTaps.current) {
    lastTaps.current = ctrl.emptyTaps;
    if (ctrl.tool.t === 'select' && transientHint !== 'select') setTimeout(() => setTransientHint('select'), 0);
  }
  useEffect(() => { if (!transientHint) return; const t = setTimeout(() => setTransientHint(null), 3500); return () => clearTimeout(t); }, [transientHint, ctrl.emptyTaps]);

  // Keyboard (desktop).
  useEffect(() => {
    if (p.readOnly) return;
    const onKey = (e: KeyboardEvent) => {
      if (isTyping(e) || overlayOpen() || e.defaultPrevented) return;
      const mod = e.ctrlKey || e.metaKey;
      const k = e.key;
      const done = () => { e.preventDefault(); };
      // While a suggestion is shown, the only shortcut is Esc to turn it down.
      if (ctrl.diff) { if (k === 'Escape') { done(); ctrl.rejectDiff(); } return; }
      if (k === '/' && !mod && !e.altKey) { const ask = document.getElementById('cocoach-input'); if (ask) { done(); ask.focus(); } return; }
      if (mod && k.toLowerCase() === 'z') { done(); if (e.shiftKey) ctrl.redo(); else ctrl.undo(); return; }
      if (mod && k.toLowerCase() === 'y') { done(); ctrl.redo(); return; }
      if (mod && k.toLowerCase() === 'd') { done(); if (ctrl.selection.size) ctrl.duplicateSelection(); return; }
      if (mod && k.toLowerCase() === 'a') { done(); ctrl.tool = { t: 'select' }; ctrl.selectAll(); return; }
      if (mod && k.toLowerCase() === 's') { done(); toast('Everything saves automatically on this device.'); return; }
      if (mod || e.altKey) return;
      if (k === 'Escape') { if (ctrl.radial) { ctrl.radial = null; ctrl.changed(); } else ctrl.clearSelection(); return; }
      if (k === 'Delete' || k === 'Backspace') { done(); onDelete(); return; }
      if (k === 'Enter') { if (ctrl.selection.size === 1) { done(); editSelected(); } return; }
      if (k.startsWith('Arrow') && ctrl.selection.size) {
        done();
        const tr = ctrl.transform();
        const step = (e.shiftKey ? 10 : 1) / tr.k * Math.max(1, ctrl.density);
        ctrl.nudgeSelection(k === 'ArrowLeft' ? -step : k === 'ArrowRight' ? step : 0, k === 'ArrowUp' ? -step : k === 'ArrowDown' ? step : 0);
        return;
      }
      if ((k === '[' || k === ']') && ctrl.selection.size) { done(); ctrl.rotateSelection(k === ']' ? 15 : -15); return; }
      if ((k === '+' || k === '=') && ctrl.selection.size) { done(); ctrl.scaleSelection(1.18); return; }
      if (k === '-' && ctrl.selection.size) { done(); ctrl.scaleSelection(0.85); return; }
      if (k === '+' || k === '=') { done(); ctrl.zoomAt(1.25, ctrl.viewW / 2, ctrl.viewH / 2); return; }
      if (k === '-') { done(); ctrl.zoomAt(0.8, ctrl.viewW / 2, ctrl.viewH / 2); return; }
      if (k === '0') { done(); ctrl.resetCamera(); return; }
      if (k === '?') { done(); setSheet('keys'); return; }
      if (k.toLowerCase() === 't' && !e.shiftKey) { done(); onTidy(); return; }
      const slot = (Object.keys(SLOT_KEY) as Slot[]).find((s) => SLOT_KEY[s] === k.toUpperCase());
      if (slot) {
        done();
        // A second press on a shared cell cycles its variants (Pass/Counter, Box/Ellipse/Text, gear types).
        if (slotOf(ctrl.tool) === slot && slot === 'ZONE') pick(ctrl.tool.t === 'label' ? { t: 'zone', shape: 'RECTANGLE' } : ctrl.tool.t === 'zone' && ctrl.tool.shape === 'RECTANGLE' ? { t: 'zone', shape: 'ELLIPSE' } : { t: 'label' });
        else if (slotOf(ctrl.tool) === slot && slot === 'PASS' && ctrl.tool.t === 'line') pick(nextPassVariant(ctrl.tool));
        else pick(mem.toolFor(slot));
        return;
      }
      // L is the plain Line (no arrowhead); a second press switches between solid and dashed.
      if (k.toLowerCase() === 'l' && !e.shiftKey) { done(); pick(ctrl.tool.t === 'line' && ctrl.tool.plain && ctrl.tool.style === 'SOLID_PASS' ? PLAIN_DASHED : PLAIN_SOLID); }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [ctrl, p.readOnly]);

  // ---- layout ----
  const vp = useViewport();
  const landscape = vp.w > vp.h && vp.w >= 560;
  const floating = pr.floating && !p.readOnly;
  const fine = useMedia('(hover: hover) and (pointer: fine)');
  const stageRef = useRef<HTMLDivElement>(null);
  const topRef = useRef<HTMLDivElement>(null);
  const bottomRef = useRef<HTMLDivElement>(null);
  const leftRef = useRef<HTMLDivElement>(null);
  const rightRef = useRef<HTMLDivElement>(null);
  const coRef = useRef<HTMLDivElement>(null);
  const stage = useSize(stageRef);
  const dockBar = useRef<HTMLDivElement>(null);
  const dockSize = useSize(dockBar);

  useLayoutEffect(() => {
    // No trays or selection bar show over a suggestion, so the pitch gets their space.
    const bare = p.readOnly || !!ctrl.diff;
    const reserve = bare ? 0 : DOCK.overlayReserve, lane = bare ? 0 : DOCK.sideLane;
    const none = { left: 0, top: 0, right: 0, bottom: 0 };
    let fit = none, chrome = none;
    const st = stageRef.current?.getBoundingClientRect();
    if (!floating) {
      if (!landscape) fit = { ...none, bottom: reserve };
      else fit = pr.leftHanded ? { ...none, left: lane } : { ...none, right: lane };
    } else if (st) {
      const rel = (el: HTMLElement | null) => el?.getBoundingClientRect();
      if (!landscape) {
        const top = rel(topRef.current), bot = rel(bottomRef.current);
        const topEdge = top ? top.bottom - st.top : 0;
        const dockEdge = bot ? bot.top - st.top : st.height;
        chrome = { ...none, top: topEdge, bottom: st.height - dockEdge };
        fit = { ...none, top: topEdge + 4, bottom: st.height - dockEdge + reserve };
      } else {
        const l = rel(leftRef.current), r = rel(rightRef.current), t = rel(topRef.current), co = rel(coRef.current);
        const gap = 4;
        chrome = { left: (l ? l.right - st.left : 0) + gap, right: (r ? st.right - r.left : 0) + gap, top: (t ? t.bottom - st.top : 0) + gap, bottom: co ? st.bottom - co.top + gap : 0 };
        fit = pr.leftHanded ? { ...chrome, left: chrome.left + lane } : { ...chrome, right: chrome.right + lane };
      }
    }
    const same = (a: typeof none, b: typeof none) => a.left === b.left && a.right === b.right && a.top === b.top && a.bottom === b.bottom;
    if (!same(fit, ctrl.fitInsets) || !same(chrome, ctrl.chromeInsets)) {
      ctrl.fitInsets = fit; ctrl.chromeInsets = chrome;
      ctrl.autoOrientNow();
      ctrl.changed();
    }
  });

  const night = pr.night;
  const dockProps = { ctrl, mem, onPick: pick, night, showKeys: fine };
  const snapshotNow = () => { flush(); return snapshot(); };

  // "How to use" sits at the bottom of the menu, below a divider.
  const helpItem: MenuItem[] = p.onHelp ? [DIVIDER, { label: 'How to use', icon: ICON.help, onClick: () => { flush(); p.onHelp!(); } }] : [];
  const menu: (MenuItem | null | false)[] = p.readOnly ? [
    { label: 'Exercise details', icon: ICON.notes, onClick: () => setSheet('details') },
    DIVIDER,
    { label: 'Export image (PNG)', icon: ICON.image, onClick: () => p.onExportPng(snapshot()) },
    { label: 'Export .openpitchai file', icon: ICON.share, onClick: () => p.onExportFile(snapshot()) },
    ...helpItem,
  ] : [
    { label: 'Exercise details', icon: ICON.notes, onClick: () => setSheet('details') },
    !p.inSession && p.onStartSession ? { label: 'Add to new session', icon: ICON.playlistAdd, onClick: () => p.onStartSession!(snapshotNow()) } : null,
    { label: 'Tidy layout', icon: ICON.tidy, disabled: !!ctrl.diff, onClick: onTidy, hint: fine ? 'T' : undefined },
    DIVIDER,
    { label: 'Export image (PNG)', icon: ICON.image, onClick: () => p.onExportPng(snapshotNow()) },
    { label: 'Export .openpitchai file', icon: ICON.share, onClick: () => p.onExportFile(snapshotNow()) },
    ...(p.extraMenu ? p.extraMenu(snapshotNow()) : []),
    DIVIDER,
    { label: pr.iconStyle === 'TACTICAL_PAWN' ? 'Show players as badges' : 'Show players as pawns', icon: ICON.soccer, onClick: () => setPrefs({ iconStyle: pr.iconStyle === 'TACTICAL_PAWN' ? 'BADGE' : 'TACTICAL_PAWN' }) },
    { label: night ? 'Daylight Studio' : 'Night Studio', icon: night ? ICON.sun : ICON.moon, onClick: () => setPrefs({ night: !night }) },
    { label: 'Floating tools', icon: ICON.fullscreen, toggle: pr.floating, onClick: () => setPrefs({ floating: !pr.floating }) },
    p.sample ? null : { label: 'Co-Coach bar', icon: ICON.sparkle, toggle: pr.coCoachBar, disabled: !!ctrl.diff, onClick: () => setPrefs({ coCoachBar: !pr.coCoachBar }) },
    p.sample ? null : { label: 'Connect your AI', icon: ICON.key, disabled: !!ctrl.diff, onClick: () => setSheet('ai') },
    landscape ? { label: pr.leftHanded ? 'Right-handed rails' : 'Left-handed rails', icon: ICON.swapH, onClick: () => setPrefs({ leftHanded: !pr.leftHanded }) } : null,
    fine ? { label: 'Keyboard shortcuts', icon: ICON.keyboard, onClick: () => setSheet('keys'), hint: '?' } : null,
    ...helpItem,
  ];

  const co = !p.readOnly && !p.sample && pr.coCoachBar && (
    <CoCoach ctrl={ctrl} meta={meta} setMeta={setMeta} metaNow={() => metaRef.current} snapshot={snapshotNow} onSaveProgression={p.onSaveProgression} onConnect={() => setSheet('ai')} />
  );
  /** Tools stand down while a suggestion is shown: accept or reject it first. */
  const idle = { inert: !!ctrl.diff } as object;

  const compact = landscape;
  const topBar = (
    <div class="topbar">
      <IconButton path={ICON.back} label="Back" onClick={() => { flush(); p.onBack(); }} />
      <InlineTitle value={meta.title ?? ''} placeholder="Untitled exercise" label="Exercise title" readOnly={!!p.readOnly}
        onChange={(v) => setMeta({ ...metaRef.current, title: v })} />
      {p.readOnly ? (
        <>
          <span class="author-chip t-label-medium" title="Only the author can edit this item"><Icon path={ICON.view} size={16} />{p.readOnly.author}</span>
          <button type="button" class="filled-btn t-label-large" style={{ margin: '0 4px', minHeight: '40px' }} onClick={p.readOnly.onCopy}>
            <Icon path={ICON.copy} size={18} />Copy to my work
          </button>
        </>
      ) : (
        <>
          {compact && !ctrl.diff && <><PitchChip ctrl={ctrl} onClick={() => setSheet('pitch')} night={night} thumb={vp.w > 900} /><UnitToggle ctrl={ctrl} /><ClearButton ctrl={ctrl} onClear={onClear} /></>}
          <IconButton path={ICON.undo} label="Undo" title={`Undo (${MOD}+Z)`} disabled={!ctrl.canUndo || !!ctrl.diff} onClick={() => ctrl.undo()} />
          <IconButton path={ICON.redo} label="Redo" title={`Redo (${MOD}+Shift+Z)`} disabled={!ctrl.canRedo || !!ctrl.diff} onClick={() => ctrl.redo()} />
        </>
      )}
      <MenuButton label="More options" items={menu} id="editor-menu" />
    </div>
  );
  const sampleStrip = p.sample && (
    <div class="sample-strip" role="status">
      <span class="t-body-medium">Sample: changes aren't saved</span>
      <button type="button" class="text-btn t-label-large" id="sample-keep" onClick={() => p.sample!.onKeep(snapshotNow())}>Keep a copy</button>
    </div>
  );
  const ctxBar = !p.readOnly && (
    <div class="ctxbar" {...idle}>
      <PitchChip ctrl={ctrl} onClick={() => setSheet('pitch')} night={night} thumb={vp.w >= 400} />
      <UnitToggle ctrl={ctrl} />
      <CountStrip ctrl={ctrl} night={night} />
      <ClearButton ctrl={ctrl} onClear={onClear} />
    </div>
  );

  const overlayKind = p.readOnly || ctrl.diff ? 0 : ctrl.dragging ? 0 : ctrl.selection.size ? 1 : hasTray(ctrl.tool) ? 2 : transientHint && transientHint === ctrl.tool.t ? 2 : ctrl.tool.t === 'select' && ctrl.multiSelect ? 2 : 0;
  const overlay = (vertical: boolean) => overlayKind === 1
    ? <SelectionBar ctrl={ctrl} vertical={vertical} night={night} onDelete={onDelete}
        onEditLabel={(id) => { const l = ctrl.graphic.labels.find((x) => x.id === id); if (l) setLabelEdit({ x: l.x, y: l.y, id, initial: l.text }); }}
        onEditPlayer={setPlayerEdit} />
    : overlayKind === 2 ? <ToolTray {...dockProps} vertical={vertical} /> : null;

  const railExtras = (
    <>
      <button type="button" class="rail-action t-label-large" disabled={empty(ctrl.graphic)} onClick={onTidy} title={fine ? 'Tidy layout (T)' : 'Tidy layout'}><Icon path={ICON.tidy} size={20} />Tidy</button>
      <button type="button" class="rail-action danger t-label-large" disabled={!ctrl.selection.size} onClick={onDelete} title="Delete selection (Del)"><Icon path={ICON.trash} size={20} />Trash</button>
    </>
  );
  const hooks = {
    onRequestLabel: (x: number, y: number) => setLabelEdit({ x, y, id: null, initial: '' }),
    onDeleted: (n: number) => say(n === 1 ? 'Deleted' : `Deleted ${n} items`),
    onTouch: () => {},
  };
  const turnChip = showTurnFit && (
    <div class="turn-chip" style={{ top: ctrl.fitInsets.top + 12 + 'px', right: ctrl.fitInsets.right + 12 + 'px' }}>
      <button type="button" class="turn-go t-label-large" onClick={() => { ctrl.turnToFit(); setPrefs({ orientationChosen: [...prefs().orientationChosen.filter((x) => x !== p.exercise.id), p.exercise.id].slice(-200) }); }}
        aria-label={`Turn to fit: rotate the pitch ${ctrl.graphic.isHorizontalPitch ? 'vertical' : 'horizontal'} so it shows larger`}>
        <Icon path={ICON.rotate} size={18} />Turn to fit
      </button>
      <button type="button" class="turn-x" aria-label="Dismiss Turn to fit for this exercise" onClick={() => setPrefs({ turnFitDismissed: [...prefs().turnFitDismissed, p.exercise.id].slice(-500) })}>
        <Icon path={ICON.close} size={16} />
      </button>
    </div>
  );
  const board = <Board ctrl={ctrl} night={night} hooks={hooks} readOnly={!!p.readOnly} overlay={turnChip || null} />;
  const ci = ctrl.chromeInsets;

  let body: preact.ComponentChildren;
  if (p.readOnly) {
    body = (
      <>
        <div class="bar top">{topBar}</div>
        <div class="readonly-banner t-body-small"><Icon path={ICON.info} size={18} />Shared by {p.readOnly.author}. Only they can edit it; copy it to make your own version.</div>
        <div ref={stageRef} class="col">{board}</div>
      </>
    );
  } else if (!floating && !landscape) {
    body = (
      <>
        <div class="bar top">{topBar}{ctxBar}{sampleStrip}</div>
        <div ref={stageRef} class="col" style={{ position: 'relative' }}>
          {board}
          {overlay(false) && <div class="overlay-slot bottom">{overlay(false)}</div>}
        </div>
        {co && <div class="bar co-docked">{co}</div>}
        <div ref={dockBar} class="bar dock" {...idle}><ToolDock {...dockProps} width={dockSize.w || vp.w} /></div>
      </>
    );
  } else if (!floating) {
    const left = pr.leftHanded ? DRAW_RAIL : PLACE_RAIL, right = pr.leftHanded ? PLACE_RAIL : DRAW_RAIL;
    body = (
      <>
        <div class="rail left" {...idle}><ToolRail {...dockProps} slots={left} extra={pr.leftHanded ? railExtras : undefined} /></div>
        <div class="col">
          <div class="bar top">{topBar}{sampleStrip}</div>
          <div ref={stageRef} class="col" style={{ position: 'relative' }}>
            {board}
            {overlay(true) && <div class="overlay-slot side" style={pr.leftHanded ? { left: '8px' } : { right: '8px' }}>{overlay(true)}</div>}
          </div>
          {co && <div class="bar co-docked">{co}</div>}
        </div>
        <div class="rail right" {...idle}><ToolRail {...dockProps} slots={right} extra={pr.leftHanded ? undefined : railExtras} /></div>
      </>
    );
  } else if (!landscape) {
    body = (
      <div ref={stageRef} class="col" style={{ position: 'relative' }}>
        {board}
        <div ref={topRef} class="float-top">
          <div class="float-pill">{topBar}</div>
          <div class="float-pill">{ctxBar}</div>
          {sampleStrip && <div class="float-pill">{sampleStrip}</div>}
        </div>
        <div class="float-bottom">
          {overlay(false) && <div style={{ marginBottom: '8px', maxWidth: '100%', display: 'flex', justifyContent: 'center' }}>{overlay(false)}</div>}
          <div ref={bottomRef} class="float-stack">
            {co && <div class="float-pill">{co}</div>}
            {/* Out of the way during a suggestion: on a small phone the pitch would not fit between the bars. */}
            <div class="float-pill" {...idle} style={ctrl.diff ? { display: 'none' } : undefined}><div ref={dockBar}><ToolDock {...dockProps} width={dockSize.w || vp.w - 16} /></div></div>
          </div>
        </div>
      </div>
    );
  } else {
    const left = pr.leftHanded ? DRAW_RAIL : PLACE_RAIL, right = pr.leftHanded ? PLACE_RAIL : DRAW_RAIL;
    body = (
      <div ref={stageRef} class="col" style={{ position: 'relative' }}>
        {board}
        <div ref={leftRef} class="float-rail left float-pill" {...idle}><div class="rail"><ToolRail {...dockProps} slots={left} extra={pr.leftHanded ? railExtras : undefined} /></div></div>
        <div ref={rightRef} class="float-rail right float-pill" {...idle}><div class="rail"><ToolRail {...dockProps} slots={right} extra={pr.leftHanded ? undefined : railExtras} /></div></div>
        <div ref={topRef} class="float-title float-pill" style={{ left: ci.left + 2 + 'px', right: ci.right + 2 + 'px' }}>{topBar}{sampleStrip}</div>
        {co && <div ref={coRef} class="float-co float-pill" style={{ left: ci.left + 2 + 'px', right: ci.right + 2 + 'px' }}>{co}</div>}
        {overlay(true) && (
          <div class="overlay-slot side" style={{ top: ci.top + 6 + 'px', ...(pr.leftHanded ? { left: ci.left + 6 + 'px' } : { right: ci.right + 6 + 'px' }) }}>{overlay(true)}</div>
        )}
      </div>
    );
  }

  void stage;
  return (
    <div class={'editor' + (landscape && !floating && !p.readOnly ? ' landscape' : '') + (fine ? ' has-hover' : '')}>
      {body}
      {labelEdit && (
        <TextPromptDialog title={labelEdit.id ? 'Edit text' : 'Add text'} initial={labelEdit.initial} hint="e.g. 20 x 30 yd, 2-touch max" onClose={() => setLabelEdit(null)}
          onConfirm={(text) => {
            const e = labelEdit; setLabelEdit(null);
            if (!text.trim()) return;
            if (e.id) ctrl.setLabelText(e.id, text.trim()); else ctrl.placeLabel(e.x, e.y, text.trim());
          }} />
      )}
      {playerEdit && (() => {
        const pl = ctrl.graphic.players.find((x) => x.id === playerEdit);
        if (!pl) return null;
        return <PlayerLabelDialog initial={pl.label} onClose={() => setPlayerEdit(null)} onConfirm={(v) => { setPlayerEdit(null); if (v.trim()) ctrl.setPlayerLabel(pl.id, v.trim()); }} />;
      })()}
      {sheet === 'pitch' && <PitchSheet ctrl={ctrl} itemSize={pr.itemSize} onItemSize={(s) => setPrefs({ itemSize: s })} onPreset={onPreset} onClose={() => setSheet(null)} night={night} />}
      {sheet === 'details' && <ExerciseDetailsSheet exercise={meta} ctrl={ctrl} onChange={(e) => setMeta(e)} onClose={() => setSheet(null)} readOnly={!!p.readOnly} />}
      {sheet === 'ai' && <ConnectSheet onClose={() => setSheet(null)} />}
      {sheet === 'keys' && <ShortcutsSheet onClose={() => setSheet(null)} />}
    </div>
  );
}

function PitchChip(p: { ctrl: EditorController; onClick: () => void; night: boolean; thumb: boolean }) {
  const g = p.ctrl.graphic;
  return (
    <button type="button" class="pitch-chip" onClick={p.onClick} aria-label={`Pitch: ${PRESET_SHORT[g.pitch]}. Change pitch, rotate, overlays, item size and kits`}>
      {p.thumb && <PitchThumb graphic={fromG(blankG(g.pitch, g.isHorizontalPitch))} height={24} night={p.night} style={p.ctrl.iconStyle} />}
      <span class="lbl t-label-large">{PRESET_SHORT[g.pitch]}</span>
      <Icon path={ICON.down} size={20} class="muted" />
    </button>
  );
}

function UnitToggle({ ctrl }: { ctrl: EditorController }) {
  return (
    <div class="unit-toggle" role="radiogroup" aria-label="Units">
      {(['YARDS', 'METERS'] as const).map((u) => (
        <button key={u} type="button" role="radio" aria-checked={ctrl.graphic.displayUnit === u} class="t-label-large" aria-label={u === 'YARDS' ? 'Yards' : 'Metres'}
          onClick={() => ctrl.setUnit(u)}>{u === 'YARDS' ? 'yd' : 'm'}</button>
      ))}
    </div>
  );
}

function ClearButton({ ctrl, onClear }: { ctrl: EditorController; onClear: () => void }) {
  return (
    <button type="button" class="clear-btn t-label-large" disabled={empty(ctrl.graphic)} onClick={onClear} aria-label="Clear pitch">
      <Icon path={ICON.clear} size={20} />Clear
    </button>
  );
}

function CountStrip({ ctrl, night }: { ctrl: EditorController; night: boolean }) {
  const g = ctrl.graphic;
  const ref = useRef<HTMLDivElement>(null);
  const { w } = useSize(ref);
  const cones = g.equipment.filter((e) => e.type === 'CONE' || e.type === 'DISC_MARKER').length;
  const balls = g.equipment.filter((e) => e.type === 'BALL').length;
  const items: [Tool, number, string][] = [];
  if (g.players.length) items.push([{ t: 'player', team: 'HOME' }, g.players.length, 'players']);
  if (cones) items.push([{ t: 'equipment', type: 'CONE' }, cones, 'cones']);
  if (balls) items.push([{ t: 'equipment', type: 'BALL' }, balls, 'balls']);
  const desc = items.map(([, n, l]) => `${n} ${n === 1 ? l.slice(0, -1) : l}`).join(', ') || 'Empty pitch';
  const fit = Math.max(0, Math.floor(w / 44));
  return (
    <div ref={ref} class="count-strip" role="status" aria-label={desc}>
      {items.slice(0, fit).map(([tool, n, l]) => (
        <span key={l} class="c t-label-large" aria-hidden="true"><ToolArt tool={tool} g={g} size={18} style={ctrl.iconStyle} night={night} />{n}</span>
      ))}
    </div>
  );
}
