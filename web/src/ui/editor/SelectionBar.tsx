// SelectionBar.kt: only the actions that make sense for what is selected; Delete pinned at the end.
import { useEffect, useState } from 'preact/hooks';
import type { EditorController, Tool } from '../../editor/controller';
import type { LineStyle, Team, ZoneShape } from '../../model/types';
import { isPlain } from '../../model/ops';
import { LINE_STYLES, TEAMS } from '../../model/types';
import { ToolArt } from '../art';
import { ColourDot, Icon, ICON, MOD } from '../kit';
import { KITS } from '../theme';
import { LINE_CHOICES, shortLine } from './Dock';

export const teamName = (t: Team) => ({ HOME: 'Home', AWAY: 'Away', NEUTRAL: 'Neutral', GOALKEEPER: 'GK' }[t]);

function PillAction(p: { icon: string; label: string; onClick: () => void; active?: boolean; danger?: boolean; desc?: string; keys?: string }) {
  const desc = p.desc ?? p.label;
  return (
    <button type="button" class={'pill-action' + (p.active ? ' on' : '') + (p.danger ? ' danger' : '')} onClick={p.onClick}
      aria-label={p.active ? `${desc}, on` : desc} aria-pressed={p.active === undefined ? undefined : p.active} title={p.keys ? `${desc} (${p.keys})` : desc}>
      <Icon path={p.icon} size={22} />
      <span class="lbl">{p.label}</span>
    </button>
  );
}

function ArtAction(p: { label: string; desc?: string; active: boolean; onClick: () => void; children: preact.ComponentChildren }) {
  const name = p.desc ?? p.label;
  return (
    <button type="button" role="radio" aria-checked={p.active} class={'pill-action art' + (p.active ? ' on' : '')} onClick={p.onClick} aria-label={p.active ? `${name}, current` : name}>
      {p.children}<span class="lbl">{p.label}</span>
    </button>
  );
}

