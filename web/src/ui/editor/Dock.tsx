// EditorDock.kt: dock cells, portrait dock, landscape rails, and the option tray for the active tool.
import { useMemo } from 'preact/hooks';
import { sameTool, type EditorController, type Tool } from '../../editor/controller';
import type { EquipmentType, LineStyle, ZoneShape } from '../../model/types';
import { EQUIPMENT_LABEL } from '../../model/types';
import * as Ops from '../../model/ops';
import { ToolArt } from '../art';
import { ColourDot, Icon, ICON } from '../kit';
import { DOCK, KITS } from '../theme';

export type Slot = 'MOVE' | 'ERASER' | 'HOME' | 'AWAY' | 'NEUTRAL' | 'GK' | 'CONE' | 'BALL' | 'GEAR' | 'PASS' | 'RUN' | 'DRIBBLE' | 'SHOT' | 'ZONE';

export const GEAR_TOOLS: EquipmentType[] = ['GOAL_FULL', 'GOAL_MINI', 'DISC_MARKER', 'MANNEQUIN', 'POLE', 'HURDLE', 'AGILITY_LADDER', 'REBOUNDER', 'COACH'];
export const PLACE_ROW: Slot[] = ['HOME', 'AWAY', 'NEUTRAL', 'GK', 'CONE', 'BALL', 'GEAR'];
export const DRAW_ROW: Slot[] = ['MOVE', 'ERASER', 'PASS', 'RUN', 'DRIBBLE', 'SHOT', 'ZONE'];
export const PLACE_RAIL: Slot[] = ['MOVE', ...PLACE_ROW];
export const DRAW_RAIL: Slot[] = DRAW_ROW.filter((s) => s !== 'MOVE');

/** Desktop keys for each cell (shown on hover and in the shortcut sheet). */
export const SLOT_KEY: Record<Slot, string> = {
  MOVE: 'V', ERASER: 'E', HOME: 'H', AWAY: 'A', NEUTRAL: 'N', GK: 'K', CONE: 'C', BALL: 'B', GEAR: 'G', PASS: 'P', RUN: 'R', DRIBBLE: 'D', SHOT: 'S', ZONE: 'Z',
};

export const shortLine = (s: LineStyle) => (s === 'TRANSITION_COUNTER' ? 'Counter' : Ops.LINE_LABEL[s]);

type LineTool = Extract<Tool, { t: 'line' }>;
export const PLAIN_SOLID: LineTool = { t: 'line', style: 'SOLID_PASS', plain: true };
export const PLAIN_DASHED: LineTool = { t: 'line', style: 'DASHED_RUN', plain: true };
/**
 * Tray order for the line tools (LINE_CHOICES in EditorDock.kt): the plain Line first (solid, dashed), then the dock's
 * order, with Counter (a variant of the Pass cell) last so it is the one that scrolls away on a narrow phone.
 */
export const LINE_CHOICES: { tool: LineTool; label: string; desc: string }[] = [
  { tool: PLAIN_SOLID, label: 'Line', desc: 'Line' },
  { tool: PLAIN_DASHED, label: 'Dashed', desc: 'Dashed line' },
  ...(['SOLID_PASS', 'DASHED_RUN', 'SNAKED_DRIBBLE', 'SHOT', 'TRANSITION_COUNTER'] as LineStyle[]).map((style) => (
    { tool: { t: 'line', style } as LineTool, label: shortLine(style), desc: shortLine(style) })),
];

export function toolLabel(t: Tool): string {
  switch (t.t) {
    case 'select': return 'Move';
    case 'eraser': return 'Eraser';
    case 'player': return { HOME: 'Home', AWAY: 'Away', NEUTRAL: 'Neutral', GOALKEEPER: 'GK' }[t.team];
    case 'equipment': return EQUIPMENT_LABEL[t.type];
    case 'line': return t.plain ? (t.style === 'DASHED_RUN' ? 'Dashed line' : 'Line') : shortLine(t.style);
    case 'zone': return t.shape === 'RECTANGLE' ? 'Zone' : 'Ellipse';
    case 'label': return 'Text';
  }
}

