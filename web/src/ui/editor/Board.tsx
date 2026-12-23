// PitchCanvas.kt: the board canvas with gestures, plus the radial wheel, trash pill and fit pill over it.
import { useEffect, useLayoutEffect, useRef } from 'preact/hooks';
import type { EditorController, Tool } from '../../editor/controller';
import { attachGestures, type GestureHooks } from '../../editor/gestures';
import { PitchRenderer, dpFor } from '../../render/renderer';
import { PITCH_LABEL } from '../../model/types';
import { ToolArt } from '../art';
import { Icon, ICON } from '../kit';

const RADIAL: { label: string; tool: Tool }[] = [
  { label: 'Home', tool: { t: 'player', team: 'HOME' } },
  { label: 'Away', tool: { t: 'player', team: 'AWAY' } },
  { label: 'Cone', tool: { t: 'equipment', type: 'CONE' } },
  { label: 'Ball', tool: { t: 'equipment', type: 'BALL' } },
];

export function Board(p: { ctrl: EditorController; night: boolean; hooks: GestureHooks; readOnly?: boolean; overlay?: preact.ComponentChildren }) {
  const { ctrl } = p;
  const wrap = useRef<HTMLDivElement>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const renderer = useRef<PitchRenderer | null>(null);
  const hooks = useRef(p.hooks);
  hooks.current = p.hooks;
  const night = useRef(p.night);
  night.current = p.night;

  // Size, density and redraws.
  useEffect(() => {
    const cv = canvas.current!, host = wrap.current!;
    let w = 0, h = 0, raf = 0;
    const draw = () => {
      raf = 0;
      if (w <= 0 || h <= 0) return;
      const dpr = Math.min(3, window.devicePixelRatio || 1);
      const pw = Math.round(w * dpr), ph = Math.round(h * dpr);
      if (cv.width !== pw || cv.height !== ph) { cv.width = pw; cv.height = ph; }
      const c = cv.getContext('2d')!;
      c.setTransform(dpr, 0, 0, dpr, 0, 0);
      renderer.current ??= new PitchRenderer(ctrl.density);
      renderer.current.draw(c, ctrl.graphic, ctrl.layout(), ctrl.transform(), {
        night: night.current, dp: ctrl.density, iconStyle: ctrl.iconStyle, itemScale: ctrl.itemScale, rulers: true, insets: ctrl.fitInsets, interaction: p.readOnly ? null : ctrl, diff: ctrl.diff,
      });
    };
    const schedule = () => { if (!raf) raf = requestAnimationFrame(draw); };
    // Measured in the next frame: a re-render triggered by the new size must not resize inside the observer callback.
    let measure = 0;
    const ro = new ResizeObserver(() => {
      cancelAnimationFrame(measure);
      measure = requestAnimationFrame(() => {
        const r = host.getBoundingClientRect();
        w = r.width; h = r.height;
        ctrl.setViewport(w, h, dpFor(window.innerWidth, window.innerHeight));
        schedule();
      });
    });
    ro.observe(host);
    const unsub = ctrl.subscribe(schedule);
    const mq = matchMedia(`(resolution: ${window.devicePixelRatio}dppx)`);
    mq.addEventListener?.('change', schedule);
    return () => { ro.disconnect(); cancelAnimationFrame(measure); unsub(); cancelAnimationFrame(raf); mq.removeEventListener?.('change', schedule); };
  }, [ctrl, p.readOnly]);

  useEffect(() => { ctrl.changed(); }, [p.night]);

  // A Co-Coach suggestion is a picture until it is accepted: no gestures on it.
  const previewing = !!ctrl.diff;
  useEffect(() => {
    if (p.readOnly || previewing) return;
    return attachGestures(canvas.current!, ctrl, {
      onRequestLabel: (x, y) => hooks.current.onRequestLabel(x, y),
      onDeleted: (n) => hooks.current.onDeleted(n),
      onTouch: () => hooks.current.onTouch(),
      onContextMenu: () => hooks.current.onContextMenu?.(),
    });
  }, [ctrl, p.readOnly, previewing]);

  const g = ctrl.diff?.graphic ?? ctrl.graphic;
  const desc = `${previewing ? 'Co-Coach suggestion' : 'Pitch'}, ${PITCH_LABEL[g.pitch]}, ${g.players.length} players, ${g.equipment.length} equipment items, ${g.lines.length} lines`;
  return (
    <div ref={wrap} class="stage">
      <canvas ref={canvas} class="board" tabIndex={0} role="img" aria-label={desc} />
      {!p.readOnly && <Overlays ctrl={ctrl} night={p.night} canvas={canvas} />}
      {p.overlay}
    </div>
  );
}

