// "Connect your AI" (ConnectAgentSheet in CoCoachUi.kt): pick a provider, paste a key, check it, pick a model.
import { useEffect, useRef, useState } from 'preact/hooks';
import type { Model } from '../../cocoach/agent';
import { connect, connection, EFFORTS, goOffline, isRemembered, keyFor, prettyModel, PROVIDER, PROVIDERS, removeKey, type Effort, type Provider } from '../../cocoach/connection';
import { FilledButton, ICON, Segmented, Sheet, TextButton, toast } from '../kit';

const EFFORT_LABEL: Record<Effort, string> = { low: 'Low', medium: 'Medium', high: 'High' };
/** More models than this get a search field. */
const MANY = 25;

export function ConnectSheet({ onClose }: { onClose: () => void }) {
  const now = connection();
  const [provider, setProvider] = useState<Provider | null>(now?.provider ?? null);
  const [typed, setTyped] = useState('');
  const [remember, setRemember] = useState(now ? isRemembered(now.provider) : false);
  const [model, setModel] = useState(now?.model ?? '');
  const [effort, setEffort] = useState<Effort>(now?.effort ?? 'medium');
  const [models, setModels] = useState<Model[]>([]);
  const [find, setFind] = useState('');
  const [status, setStatus] = useState<{ ok: boolean; text: string } | null>(null);
  const [checking, setChecking] = useState(false);
  /** The check whose answer still counts; choosing another provider or key drops it. */
  const latest = useRef(0);
  useEffect(() => () => { latest.current = -1; }, []);

  const saved = provider ? keyFor(provider) : null, key = typed.trim() || saved || '';
  const choose = (p: Provider | null) => {
    if (p === provider) return;
    latest.current++;
    setProvider(p); setTyped(''); setModels([]); setFind(''); setStatus(null); setChecking(false);
    setRemember(!!p && isRemembered(p));
    setModel(p && p === now?.provider ? now.model : p ? PROVIDER[p].defaultModel ?? '' : '');
  };
  const check = async () => {
    if (!provider || !key) return;
    const mine = ++latest.current;
    setChecking(true); setStatus(null);
    let out: { models: Model[] } | { error: string };
    try { out = await (await import('../../cocoach/agent')).listModels(provider, key); } catch { out = { error: 'Could not load this part of the app. Check the connection.' }; }
    if (latest.current !== mine) return;
    setChecking(false);
    if ('error' in out) { setStatus({ ok: false, text: out.error }); return; }
    const list = out.models;
    setModels(list);
    if (list.length && !list.some((m) => m.id === model)) setModel('');
    setStatus({ ok: true, text: list.length ? `The key works. ${list.length} model${list.length === 1 ? '' : 's'} to choose from.` : 'The key works, but it lists no models.' });
  };
  const save = () => {
    if (!provider) goOffline();
    else { connect({ provider, model, effort }, key, remember); toast(`Connected to ${PROVIDER[provider].short} · ${prettyModel(model)}`); }
    onClose();
  };
  const forget = () => { removeKey(provider!); latest.current++; setTyped(''); setModels([]); setChecking(false); setRemember(false); setStatus({ ok: true, text: 'The key was removed from this browser.' }); };

  const words = find.toLowerCase().split(/\s+/).filter(Boolean);
  const shown = models.filter((m) => m.id === model || words.every((w) => `${m.label} ${m.id}`.toLowerCase().includes(w)));
  // The model already chosen stays in the list before the key has been checked.
  const options = model && !shown.some((m) => m.id === model) ? [{ id: model, label: prettyModel(model) }, ...shown] : shown;
  const hasEffort = provider === 'ANTHROPIC' && /^claude-\w+-5/.test(model);

  return (
    <Sheet title="Connect your AI" onClose={onClose} footer={<>
      <TextButton onClick={onClose}>Cancel</TextButton>
      <FilledButton onClick={save} disabled={!!provider && (!key || !model || checking)}>{provider ? 'Connect' : 'Use offline engine'}</FilledButton>
    </>}>
      <p class="t-body-medium muted">Use your own key with Co-Coach for open questions and any drill you can describe. The offline engine needs no key.</p>
      <div class="ai-choice" role="radiogroup" aria-label="Who answers">
        {[null, ...PROVIDERS].map((p) => (
          <button key={p ?? 'offline'} type="button" role="radio" aria-checked={p === provider} class="t-label-large" onClick={() => choose(p)}>{p ? PROVIDER[p].label : 'Offline engine'}</button>
        ))}
      </div>
      {!provider ? (
        <p class="t-body-medium" style={{ marginTop: '16px' }}>Draws rondos, passing ladders, small-sided games, build-outs and finishing drills, edits the drill on the pitch and answers common coaching questions. Free, works without internet, and sends nothing anywhere.</p>
      ) : (
        // Not a <form>: browsers would offer to save the key as a password.
        <div>
          <label class="field">
            <span class="t-label-medium">{saved ? `${PROVIDER[provider].label} key (saved, ends in ${saved.slice(-4)}). Paste a new one to replace it` : `${PROVIDER[provider].label} key`}</span>
            <input id="ai-key" class="input t-body-large" type="password" value={typed} placeholder={PROVIDER[provider].keyHint} autocomplete="off" autocapitalize="off" spellcheck={false}
              onInput={(e) => { latest.current++; setChecking(false); setTyped((e.target as HTMLInputElement).value); setStatus(null); }} onKeyDown={(e) => { if (e.key === 'Enter') void check(); }} />
          </label>
          <div class="ai-row">
            <FilledButton tone="soft" icon={ICON.check} disabled={!key || checking} onClick={() => void check()}>{checking ? 'Checking…' : 'Check key'}</FilledButton>
            <a class="text-btn t-label-large" href={PROVIDER[provider].keyPage} target="_blank" rel="noopener noreferrer">Get a key</a>
            {saved && <TextButton tone="danger" onClick={forget}>Remove key</TextButton>}
          </div>
          <p class={'t-body-medium' + (status && !status.ok ? ' ai-bad' : '')} role="status" style={{ marginTop: status ? '8px' : 0 }}>{status?.text}</p>
          {models.length > MANY && (
            <label class="field"><span class="t-label-medium">Find a model</span>
              <input class="input t-body-large" type="search" value={find} autocomplete="off" onInput={(e) => setFind((e.target as HTMLInputElement).value)} /></label>
          )}
          <label class="field"><span class="t-label-medium">Model</span>
            <select id="ai-model" class="input t-body-large" value={model} disabled={!options.length} onChange={(e) => setModel((e.target as HTMLSelectElement).value)}>
              <option value="">{options.length ? 'Choose a model' : 'Check the key to list models'}</option>
              {options.map((m) => <option key={m.id} value={m.id}>{m.label}</option>)}
            </select>
          </label>
          {hasEffort && <>
            <h3 class="t-title-small sheet-heading">Effort</h3>
            <Segmented label="Effort" value={effort} onChange={setEffort} options={EFFORTS.map((e) => ({ value: e, label: EFFORT_LABEL[e] }))} />
            <p class="t-body-small muted" style={{ marginTop: '6px' }}>Higher effort thinks longer and costs more.</p>
          </>}
          <label class="ai-remember">
            <input type="checkbox" checked={remember} onChange={(e) => setRemember((e.target as HTMLInputElement).checked)} />
            <span class="t-body-medium">Remember the key on this device<br /><span class="t-body-small muted">Off: it is forgotten when you close this tab. Turn it on only on a device that is yours.</span></span>
          </label>
          <p class="t-body-small muted" style={{ marginTop: '12px' }}>Your prompts, and the drill on the pitch with its names and notes, go straight from this browser to {PROVIDER[provider].label}, under its terms. They never pass through OpenPitchAI, and your key is never put in exports or team sync. {PROVIDER[provider].label} may charge you for use.</p>
        </div>
      )}
    </Sheet>
  );
}