export function toolHint(t: Tool, mouse: boolean): string {
  const tap = mouse ? 'Click' : 'Tap';
  switch (t.t) {
    case 'select': return mouse ? 'Click to select · drag to move · drag on grass to box-select' : 'Tap to select · drag to move · drag on grass to box-select';
    case 'eraser': return mouse ? 'Drag across items, release to erase' : 'Swipe across items, lift to erase';
    case 'player': return `${tap} to place · drag for a precise drop`;
    case 'equipment': return t.type === 'CONE' ? `${tap} for a cone · drag out a box for four` : `${tap} to place · drag for a precise drop`;
    case 'line': return t.plain ? 'Drag a straight line, no arrowhead · it snaps level, upright and at 45 degrees · bend it with the middle dot'
      : 'Drag from start to finish · it snaps level, upright and at 45 degrees · bend it with the middle dot';
    case 'zone': return 'Drag out a box';
    case 'label': return `${tap} the grass to add text`;
  }
}

export function slotOf(t: Tool): Slot {
  switch (t.t) {
    case 'select': return 'MOVE';
    case 'eraser': return 'ERASER';
    case 'player': return ({ HOME: 'HOME', AWAY: 'AWAY', NEUTRAL: 'NEUTRAL', GOALKEEPER: 'GK' } as const)[t.team];
    case 'equipment': return t.type === 'CONE' ? 'CONE' : t.type === 'BALL' ? 'BALL' : 'GEAR';
    case 'line': return t.plain ? 'PASS' : t.style === 'DASHED_RUN' ? 'RUN' : t.style === 'SNAKED_DRIBBLE' ? 'DRIBBLE' : t.style === 'SHOT' ? 'SHOT' : 'PASS';
    case 'zone': case 'label': return 'ZONE';
  }
}

export const hasTray = (t: Tool) => (t.t === 'equipment' ? t.type !== 'BALL' : t.t === 'line' || t.t === 'zone' || t.t === 'label');

/** Remembers the last variant used in each shared cell (gear type, Pass / Counter / Line / Dashed line, ellipse vs box, text). */
export class DockMemory {
  gear: EquipmentType = 'GOAL_MINI';
  passTool: LineTool = { t: 'line', style: 'SOLID_PASS' };
  zoneShape: ZoneShape = 'RECTANGLE';
  markText = false;
  toolFor(slot: Slot): Tool {
    switch (slot) {
      case 'MOVE': return { t: 'select' };
      case 'ERASER': return { t: 'eraser' };
      case 'HOME': return { t: 'player', team: 'HOME' };
      case 'AWAY': return { t: 'player', team: 'AWAY' };
      case 'NEUTRAL': return { t: 'player', team: 'NEUTRAL' };
      case 'GK': return { t: 'player', team: 'GOALKEEPER' };
      case 'CONE': return { t: 'equipment', type: 'CONE' };
      case 'BALL': return { t: 'equipment', type: 'BALL' };
      case 'GEAR': return { t: 'equipment', type: this.gear };
      case 'PASS': return this.passTool;
      case 'RUN': return { t: 'line', style: 'DASHED_RUN' };
      case 'DRIBBLE': return { t: 'line', style: 'SNAKED_DRIBBLE' };
      case 'SHOT': return { t: 'line', style: 'SHOT' };
      case 'ZONE': return this.markText ? { t: 'label' } : { t: 'zone', shape: this.zoneShape };
    }
  }
  note(t: Tool) {
    if (t.t === 'equipment' && t.type !== 'CONE' && t.type !== 'BALL') this.gear = t.type;
    if (t.t === 'line' && slotOf(t) === 'PASS') this.passTool = t;
    if (t.t === 'zone') { this.zoneShape = t.shape; this.markText = false; }
    if (t.t === 'label') this.markText = true;
  }
  label(slot: Slot) {
    if (slot === 'GEAR') return 'Gear';
    // The Pass cell's label is one short word whichever variant it holds (a dashed line is still "Line").
    if (slot === 'PASS') return this.passTool.plain ? 'Line' : this.passTool.style === 'TRANSITION_COUNTER' ? 'Counter' : 'Pass';
    if (slot === 'ZONE') return this.markText ? 'Text' : 'Zone';
    return toolLabel(this.toolFor(slot));
  }
}

