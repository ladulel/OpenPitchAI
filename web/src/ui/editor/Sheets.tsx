// EditorSheets.kt plus the editor's dialogs and (web only) the keyboard shortcut sheet.
import { useState } from 'preact/hooks';
import type { EditorController } from '../../editor/controller';
import type { Exercise, IntensityLoad, PitchPreset, Team } from '../../model/types';
import { INTENSITY_LABEL, INTENSITY_LOADS, PITCH_PRESETS, TEAMS, UNIT_PER_YARD, UNIT_SHORT } from '../../model/types';
import { ITEM_SIZES, ITEM_SIZE_LABEL, type ItemSize } from '../../model/tokens';
import * as Ops from '../../model/ops';
import { blankG } from '../../model/blank';
import { fromG } from '../../model/codec';
import { PitchThumb, ToolArt } from '../art';
import { ColourDot, Dialog, ICON, MOD, Segmented, Sheet, SheetChip, Stepper, TextButton } from '../kit';
import { KITS } from '../theme';
import { teamName } from './SelectionBar';
import { SLOT_KEY, PLACE_RAIL, DRAW_RAIL, DockMemory } from './Dock';

export const PRESET_SHORT: Record<PitchPreset, string> = {
  FULL_11V11: '11v11', HALF_PITCH: 'Half pitch', BUILD_UP_THIRD: 'Build-up third', SET_PIECE_BOX: 'Set-piece box',
  NINE_V_NINE: '9v9', SEVEN_V_SEVEN: '7v7', PENALTY_BOX: 'Penalty box', BLANK_GRASS: 'Blank grass',
};

function PitchGlyph({ horizontal }: { horizontal: boolean }) {
  const w = horizontal ? 22 : 16, h = horizontal ? 16 : 22;
  return (
    <svg width={w} height={h} viewBox={`0 0 ${w} ${h}`} aria-hidden="true">
      <rect x="0.75" y="0.75" width={w - 1.5} height={h - 1.5} rx="2" fill="none" stroke="currentColor" stroke-width="1.5" />
      {horizontal ? <line x1={w / 2} y1="0" x2={w / 2} y2={h} stroke="currentColor" stroke-width="1.5" /> : <line x1="0" y1={h / 2} x2={w} y2={h / 2} stroke="currentColor" stroke-width="1.5" />}
    </svg>
  );
}

export function PitchSheet(p: { ctrl: EditorController; itemSize: ItemSize; onItemSize: (s: ItemSize) => void; onPreset: (p: PitchPreset) => void; onClose: () => void; night: boolean }) {
  const { ctrl } = p;
  const g = ctrl.graphic;
  const current = (team: Team) => Ops.teamColor(g, team);
  return (
    <Sheet title="Pitch" onClose={p.onClose}>
      <h3 class="t-title-small sheet-heading">Format</h3>
      <div class="preset-grid" role="radiogroup" aria-label="Pitch format">
        {PITCH_PRESETS.map((preset) => (
          <button key={preset} type="button" role="radio" aria-checked={g.pitch === preset} class="preset-card" onClick={() => p.onPreset(preset)} aria-label={PRESET_SHORT[preset]}>
            <span class="pv"><PitchThumb graphic={fromG(blankG(preset, g.isHorizontalPitch))} height={g.isHorizontalPitch ? 36 : 50} night={p.night} style={ctrl.iconStyle} /></span>
            <span class="lbl t-label-small">{PRESET_SHORT[preset]}</span>
          </button>
        ))}
      </div>
      <h3 class="t-title-small sheet-heading">Orientation</h3>
      <Segmented label="Orientation" value={g.isHorizontalPitch} onChange={(h) => ctrl.setHorizontal(h)}
        options={[{ value: true, label: 'Horizontal', art: <PitchGlyph horizontal /> }, { value: false, label: 'Vertical', art: <PitchGlyph horizontal={false} /> }]} />
      <h3 class="t-title-small sheet-heading">Guides</h3>
      <div class="row wrap gap-8">
        <SheetChip icon={ICON.channels} label="5 channels" on={g.showVerticalChannels} onClick={() => ctrl.toggleChannels()} />
        <SheetChip icon={ICON.thirds} label="Thirds" on={g.showFieldThirds} onClick={() => ctrl.toggleThirds()} />
        <SheetChip icon={ICON.mirrorH} label="Mirror ↔" on={false} onClick={() => ctrl.mirrorX()} />
        <SheetChip icon={ICON.mirrorV} label="Mirror ↕" on={false} onClick={() => ctrl.mirrorY()} />
      </div>
      <h3 class="t-title-small sheet-heading">Item size</h3>
      <Segmented label="Item size" value={p.itemSize} onChange={p.onItemSize} options={ITEM_SIZES.map((s) => ({ value: s, label: ITEM_SIZE_LABEL[s] }))} />
      <p class="t-body-small muted" style={{ marginTop: '6px' }}>How big players, cones and balls look on this device. Only the drawing changes: drills and exports keep their layout.</p>
      <h3 class="t-title-small sheet-heading">Kit colours</h3>
      {TEAMS.map((team) => (
        <div key={team} class="kit-row" role="radiogroup" aria-label={`${teamName(team)} kit colour`}>
          <ToolArt tool={{ t: 'player', team }} g={g} size={30} style={ctrl.iconStyle} night={p.night} />
          <span class="name t-label-large">{teamName(team)}</span>
          <div class="dots">
            {[...KITS.presets, ...(team === 'GOALKEEPER' ? ['#22C55E'] : [])].slice(0, 6).map((hex) => (
              <ColourDot key={hex} hex={hex} size={44} selected={current(team).toUpperCase() === hex.toUpperCase()} onClick={() => ctrl.setKit(team, hex)} />
            ))}
          </div>
        </div>
      ))}
      <p class="t-body-small muted" style={{ marginTop: '8px' }}>Kits are colour-blind safe and every player gets a white rim, so red on green still reads.</p>
    </Sheet>
  );
}