export function SelectionBar(p: { ctrl: EditorController; onDelete: () => void; onEditLabel: (id: string) => void; onEditPlayer: (id: string) => void; vertical: boolean; night: boolean }) {
  const { ctrl } = p;
  const g = ctrl.graphic;
  const sel = ctrl.selection;
  const [colourMode, setColourMode] = useState(false);
  useEffect(() => setColourMode(false), [sel]);
  const players = g.players.filter((x) => sel.has(x.id));
  const equipment = g.equipment.filter((x) => sel.has(x.id));
  const lines = g.lines.filter((x) => sel.has(x.id));
  const zones = g.zones.filter((x) => sel.has(x.id));
  const labels = g.labels.filter((x) => sel.has(x.id));
  const only = sel.size === 1;
  const cones = equipment.filter((e) => e.type === 'CONE' || e.type === 'DISC_MARKER');
  const goals = equipment.filter((e) => e.type === 'GOAL_FULL' || e.type === 'GOAL_MINI');
  const canColour = (equipment.some((e) => e.type !== 'BALL') && cones.length !== equipment.length) || lines.length > 0 || zones.length > 0 || labels.length > 0;
  const canResize = players.length > 0 || equipment.length > 0;
  const allCones = cones.length > 0 && cones.length === sel.size;

  let actions: preact.ComponentChildren;
  if (colourMode) {
    actions = (
      <>
        <PillAction icon={ICON.close} label="Back" onClick={() => setColourMode(false)} />
        <div role="radiogroup" aria-label="Colour" style={{ display: 'contents' }}>
          {KITS.markup.map((hex) => <ColourDot key={hex} hex={hex} selected={false} onClick={() => { ctrl.recolorSelection(hex); setColourMode(false); }} />)}
        </div>
      </>
    );
  } else {
    const items: preact.ComponentChildren[] = [];
    items.push(<PillAction key="done" icon={ICON.close} label="Done" desc="Deselect" keys="Esc" onClick={() => ctrl.clearSelection()} />);
    if (!only) items.push(<span key="n" class="count-badge t-label-medium">{p.vertical ? <>{sel.size}<br />selected</> : `${sel.size} selected`}</span>);
    if (players.length && players.length === sel.size) {
      const first = players[0];
      if (only) items.push(<PillAction key="num" icon={ICON.edit} label={first.label ? `#${first.label}` : '#'} desc="Edit player number or role" onClick={() => p.onEditPlayer(first.id)} />);
      items.push(<PillAction key="team" icon={ICON.swapH} label={teamName(first.team)} desc={`Change team, now ${teamName(first.team)}`}
        onClick={() => ctrl.setTeam(TEAMS[(TEAMS.indexOf(first.team) + 1) % TEAMS.length])} />);
      items.push(<PillAction key="turn" icon={ICON.rotate} label="Turn" desc="Turn 45 degrees; or twist with two fingers" keys="]" onClick={() => ctrl.rotateSelection(45)} />);
      if (players.length >= 2) {
        const units = [...new Set(players.map((x) => x.linkedUnitId))];
        const linked = units.length === 1 && units[0] != null;
        items.push(<PillAction key="link" icon={linked ? ICON.unlink : ICON.link} label={linked ? 'Unlink' : 'Link'} desc={linked ? 'Unlink unit' : 'Link as a unit that moves together'}
          onClick={() => (linked ? ctrl.unlinkSelection() : ctrl.linkSelection())} />);
      } else if (first.linkedUnitId) items.push(<PillAction key="unlink" icon={ICON.unlink} label="Unlink" desc="Remove from unit" onClick={() => ctrl.unlinkSelection()} />);
      items.push(<PillAction key="shadow" icon={ICON.layers} label="Shadow" desc="Cover shadow behind the player" active={players.every((x) => x.showCoverShadow)} onClick={() => ctrl.toggleCoverShadow()} />);
      if (players.some((x) => x.team === 'GOALKEEPER')) items.push(<PillAction key="arc" icon={ICON.triangle} label="GK arc" active={players.every((x) => x.showGkAngleArc)} onClick={() => ctrl.toggleGkArc()} />);
    }
    if (lines.length && lines.length === sel.size) {
      // Line and Dashed are the plain (no arrowhead) kinds. The row names what a line really is: a plain line lights
      // Line or Dashed, never Pass or Run (Android lights Pass for both; this is the web's clearer version).
      const choices: { key: string; label: string; desc: string; tool: Tool; on: boolean; plain: boolean; style: LineStyle }[] = [
        ...LINE_CHOICES.slice(0, 2).map((c) => ({ key: c.label, label: c.label, desc: c.desc, tool: c.tool as Tool, plain: true, style: (c.tool as Extract<Tool, { t: 'line' }>).style, on: lines.every((l) => isPlain(l) && l.style === (c.tool as Extract<Tool, { t: 'line' }>).style) })),
        ...LINE_STYLES.map((style) => ({ key: style, label: shortLine(style), desc: shortLine(style), tool: { t: 'line', style } as Tool, plain: false, style, on: lines.every((l) => !isPlain(l) && l.style === style) })),
      ];
      for (const c of choices) {
        items.push(
          <ArtAction key={c.key} label={c.label} desc={c.desc} active={c.on} onClick={() => ctrl.setLineKind(c.style, c.plain)}>
            <ToolArt tool={c.tool} g={g} size={24} style={ctrl.iconStyle} night={p.night} />
          </ArtAction>,
        );
      }
      items.push(<span key="d" class="lane-divider" />);
      items.push(<PillAction key="arrow" icon={ICON.arrow} label="Arrow" active={lines.every((l) => l.hasArrow ?? true)} onClick={() => ctrl.toggleArrow()} />);
      items.push(<PillAction key="seq" icon={ICON.tag} label="Step #" desc="Sequence number badge" active={lines.every((l) => l.sequenceNumber != null)} onClick={() => ctrl.toggleSequence()} />);
    }
    if (allCones) {
      items.push(
        <div key="cones" role="radiogroup" aria-label="Cone colour" style={{ display: 'contents' }}>
          {KITS.cones.map((hex) => (
            <ColourDot key={hex} hex={hex} onClick={() => ctrl.recolorSelection(hex)}
              selected={cones.every((c) => (c.colorHex ?? '').toUpperCase() === hex.toUpperCase() || (c.colorHex == null && hex === KITS.cones[0] && c.type === 'CONE'))} />
          ))}
        </div>,
      );
    }
    if (goals.length && goals.length === sel.size) {
      items.push(<PillAction key="flip" icon={ICON.swapV} label="Flip" desc="Flip goal 180 degrees" onClick={() => ctrl.flipSelection()} />);
      items.push(<PillAction key="turn90" icon={ICON.rotate} label="Turn" desc="Turn goal 90 degrees" onClick={() => ctrl.rotateSelection(90)} />);
    } else if (equipment.length && equipment.length === sel.size && equipment.some((e) => e.type === 'HURDLE' || e.type === 'AGILITY_LADDER' || e.type === 'REBOUNDER')) {
      items.push(<PillAction key="turn45" icon={ICON.rotate} label="Turn" keys="]" onClick={() => ctrl.rotateSelection(45)} />);
    }
    if (zones.length && zones.length === sel.size) {
      for (const shape of ['RECTANGLE', 'ELLIPSE'] as ZoneShape[]) {
        items.push(
          <ArtAction key={shape} label={shape === 'RECTANGLE' ? 'Box' : 'Ellipse'} active={zones.every((z) => (z.shape ?? 'RECTANGLE') === shape)} onClick={() => ctrl.setZoneShape(shape)}>
            <ToolArt tool={{ t: 'zone', shape }} g={g} size={24} style={ctrl.iconStyle} night={p.night} />
          </ArtAction>,
        );
      }
      const locked = zones.every((z) => z.isLocked);
      items.push(<PillAction key="lock" icon={locked ? ICON.lock : ICON.unlock} label={locked ? 'Locked' : 'Lock'} active={locked} desc="Lock zone so players can be dragged inside it" onClick={() => ctrl.toggleLock()} />);
      if (only) {
        items.push(<PillAction key="front" icon={ICON.front} label="To front" onClick={() => ctrl.zoneToFront()} />);
        items.push(<PillAction key="back" icon={ICON.backLayer} label="To back" onClick={() => ctrl.zoneToBack()} />);
      }
    }
    if (labels.length === 1 && only) {
      items.push(<PillAction key="edit" icon={ICON.edit} label="Edit" desc="Edit text" keys="Enter" onClick={() => p.onEditLabel(labels[0].id)} />);
      items.push(<PillAction key="turn15" icon={ICON.rotate} label="Turn" desc="Turn text 15 degrees" onClick={() => ctrl.rotateSelection(15)} />);
    }
    if (canColour && !allCones) items.push(<PillAction key="colour" icon={ICON.palette} label="Colour" onClick={() => setColourMode(true)} />);
    if (canResize) {
      items.push(<PillAction key="smaller" icon={ICON.minus} label="Smaller" keys="-" onClick={() => ctrl.scaleSelection(0.85)} />);
      items.push(<PillAction key="bigger" icon={ICON.plus} label="Bigger" keys="+" onClick={() => ctrl.scaleSelection(1.18)} />);
    }
    items.push(<PillAction key="copy" icon={ICON.copy} label="Copy" desc="Duplicate" keys={`${MOD}+D`} onClick={() => ctrl.duplicateSelection()} />);
    actions = items;
  }
  return (
    <div class={'selbar ' + (p.vertical ? 'vertical' : 'horizontal')} role="toolbar" aria-label="Selection actions">
      <div class="lane">{actions}</div>
      <span class="sep" />
      <div style={{ padding: '0 4px' }}>
        <PillAction icon={ICON.trash} label="Delete" danger keys="Del" desc={sel.size === 1 ? 'Delete selected item' : `Delete ${sel.size} selected items`} onClick={p.onDelete} />
      </div>
    </div>
  );
}