let measureCtx: CanvasRenderingContext2D | null = null;
const ALL_LABELS = ['Home', 'Away', 'Neutral', 'GK', 'Cone', 'Ball', 'Gear', 'Move', 'Eraser', 'Pass', 'Counter', 'Run', 'Dribble', 'Shot', 'Zone', 'Text'];
/** One label size for the whole dock: the largest (≤ max) at which the longest possible label fits a cell (rememberDockLabelSize). */
export function dockLabelSize(cellWidth: number) {
  measureCtx ??= document.createElement('canvas').getContext('2d');
  if (!measureCtx) return DOCK.labelMax;
  measureCtx.font = `600 ${DOCK.labelMax}px "Inter Variable", Inter, system-ui, sans-serif`;
  const widest = Math.max(...ALL_LABELS.map((l) => measureCtx!.measureText(l).width));
  const f = widest <= 0 ? 1 : Math.min(1, (cellWidth - 4) / widest);
  return Math.max(DOCK.labelMin, DOCK.labelMax * f);
}

export interface DockProps { ctrl: EditorController; mem: DockMemory; onPick: (t: Tool) => void; night: boolean; showKeys: boolean }

/** The sticky colour of a line tool when it differs from the style's default (so the icon shows it). */
const lineTint = (ctrl: EditorController, t: LineTool) => {
  const c = ctrl.lineColorFor(t.style, !!t.plain);
  return c !== Ops.lineDefaultColorFor(t.style, !!t.plain) ? c : undefined;
};

export function Cell(p: DockProps & { slot: Slot; labelSize: number }) {
  const { ctrl, mem, slot } = p;
  const tool = mem.toolFor(slot);
  const active = slotOf(ctrl.tool) === slot;
  const label = mem.label(slot);
  const colorHex = tool.t === 'equipment' ? ctrl.equipColorFor(tool.type) : tool.t === 'line' ? lineTint(ctrl, tool) : undefined;
  const name = slot === 'GEAR' ? toolLabel(tool) : label;
  return (
    <button type="button" role="tab" aria-selected={active} class="cell" onClick={() => p.onPick(tool)}
      aria-label={`${name} tool. ${toolHint(tool, !matchMedia('(pointer: coarse)').matches)}`} title={p.showKeys ? `${name} (${SLOT_KEY[slot]})` : undefined}>
      {p.showKeys && <kbd aria-hidden="true">{SLOT_KEY[slot]}</kbd>}
      <span class="art">
        {slot === 'MOVE' ? <Icon path={ICON.move} size={24} />
          : tool.t === 'label' ? <Icon path={ICON.title} size={22} style={{ transform: 'translate(-2px, 2px)' }} />
          : <ToolArt tool={tool} g={ctrl.graphic} size={28} style={ctrl.iconStyle} colorHex={colorHex} night={p.night} />}
        {(slot === 'GEAR' || slot === 'ZONE') && <span class="more"><Icon path={ICON.up} size={14} /></span>}
      </span>
      <span class="lbl" style={{ fontSize: p.labelSize + 'px' }}>{label}</span>
    </button>
  );
}

export function ToolDock(p: DockProps & { width: number }) {
  const labelSize = useMemo(() => dockLabelSize((p.width - 8 - 2 * 6) / 7), [p.width]);
  return (
    <div class="dock-grid" role="tablist" aria-label="Tools">
      {[...PLACE_ROW, ...DRAW_ROW].map((s) => <Cell key={s} {...p} slot={s} labelSize={labelSize} />)}
    </div>
  );
}

export function ToolRail(p: DockProps & { slots: Slot[]; extra?: preact.ComponentChildren }) {
  const labelSize = useMemo(() => dockLabelSize(50), []);
  return (
    <div class="rail-inner" style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: '4px' }}>
      <div class="rail-grid" role="tablist" aria-label="Tools">
        {p.slots.map((s) => <Cell key={s} {...p} slot={s} labelSize={labelSize} />)}
      </div>
      {p.extra}
    </div>
  );
}

// ---- option tray ----

function TrayChoice(p: { label: string; selected: boolean; onClick: () => void; children: preact.ComponentChildren; size: number; desc?: string }) {
  return (
    <button type="button" role="radio" aria-checked={p.selected} aria-label={p.desc ?? p.label} class="tray-choice" onClick={p.onClick}>
      {p.children}
      <span class="lbl" style={{ fontSize: p.size + 'px' }}>{p.label}</span>
    </button>
  );
}

function TrayToggle(p: { label: string; on: boolean; desc: string; onClick: () => void; size: number }) {
  return (
    <button type="button" role="switch" aria-checked={p.on} aria-label={`${p.label}: ${p.desc}`} title={p.desc} class="tray-toggle" onClick={p.onClick}
      style={{ fontSize: p.size * 1.25 + 'px', fontWeight: 600 }}>
      {p.on && <Icon path={ICON.check} size={16} />}{p.label}
    </button>
  );
}