function Overlays(p: { ctrl: EditorController; night: boolean; canvas: { current: HTMLCanvasElement | null } }) {
  const { ctrl } = p;
  const trashRef = useRef<HTMLDivElement>(null);
  const showTrash = ctrl.dragging && ctrl.tool.t !== 'eraser' && ctrl.selection.size > 0;
  useLayoutEffect(() => {
    if (!showTrash || !trashRef.current || !p.canvas.current) { ctrl.trash = null; return; }
    const b = trashRef.current.getBoundingClientRect(), o = p.canvas.current.getBoundingClientRect();
    const slop = 12;
    ctrl.trash = { l: b.left - o.left - slop, r: b.right - o.left + slop, t: b.top - o.top - slop, b: b.bottom - o.top + slop * 3 };
  }, [showTrash]);

  const radial = ctrl.radial;
  let radialEls: preact.ComponentChildren = null;
  if (radial) {
    const radius = 76, half = 30;
    const cx = Math.min(Math.max(radial.screenX, radius + half), Math.max(radius + half, ctrl.viewW - radius - half));
    const cy = Math.min(Math.max(radial.screenY, radius + half + 10), Math.max(radius + half, ctrl.viewH - half));
    const angles = [-72, -24, 24, 72];
    radialEls = (
      <>
        <span class="radial-drop" style={{ left: radial.screenX + 'px', top: radial.screenY + 'px' }} />
        {RADIAL.map((it, i) => {
          const a = (angles[i] * Math.PI) / 180;
          const x = cx + Math.sin(a) * radius, y = cy - Math.cos(a) * radius;
          return (
            <button key={it.label} type="button" class="radial-item" aria-label={`Place ${it.label} here`}
              style={{ left: x + 'px', top: y + 'px', animationDelay: i * 18 + 'ms', '--fx': (cx - x) * 0.6 + 'px', '--fy': (cy - y) * 0.6 + 'px' } as any}
              onPointerDown={(e) => e.stopPropagation()}
              onClick={() => { ctrl.placeAt(it.tool, radial.worldX, radial.worldY); ctrl.radial = null; ctrl.changed(); }}>
              <ToolArt tool={it.tool} g={ctrl.graphic} size={28} style={ctrl.iconStyle} night={p.night} />
              <span>{it.label}</span>
            </button>
          );
        })}
      </>
    );
  }
  const ci = ctrl.chromeInsets;
  return (
    <>
      {radialEls}
      {showTrash && (
        <div ref={trashRef} class={'trash-pill' + (ctrl.overDelete ? ' danger' : '')} style={{ bottom: ci.bottom + 24 + 'px' }} aria-live="polite">
          <Icon path={ICON.trash} size={22} />{ctrl.overDelete ? 'Release to delete' : 'Drag here to delete'}
        </div>
      )}
      {ctrl.zoom > 1.02 && (
        <button type="button" class="fit-pill" style={{ top: ci.top + 10 + 'px', right: ci.right + 10 + 'px' }} onClick={() => ctrl.resetCamera()}
          aria-label="Fit pitch to screen" title="Fit pitch to screen (0)">
          <Icon path={ICON.fit} size={18} />{ctrl.zoom.toFixed(1)}×  Fit
        </button>
      )}
    </>
  );
}