function DetailField(p: { label: string; value: string; placeholder: string; maxLength: number; lines?: number; onChange: (v: string) => void }) {
  const [text, setText] = useState(p.value);
  const set = (v: string) => { const t = v.slice(0, p.maxLength); setText(t); p.onChange(t); };
  return (
    <label class="field">
      <span class="t-label-medium">{p.label}</span>
      {(p.lines ?? 1) > 1
        ? <textarea class="input t-body-large" rows={p.lines} value={text} placeholder={p.placeholder} autoCapitalize="sentences" onInput={(e) => set((e.target as HTMLTextAreaElement).value)} />
        : <input class="input t-body-large" value={text} placeholder={p.placeholder} autoCapitalize="sentences" onInput={(e) => set((e.target as HTMLInputElement).value)} />}
    </label>
  );
}

export function ExerciseDetailsSheet(p: { exercise: Exercise; ctrl: EditorController; onChange: (e: Exercise) => void; onClose: () => void; readOnly?: boolean }) {
  const [ex, setEx] = useState(p.exercise);
  const update = (e: Exercise) => { setEx(e); p.onChange(e); };
  const opt = (s: string) => (s.trim() ? s : undefined);
  const l = p.ctrl.layout();
  const u = p.ctrl.graphic.displayUnit;
  const size = `${Math.trunc((l.right - l.left) / l.upy * UNIT_PER_YARD[u])} × ${Math.trunc((l.bottom - l.top) / l.upy * UNIT_PER_YARD[u])} ${UNIT_SHORT[u]}`;
  return (
    <Sheet title="Exercise details" onClose={p.onClose}>
      <p class="t-body-small muted">All optional. Shown on session cards and in exports.</p>
      <DetailField label="Title" value={ex.title ?? ''} placeholder="Untitled exercise" maxLength={120} onChange={(v) => update({ ...ex, title: opt(v) })} />
      <div class="row gap-12" style={{ marginTop: '12px' }}>
        <Stepper label="Minutes" value={ex.durationMinutes} step={5} min={1} max={300} onChange={(v) => update({ ...ex, durationMinutes: v })} />
        <Stepper label="Sets" value={ex.sets} step={1} min={1} max={50} onChange={(v) => update({ ...ex, sets: v })} />
      </div>
      <DetailField label="Work / rest or reps" value={ex.repsOrInterval ?? ''} placeholder="e.g. 4 × 3 min, 1 min rest" maxLength={200} onChange={(v) => update({ ...ex, repsOrInterval: opt(v) })} />
      <DetailField label="Field size" value={ex.fieldDimensions ?? ''} placeholder={size} maxLength={120} onChange={(v) => update({ ...ex, fieldDimensions: opt(v) })} />
      <h3 class="t-title-small sheet-heading">Intensity</h3>
      <div class="row wrap gap-8">
        {INTENSITY_LOADS.map((load: IntensityLoad) => (
          <SheetChip key={load} label={INTENSITY_LABEL[load]} on={ex.intensityLoad === load} onClick={() => update({ ...ex, intensityLoad: ex.intensityLoad === load ? undefined : load })} />
        ))}
      </div>
      <DetailField label="Set-up" value={ex.setupNotes ?? ''} placeholder="Grid, groups, rotations" maxLength={3000} lines={3} onChange={(v) => update({ ...ex, setupNotes: opt(v) })} />
      <DetailField label="Rules and scoring" value={ex.rulesAndScoring ?? ''} placeholder="e.g. 8 passes = 1 point" maxLength={3000} lines={3} onChange={(v) => update({ ...ex, rulesAndScoring: opt(v) })} />
      <DetailField label="Coaching points (one per line)" value={(ex.coachingPoints ?? []).join('\n')} placeholder={'Open body to receive\nScan before the ball arrives'} maxLength={6000} lines={4}
        onChange={(v) => update({ ...ex, coachingPoints: v.split('\n').map((s) => s.trim()).filter(Boolean).slice(0, 30).map((s) => s.slice(0, 400)) })} />
    </Sheet>
  );
}