export function ToolTray(p: DockProps & { vertical: boolean; hintOnly?: boolean }) {
  const { ctrl } = p;
  const tool = ctrl.tool;
  const size = dockLabelSize(48);
  const mouse = !matchMedia('(pointer: coarse)').matches;
  let body: preact.ComponentChildren;
  if (tool.t === 'equipment' && GEAR_TOOLS.includes(tool.type)) {
    body = GEAR_TOOLS.map((type) => {
      const t: Tool = { t: 'equipment', type };
      return (
        <TrayChoice key={type} label={EQUIPMENT_LABEL[type]} selected={tool.type === type} onClick={() => p.onPick(t)} size={size}>
          <ToolArt tool={t} g={ctrl.graphic} size={26} style={ctrl.iconStyle} colorHex={ctrl.equipColorFor(type)} night={p.night} />
        </TrayChoice>
      );
    });
  } else if (tool.t === 'equipment' && tool.type === 'CONE') {
    const current = ctrl.equipColorFor('CONE') ?? KITS.cones[0];
    body = (
      <>
        <span class="tray-hint t-label-medium">Colour</span>
        <div role="radiogroup" aria-label="Cone colour" style={{ display: 'contents' }}>
          {KITS.cones.map((hex) => <ColourDot key={hex} hex={hex} size={44} selected={current.toUpperCase() === hex.toUpperCase()} onClick={() => { ctrl.setEquipColor('CONE', hex); p.onPick(tool); }} />)}
        </div>
        <span class="tray-hint t-label-medium">Drag for a cone box</span>
      </>
    );
  } else if (tool.t === 'line') {
    // Seven line choices can outgrow a phone, so they scroll while 1-2-3 stays pinned at the end.
    return (
      <div class={'tray pinned' + (p.vertical ? ' vertical' : '')} role="toolbar" aria-label={`${toolLabel(tool)} options`}>
        <div class="lane" role="radiogroup" aria-label="Line type">
          {LINE_CHOICES.map(({ tool: t, label, desc }) => (
            <TrayChoice key={label} label={label} selected={sameTool(tool, t)} onClick={() => p.onPick(t)} size={size} desc={desc}>
              <ToolArt tool={t} g={ctrl.graphic} size={26} style={ctrl.iconStyle} night={p.night} colorHex={lineTint(ctrl, t)} />
            </TrayChoice>
          ))}
        </div>
        <TrayToggle label="1-2-3" on={ctrl.autoNumberLines} desc="Number new lines in order" size={size} onClick={() => { ctrl.autoNumberLines = !ctrl.autoNumberLines; ctrl.changed(); }} />
      </div>
    );
  } else if (tool.t === 'zone' || tool.t === 'label') {
    body = (
      <>
        {(['RECTANGLE', 'ELLIPSE'] as ZoneShape[]).map((shape) => {
          const t: Tool = { t: 'zone', shape };
          return (
            <TrayChoice key={shape} label={shape === 'RECTANGLE' ? 'Box' : 'Ellipse'} selected={tool.t === 'zone' && tool.shape === shape} onClick={() => p.onPick(t)} size={size}>
              <ToolArt tool={t} g={ctrl.graphic} size={26} style={ctrl.iconStyle} night={p.night} />
            </TrayChoice>
          );
        })}
        <TrayChoice label="Text" selected={tool.t === 'label'} onClick={() => p.onPick({ t: 'label' })} size={size}>
          <Icon path={ICON.title} size={24} />
        </TrayChoice>
      </>
    );
  } else if (tool.t === 'select') {
    body = (
      <>
        <TrayToggle label="Select several" on={ctrl.multiSelect} desc={mouse ? 'Click items to add them to the selection (or hold Shift)' : 'Tap items to add them to the selection'} size={size}
          onClick={() => { ctrl.multiSelect = !ctrl.multiSelect; ctrl.changed(); }} />
        <span class="tray-hint t-label-medium">or drag a box</span>
      </>
    );
  } else body = <span class="tray-hint t-label-medium">{toolHint(tool, mouse)}</span>;
  return (
    <div class={'tray' + (p.vertical ? ' vertical' : '')} role="toolbar" aria-label={`${toolLabel(tool)} options`}>
      <div class="lane">{body}</div>
    </div>
  );
}
