// The Co-Coach bar (CoCoachUi.kt): type a drill or a change, preview it on the pitch, then accept, save or reject it.
// The engine runs in the browser: no key, no account, and the prompt never leaves the device.
import { useEffect, useRef, useState } from 'preact/hooks';
import { respond, SOURCE } from '../../cocoach/engine';
import { diffChanged, diffSummary, fillEmptyDetails, type GhostDiff } from '../../cocoach/ghostdiff';
import type { EditorController } from '../../editor/controller';
import { fromG } from '../../model/codec';
import { newId } from '../../model/ids';
import * as Ops from '../../model/ops';
import { exerciseTitle, type Exercise } from '../../model/types';
import { FilledButton, Icon, ICON, IconButton, TextButton, clearToast, toast } from '../kit';

const NEW_DRILL = ['5v2 rondo in a 15x15 yard square', '4v4 small-sided game', '8v6 build-out with two mini-goals', 'What is a third-man run?'];
const CHANGE = ['Add 2 defenders', 'Make it bigger', 'Tidy this up', 'Add a dashed offside line', 'Rebalance for 10 players'];

interface Props {
  ctrl: EditorController;
  meta: Exercise;
  setMeta: (e: Exercise) => void;
  metaNow: () => Exercise;
  /** Saves pending edits and returns the exercise as it is now. */
  snapshot: () => Exercise;
  onSaveProgression?: (e: Exercise) => Promise<() => void>;
}

export function CoCoach(p: Props) {
  const { ctrl } = p;
  const [draft, setDraft] = useState('');
  const [reply, setReply] = useState<string | null>(null);
  const [focused, setFocused] = useState(false);
  const input = useRef<HTMLInputElement>(null);

  const send = (prompt: string) => {
    if (!prompt.trim()) return;
    const out = respond(prompt, ctrl.graphic);
    if (out.kind === 'CHAT_ONLY') { setReply(out.message); setDraft(''); return; }
    ctrl.showDiff(out);
    // Nothing to accept or reject ("tidy" on a tidy drill): just say so.
    if (!diffChanged(ctrl.diff!)) { ctrl.rejectDiff(); setReply([out.message, out.note].filter(Boolean).join(' ')); setDraft(''); return; }
    clearToast(); // its Undo would act on the drill under the suggestion, and it would cover the buttons
    setReply(null);
    setDraft('');
    input.current?.blur();
  };

  const accept = () => {
    const d = ctrl.acceptDiff();
    if (!d) return;
    const before = p.metaNow();
    const after = d.outcome.kind === 'EXERCISE' ? fillEmptyDetails(before, d.outcome.details) : before;
    if (after !== before) p.setMeta(after);
    toast(`Applied: ${diffSummary(d)}`, { label: 'Undo', run: () => { ctrl.undo(); if (p.metaNow() === after) p.setMeta(before); } });
  };

  const saveProgression = async () => {
    const d = ctrl.rejectDiff();
    if (!d || !p.onSaveProgression) return;
    const base = p.snapshot();
    const details = d.outcome.kind === 'EXERCISE' ? d.outcome.details : base;
    const ex: Exercise = {
      ...details, id: newId('ex'), parentExerciseId: base.id,
      title: details.title?.trim() && details.title !== base.title ? details.title : `${exerciseTitle(base)} – progression`,
      durationMinutes: details.durationMinutes ?? base.durationMinutes, graphic: fromG(d.graphic),
    };
    try {
      const open = await p.onSaveProgression(ex);
      toast(`Saved “${exerciseTitle(ex)}”`, { label: 'Open', run: open });
    } catch { toast('Could not save the progression on this device.'); }
  };

  if (ctrl.diff) {
    return <DiffBar diff={ctrl.diff} onReject={() => ctrl.rejectDiff()} onAccept={accept}
      onProgression={p.onSaveProgression && Ops.itemCount(ctrl.graphic) > 0 ? () => void saveProgression() : undefined} />;
  }
  const ideas = Ops.itemCount(ctrl.graphic) ? CHANGE : NEW_DRILL;
  return (
    <div class="cocoach">
      {reply ? (
        <div class="co-pop co-reply" role="status">
          <Icon path={ICON.sparkle} size={18} class="accent" />
          <p class="t-body-medium">{reply}</p>
          <IconButton path={ICON.close} label="Dismiss reply" size={18} onClick={() => setReply(null)} />
        </div>
      ) : focused && !draft && (
        <div class="co-pop co-ideas" role="group" aria-label="Things to try">
          {/* preventDefault keeps the field focused, so the list is still there when the click lands. */}
          {ideas.map((t) => <button key={t} type="button" class="co-idea t-label-large" onPointerDown={(e) => e.preventDefault()} onMouseDown={(e) => e.preventDefault()} onClick={() => send(t)}>{t}</button>)}
        </div>
      )}
      <form class="co-form" onSubmit={(e) => { e.preventDefault(); send(draft); }}>
        <Icon path={ICON.sparkle} size={20} class="accent" />
        <input ref={input} id="cocoach-input" class="t-body-large" value={draft} maxLength={500} enterKeyHint="send" autocomplete="off"
          aria-label="Ask Co-Coach for a drill or a change" placeholder="“5v2 rondo, 15x15”"
          onFocus={() => setFocused(true)} onBlur={() => setFocused(false)}
          onKeyDown={(e) => { if (e.key === 'Escape') { e.stopPropagation(); if (reply) setReply(null); else input.current?.blur(); } }}
          onInput={(e) => { setDraft((e.target as HTMLInputElement).value); setReply(null); }} />
        <button type="submit" class="co-send" aria-label="Send to Co-Coach" title="Send" disabled={!draft.trim()}><Icon path={ICON.send} size={20} /></button>
      </form>
    </div>
  );
}

function DiffBar(p: { diff: GhostDiff; onReject: () => void; onAccept: () => void; onProgression?: () => void }) {
  const { diff } = p, o = diff.outcome;
  const ref = useRef<HTMLDivElement>(null);
  // The field that had the focus is gone: hand it to the choices.
  useEffect(() => { ref.current?.focus({ preventScroll: true }); }, [diff]);
  return (
    <div ref={ref} class="co-diff" role="group" aria-label="Co-Coach suggestion" tabIndex={-1}>
      <div class="co-text" role="status">
        <p class="t-body-medium">{o.message}</p>
        {o.kind !== 'CHAT_ONLY' && o.note && <p class="t-body-small muted">{o.note}</p>}
        <p class="co-legend t-label-medium muted">
          <span class="added">{diff.added.size} added</span><span class="moved">{diff.movedFrom.size} moved</span><span class="removed">{diff.removedCount} removed</span><i>{SOURCE}</i>
        </p>
      </div>
      <div class="co-actions">
        <TextButton tone="danger" onClick={p.onReject}>Reject</TextButton>
        {p.onProgression && <button type="button" class="outline-btn t-label-large" onClick={p.onProgression}><Icon path={ICON.copy} size={16} />Save as progression</button>}
        <FilledButton icon={ICON.check} onClick={p.onAccept}>Accept</FilledButton>
      </div>
    </div>
  );
}