export function TextPromptDialog(p: { title: string; initial: string; hint?: string; confirm?: string; maxLength?: number; onClose: () => void; onConfirm: (v: string) => void }) {
  const [text, setText] = useState(p.initial);
  return (
    <Dialog title={p.title} onClose={p.onClose} actions={<><TextButton onClick={p.onClose}>Cancel</TextButton><TextButton onClick={() => p.onConfirm(text)}>{p.confirm ?? 'Save'}</TextButton></>}>
      <form onSubmit={(e) => { e.preventDefault(); p.onConfirm(text); }}>
        <input class="input t-body-large" data-autofocus value={text} placeholder={p.hint} maxLength={p.maxLength ?? 200} enterKeyHint="done" aria-label={p.title}
          onInput={(e) => setText((e.target as HTMLInputElement).value)} />
      </form>
    </Dialog>
  );
}

export function PlayerLabelDialog(p: { initial: string; onClose: () => void; onConfirm: (v: string) => void }) {
  const [text, setText] = useState(p.initial);
  return (
    <Dialog title="Player number or role" onClose={p.onClose} actions={<><TextButton onClick={p.onClose}>Cancel</TextButton><TextButton onClick={() => p.onConfirm(text)}>Save</TextButton></>}>
      <form onSubmit={(e) => { e.preventDefault(); p.onConfirm(text); }}>
        <input class="input t-body-large" data-autofocus value={text} maxLength={12} enterKeyHint="done" aria-label="Number or role" onInput={(e) => setText((e.target as HTMLInputElement).value)} />
      </form>
      <div class="role-chips">
        {['GK', 'CB', 'FB', 'DM', 'CM', 'AM', 'W', 'ST'].map((r) => <button key={r} type="button" class="pick-chip t-label-large" onClick={() => p.onConfirm(r)}>{r}</button>)}
      </div>
    </Dialog>
  );
}

const K = ({ children }: { children: string }) => <kbd class="key">{children}</kbd>;

export function ShortcutsSheet(p: { onClose: () => void }) {
  const mem = new DockMemory();
  const tools = [...PLACE_RAIL, ...DRAW_RAIL];
  const rows: [preact.ComponentChildren, string][] = [
    [<><K>{`${MOD}`}</K> <K>Z</K></>, 'Undo'],
    [<><K>{`${MOD}`}</K> <K>Shift</K> <K>Z</K></>, 'Redo'],
    [<><K>{`${MOD}`}</K> <K>D</K></>, 'Duplicate selection'],
    [<><K>{`${MOD}`}</K> <K>A</K></>, 'Select everything'],
    [<><K>Delete</K></>, 'Delete selection'],
    [<><K>Esc</K></>, 'Deselect, close menus'],
    [<><K>←</K><K>↑</K><K>→</K><K>↓</K></>, 'Nudge selection (Shift: further)'],
    [<><K>[</K> <K>]</K></>, 'Turn selection'],
    [<><K>-</K> <K>+</K></>, 'Smaller / bigger selection'],
    [<><K>Enter</K></>, 'Edit selected text or player number'],
    [<><K>T</K></>, 'Tidy layout'],
    [<><K>/</K></>, 'Ask Co-Coach'],
    [<><K>0</K></>, 'Fit pitch to screen'],
    ['Wheel', 'Zoom at the pointer'],
    [<><K>Space</K> + drag</>, 'Pan (also middle-drag, or two fingers on a trackpad)'],
    ['Right-click grass', 'Quick-place wheel'],
    ['Shift-click', 'Add to or remove from the selection'],
    [<><K>?</K></>, 'This list'],
  ];
  return (
    <Sheet title="Keyboard shortcuts" onClose={p.onClose} wide>
      <h3 class="t-title-small sheet-heading">Tools</h3>
      <div class="shortcut-grid">
        {tools.map((s) => [<K key={s + 'k'}>{SLOT_KEY[s]}</K>, <span key={s} class="t-body-medium">{s === 'GEAR' ? 'Gear (last used)' : s === 'ZONE' ? 'Zone or text' : s === 'PASS' ? 'Pass (again: Counter, Line, Dashed line)' : mem.label(s)}</span>])}
        <K>L</K><span class="t-body-medium">Line, no arrowhead (again: dashed)</span>
      </div>
      <h3 class="t-title-small sheet-heading">Editing</h3>
      <div class="shortcut-grid">
        {rows.map(([k, d], i) => [<span key={i + 'k'} class="t-label-large">{k}</span>, <span key={i} class="t-body-medium">{d}</span>])}
      </div>
    </Sheet>
  );
}
