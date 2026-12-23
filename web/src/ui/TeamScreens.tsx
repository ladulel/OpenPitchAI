// Teams, joining (QR, PIN, link) and linked devices. No accounts: a random member ID and a display name.
import { useEffect, useRef, useState } from 'preact/hooks';
import type { Exercise, Session } from '../model/types';
import { exerciseTitle, sessionTitle } from '../model/types';
import { listLibrary, type LibraryRecord } from '../store/library';
import { sync, type SpaceState, type TeamItem, defaultRelay, PinJoinError } from '../sync/engine';
import { parseLink, type LinkParams } from '../sync/links';
import { RelayError } from '../sync/api';
import { Dialog, FilledButton, Icon, ICON, IconButton, MenuButton, Sheet, TextButton, toast, DIVIDER, type MenuItem } from './kit';
import { QrCode, QrScanner } from './qr';
import { KindTag, Thumb, recordTitle } from './StartScreen';
import { usePrefs } from './prefs';
import { statusText, useFastPoll, useSync } from './useSync';

const errText = (e: unknown) => {
  if (e instanceof RelayError) {
    if (e.code === 'network') return 'Could not reach the sync server. Check the connection and try again.';
    if (e.code === 'invalid_pin') return 'That PIN is wrong or has expired. Ask for a fresh one.';
    if (e.code === 'bad_invite') return 'This invite is no longer valid. Ask a team member for a fresh QR code.';
    if (e.code === 'rate_limited') return 'Too many tries. Wait a few minutes and try again.';
    return e.message;
  }
  return (e as Error)?.message ?? 'Something went wrong.';
};

export function Header({ title, sub, onBack, right }: { title: string; sub?: string; onBack: () => void; right?: preact.ComponentChildren }) {
  return (
    <div class="bar top">
      <div class="topbar">
        <IconButton path={ICON.back} label="Back" onClick={onBack} />
        <div style={{ flex: 1, minWidth: 0, padding: '0 8px' }}>
          <h1 class="t-title-medium" style={{ whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>{title}</h1>
          {sub && <p class="t-label-medium muted">{sub}</p>}
        </div>
        {right}
      </div>
    </div>
  );
}

function SyncLine() {
  const st = useSync();
  return <span class="row gap-6 t-label-medium muted"><span class={'sync-dot ' + st.state} />{statusText(st)}{st.transport && st.state === 'live' ? ` · ${st.transport === 'ws' ? 'live' : st.transport === 'sse' ? 'stream' : 'polling'}` : ''}</span>;
}

/** Asks for the coach's display name once (shown to team mates). */
export function NameField({ value, onInput }: { value: string; onInput: (v: string) => void }) {
  return (
    <label class="field">
      <span class="t-label-medium">Your name, as team mates see it</span>
      <input class="input t-body-large" value={value} maxLength={40} placeholder="e.g. Coach Deng" autoComplete="nickname" data-autofocus
        onInput={(e) => onInput((e.target as HTMLInputElement).value)} />
    </label>
  );
}

// ---------------------------------------------------------------- create

export function CreateTeamScreen({ go }: { go: (h: string) => void }) {
  const [name, setName] = useState('');
  const [me, setMe] = useState(sync.displayName);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState('');
  const create = async () => {
    setBusy(true); setErr('');
    try {
      if (me.trim() !== sync.displayName) await sync.setDisplayName(me);
      const s = await sync.createTeam(name);
      go(`#/team/${s.sid}/invite`);
    } catch (e) { setErr(errText(e)); } finally { setBusy(false); }
  };
  return (
    <div class="page">
      <Header title="Create a team" onBack={() => go('#/')} />
      <div class="page-body"><div class="page-inner" style={{ maxWidth: '560px' }}>
        <p class="t-body-medium muted" style={{ marginTop: '8px' }}>You become the team admin. Coaches you invite see everything the team shares; only the author of an item can change it, and anyone can copy it to their own work.</p>
        <form onSubmit={(e) => { e.preventDefault(); if (name.trim() && me.trim()) void create(); }}>
          <label class="field">
            <span class="t-label-medium">Team name</span>
            <input class="input t-body-large" value={name} maxLength={60} placeholder="e.g. U12 coaches" data-autofocus autoFocus onInput={(e) => setName((e.target as HTMLInputElement).value)} />
          </label>
          <NameField value={me} onInput={setMe} />
          {err && <p class="notice warn t-body-medium" style={{ marginTop: '12px' }}><Icon path={ICON.alert} size={20} />{err}</p>}
          <div class="row" style={{ marginTop: '20px', justifyContent: 'flex-end' }}>
            <FilledButton onClick={() => void create()} disabled={busy || !name.trim() || !me.trim()} icon={ICON.group}>{busy ? 'Creating…' : 'Create team'}</FilledButton>
          </div>
        </form>
      </div></div>
    </div>
  );
}

// ---------------------------------------------------------------- join

export function JoinScreen({ go, link }: { go: (h: string) => void; link: string | null }) {
  const [params, setParams] = useState<LinkParams | null>(null);
  const [err, setErr] = useState('');
  const [mode, setMode] = useState<'scan' | 'pin' | 'link'>(matchMedia('(pointer: coarse)').matches ? 'scan' : 'pin');
  const [me, setMe] = useState(sync.displayName);
  const [busy, setBusy] = useState(false);
  const [pin, setPin] = useState('');
  const [sas, setSas] = useState<{ code: string; until: number } | null>(null);
  const [tick, setTick] = useState(Date.now());
  useEffect(() => { if (!sas) return; const t = setInterval(() => setTick(Date.now()), 1000); return () => clearInterval(t); }, [sas]);
  const [paste, setPaste] = useState('');
  const abort = useRef<AbortController | null>(null);
  useEffect(() => {
    if (!link) return;
    try { setParams(parseLink(link)); } catch (e) { setErr((e as Error).message); }
  }, [link]);
  useEffect(() => () => abort.current?.abort(), []);

  const done = (s: SpaceState) => {
    toast(s.kind === 'pair' ? 'Linked. Your library will stay in step.' : `Joined ${s.name || 'the team'}`);
    go(s.kind === 'pair' ? '#/devices' : `#/team/${s.sid}`);
  };
  const joinLink = async (p: LinkParams) => {
    setBusy(true); setErr('');
    try {
      if (me.trim() && me.trim() !== sync.displayName) await sync.setDisplayName(me);
      done(await sync.joinByLink(p));
    } catch (e) { setErr(errText(e)); } finally { setBusy(false); }
  };
  const joinPin = async () => {
    setBusy(true); setErr(''); setSas(null);
    abort.current = new AbortController();
    try {
      if (me.trim() && me.trim() !== sync.displayName) await sync.setDisplayName(me);
      done(await sync.joinByPin(pin, (code, until) => { setSas({ code, until: Date.parse(until) }); setTick(Date.now()); }, defaultRelay(), abort.current.signal));
    } catch (e) {
      if (!abort.current?.signal.aborted) setErr(errText(e));
      if (e instanceof PinJoinError) setPin(''); // that PIN is spent
      setSas(null);
    } finally { setBusy(false); }
  };
  const fromText = (t: string) => {
    try { setParams(parseLink(t)); setErr(''); } catch (e) { setErr((e as Error).message); }
  };

  if (params) {
    const pair = params.t === 'pair';
    return (
      <div class="page">
        <Header title={pair ? 'Link this device' : `Join ${params.n || 'team'}`} onBack={() => { setParams(null); if (link) go('#/'); }} />
        <div class="page-body"><div class="page-inner" style={{ maxWidth: '560px' }}>
          <div class="notice t-body-medium" style={{ marginTop: '8px' }}><Icon path={ICON.shield} size={20} />
            {pair ? 'This device will share your library with the device that showed the code. Everything is encrypted end to end; the sync server cannot read it.'
              : `You are joining “${params.n || 'a team'}”. You will see the sessions and exercises the coaches share, and can share your own. Everything is encrypted end to end.`}
          </div>
          {!pair && <NameField value={me} onInput={setMe} />}
          {err && <p class="notice warn t-body-medium" style={{ marginTop: '12px' }}><Icon path={ICON.alert} size={20} />{err}</p>}
          <div class="row" style={{ marginTop: '20px', justifyContent: 'flex-end', gap: '8px' }}>
            <TextButton onClick={() => { setParams(null); go('#/'); }}>Cancel</TextButton>
            <FilledButton id="join-confirm" onClick={() => void joinLink(params)} disabled={busy || (!pair && !me.trim())} icon={pair ? ICON.pair : ICON.addPerson}>{busy ? 'Joining…' : pair ? 'Link device' : 'Join team'}</FilledButton>
          </div>
        </div></div>
      </div>
    );
  }

  return (
    <div class="page">
      <Header title="Join a team or link a device" onBack={() => { abort.current?.abort(); go('#/'); }} />
      <div class="page-body"><div class="page-inner" style={{ maxWidth: '560px' }}>
        <div class="tabs" role="tablist" style={{ marginTop: '4px' }}>
          {([['scan', 'Scan QR'], ['pin', 'Enter PIN'], ['link', 'Paste link']] as const).map(([m, l]) => (
            <button key={m} type="button" role="tab" class="tab t-label-large" aria-selected={mode === m} onClick={() => { setMode(m); setErr(''); }}>{l}</button>
          ))}
        </div>
        <div style={{ marginTop: '16px' }}>
          {mode === 'scan' && <>
            <p class="t-body-medium muted" style={{ marginBottom: '12px' }}>Point the camera at the QR code on the other screen (Team → Invite, or Your devices).</p>
            <QrScanner onResult={fromText} onError={(m) => { setErr(m); setMode('pin'); }} />
          </>}
          {mode === 'pin' && <>
            <p class="t-body-medium muted">Ask a team member (or your other device) for the 6-digit PIN. It works once; they see your name and approve you.</p>
            <NameField value={me} onInput={setMe} />
            <label class="field">
              <span class="t-label-medium">PIN</span>
              <input class="input pin-input" disabled={busy} inputMode="numeric" autoComplete="one-time-code" pattern="[0-9]*" maxLength={7} value={pin} placeholder="000000" aria-label="6-digit PIN"
                onInput={(e) => setPin((e.target as HTMLInputElement).value.replace(/\D/g, '').slice(0, 6))} />
            </label>
            {sas && (
              <div class="qr-card" style={{ marginTop: '16px' }} role="status" id="pin-waiting">
                <span class="t-label-large muted">Safety code</span>
                <span class="sas" id="sas-code">{sas.code}</span>
                <p class="t-body-small muted" style={{ textAlign: 'center' }}>The other screen shows your name and the same four digits. Waiting for them to approve; if the digits differ, they should deny.</p>
                <p class="t-label-medium muted tnum"><span class="sync-dot connecting" style={{ display: 'inline-block', marginRight: '6px' }} />Waiting for approval · {clock(Math.max(0, sas.until - tick))}</p>
              </div>
            )}
            <div class="row" style={{ marginTop: '20px', justifyContent: 'flex-end' }}>
              {busy ? <TextButton onClick={() => abort.current?.abort()}>Cancel</TextButton> : null}
              <FilledButton id="pin-join" onClick={() => void joinPin()} disabled={busy || pin.length !== 6 || !me.trim()} icon={ICON.pin}>{busy ? (sas ? 'Waiting…' : 'Joining…') : 'Join'}</FilledButton>
            </div>
          </>}
          {mode === 'link' && <>
            <label class="field">
              <span class="t-label-medium">Invite link</span>
              <textarea class="input t-body-medium" rows={3} value={paste} placeholder="https://…/join#v=1&…" onInput={(e) => setPaste((e.target as HTMLTextAreaElement).value)} />
            </label>
            <div class="row" style={{ marginTop: '16px', justifyContent: 'flex-end' }}>
              <FilledButton onClick={() => fromText(paste)} disabled={!paste.trim()} icon={ICON.link}>Continue</FilledButton>
            </div>
          </>}
          {err && <p class="notice warn t-body-medium" id="join-error" role="alert" style={{ marginTop: '12px' }}><Icon path={ICON.alert} size={20} />{err}</p>}
        </div>
      </div></div>
    </div>
  );
}

// ---------------------------------------------------------------- invite panel (team or pair)

const clock = (ms: number) => `${Math.floor(ms / 60000)}:${String(Math.floor(ms / 1000) % 60).padStart(2, '0')}`;

function InvitePanel({ s, title }: { s: SpaceState; title: string }) {
  const link = sync.linkFor(s);
  // Coming back to this panel shows the PIN still open on this device (and any request waiting on it).
  const [pin, setPin] = useState<{ pin: string; inviteId: string; expiresAt: string } | null>(() => {
    const open = Object.entries(s.pins ?? {}).map(([inviteId, p]) => ({ inviteId, pin: p.pin, expiresAt: s.requests?.[inviteId]?.expiresAt ?? p.expiresAt }))
      .filter((p) => Date.parse(p.expiresAt) > Date.now()).sort((a, b) => (a.expiresAt < b.expiresAt ? 1 : -1));
    return open[0] ?? null;
  });
  const [now, setNow] = useState(Date.now());
  const [err, setErr] = useState('');
  const [busy, setBusy] = useState(false);
  const epoch = useRef(s.epoch);
  useEffect(() => { if (s.epoch !== epoch.current) { epoch.current = s.epoch; setPin(null); } }, [s.epoch]); // a reset or rotation cancels open PINs
  const request = pin ? s.requests?.[pin.inviteId] : undefined;
  const answered = pin ? s.claims?.[pin.inviteId] : undefined;
  const left = pin ? Math.max(0, Date.parse(request?.expiresAt ?? pin.expiresAt) - now) : 0;
  const pair = s.kind === 'pair';
  // While a PIN is up (waiting for a claim, then for the coach to decide): follow the relay closely, and stop when it is
  // answered or expires. A relay in poll mode is polled about every 1.75 s by the engine; otherwise this screen asks itself.
  const until = pin ? Date.parse(request?.expiresAt ?? pin.expiresAt) : 0;
  const waiting = !!pin && !answered && until > Date.now();
  useFastPoll(waiting, until);
  useEffect(() => {
    if (!waiting) return;
    const t = setInterval(() => {
      setNow(Date.now());
      if (Date.now() >= until) { clearInterval(t); return; }
      if (!sync.isPolling(s.relay)) void sync.refreshInfo(s.sid);
    }, 2000);
    return () => clearInterval(t);
  }, [waiting, until]);
  const newPin = async () => { setErr(''); try { setPin(await sync.createPin(s.sid)); setNow(Date.now()); } catch (e) { setErr(errText(e)); } };
  const answer = async (approve: boolean) => {
    if (!pin) return;
    setBusy(true); setErr('');
    try { await (approve ? sync.approveRequest(s.sid, pin.inviteId) : sync.denyRequest(s.sid, pin.inviteId)); }
    catch (e) { setErr(errText(e)); } finally { setBusy(false); }
  };
  const copy = async () => {
    try { await navigator.clipboard.writeText(link); toast('Invite link copied'); }
    catch { toast('Copy did not work here; select the link and copy it.'); }
  };
  return (
    <div style={{ display: 'grid', gap: '16px', gridTemplateColumns: 'repeat(auto-fit, minmax(260px, 1fr))', marginTop: '16px' }}>
      <div class="qr-card" data-link={link}>
        <span class="t-title-small">{title}</span>
        <QrCode text={link} size={232} label={`QR code: ${title}`} />
        <p class="t-body-small muted" style={{ textAlign: 'center' }}>Scan with the phone camera or the OpenPitchAI app. The code carries the key, so show it only to people you mean to let in.</p>
        <div class="row gap-8 wrap" style={{ justifyContent: 'center' }}>
          <button type="button" class="outline-btn t-label-large" onClick={() => void copy()}><Icon path={ICON.copy} size={18} />Copy link</button>
          {typeof navigator.share === 'function' && <button type="button" class="outline-btn t-label-large" onClick={() => navigator.share({ title, url: link }).catch(() => {})}><Icon path={ICON.shareAlt} size={18} />Share link</button>}
        </div>
      </div>
      <div class="qr-card" aria-live="polite">
        <span class="t-title-small">Or use a PIN</span>
        {!pin && <>
          <p class="t-body-small muted" style={{ textAlign: 'center' }}>For a device that cannot scan. A PIN works once, and you approve who used it.</p>
          <FilledButton id="make-pin" tone="soft" icon={ICON.pin} onClick={() => void newPin()}>Show a PIN</FilledButton>
        </>}
        {pin && !request && !answered && left > 0 && <>
          <span class="pin-digits" id="pin-digits" aria-label={`PIN ${pin.pin.split('').join(' ')}`}>{pin.pin.slice(0, 3)} {pin.pin.slice(3)}</span>
          <span class="t-label-medium muted tnum"><Icon path={ICON.timer} size={16} style={{ display: 'inline', verticalAlign: '-3px' }} /> {clock(left)} left · waiting</span>
        </>}
        {pin && !answered && left <= 0 && <>
          <p class="t-body-medium muted">{request ? 'Nobody answered the request in time, so it expired.' : 'That PIN expired.'}</p>
          <FilledButton tone="soft" icon={ICON.refresh} onClick={() => void newPin()}>New PIN</FilledButton>
        </>}
        {request && !answered && left > 0 && (
          <div class="join-request" id="join-request">
            {request.name
              ? <span class="t-title-small" id="request-name">{pair ? `${request.name}'s ${request.device ?? 'device'} wants to link` : `${request.name} wants to join`}</span>
              : <span class="t-title-small">Someone entered the PIN…</span>}
            <span class="t-label-medium muted">Safety code</span>
            <span class="sas" id="inviter-sas">{request.sas}</span>
            <p class="t-body-small muted" style={{ textAlign: 'center' }}>
              {request.name ? 'Approve only if their screen shows the same four digits.' : 'Waiting for their name. If you did not give this PIN to anyone, deny it.'}
            </p>
            <div class="row gap-8" style={{ justifyContent: 'center' }}>
              <TextButton id="pin-deny" tone="danger" disabled={busy} onClick={() => void answer(false)}>Deny</TextButton>
              <FilledButton id="pin-approve" icon={ICON.check} disabled={busy || !request.name} onClick={() => void answer(true)}>Approve</FilledButton>
            </div>
            <span class="t-label-small muted tnum">{clock(left)} to decide</span>
          </div>
        )}
        {answered && <>
          {answered.outcome === 'denied'
            ? <p class="t-body-medium" id="pin-outcome">Denied. {answered.name ?? 'They'} {answered.name ? 'was' : 'were'} told no; nothing was sent.</p>
            : <>
              <p class="t-body-medium" id="pin-outcome">{answered.name ?? 'They'} {pair ? 'can now link' : 'can now join'}. Safety code</p>
              <span class="sas">{answered.sas}</span>
            </>}
          <div class="row gap-8">
            <TextButton onClick={() => setPin(null)}>Done</TextButton>
            <FilledButton tone="soft" icon={ICON.pin} onClick={() => void newPin()}>Another PIN</FilledButton>
          </div>
        </>}
        {err && <p class="notice warn t-body-small"><Icon path={ICON.alert} size={18} />{err}</p>}
      </div>
    </div>
  );
}

// ---------------------------------------------------------------- team

export function TeamScreen({ sid, tab, go, onOpenItem, onCopied }: { sid: string; tab: string; go: (h: string) => void; onOpenItem: (s: SpaceState, it: TeamItem) => void; onCopied: (r: LibraryRecord) => void }) {
  useSync();
  const pr = usePrefs();
  const s = sync.space(sid);
  const [items, setItems] = useState<TeamItem[]>([]);
  const [locked, setLocked] = useState(0);
  const [confirm, setConfirm] = useState<{ title: string; body: string; label: string; run: () => Promise<void> } | null>(null);
  const [shareSheet, setShareSheet] = useState(false);
  const [rename, setRename] = useState(false);
  const [handOver, setHandOver] = useState(false);
  const since = s?.since, members = s?.members.length;
  useEffect(() => { if (!s) return; sync.teamItems(sid).then(setItems); sync.lockedCount(sid).then(setLocked); }, [sid, since, members, sync.status.pending]);
  useEffect(() => { if (s && !s.removed && !s.gone) void sync.sync(sid); }, [sid]);
  // Someone is waiting for this coach to approve them: follow the relay closely until it is answered (or 5 minutes pass).
  useFastPoll(!!s && !s.removed && !s.gone && sync.joinRequests().some((r) => r.sid === sid));
  if (!s) return <div class="page"><Header title="Team" onBack={() => go('#/')} /><div class="page-body"><p class="t-body-medium muted" style={{ marginTop: '16px' }}>This team is not on this device.</p></div></div>;
  const admin = sync.isAdmin(s);
  const lost = s.removed || s.gone;
  const name = (id: string) => (id === s.memberId ? 'You' : sync.memberName(s, id));
  const run = async (f: () => Promise<void>) => { try { await f(); } catch (e) { toast(errText(e)); } };

  const deleteConfirm = {
    title: 'Delete the team?', body: 'Everyone loses access and the shared library is deleted from the sync server. Each coach keeps their own work on their own device.', label: 'Delete team',
    run: async () => { await sync.deleteTeam(sid); go('#/'); },
  };
  const makeAdmin = (id: string, thenLeave = false) => ({
    title: thenLeave ? `Make ${name(id)} admin and leave?` : `Make ${name(id)} the admin?`,
    body: (thenLeave ? '' : 'You become an ordinary coach. ') + `${name(id)} can then remove coaches, reset the invite and remove items or the whole team. A team has one admin at a time.` + (thenLeave ? ' You stop seeing the team library; your own work stays on this device.' : ''),
    label: thenLeave ? 'Hand over and leave' : 'Make admin',
    run: async () => {
      await sync.makeAdmin(sid, id);
      if (thenLeave) { await sync.leave(sid); go('#/'); } else toast(`${name(id)} is now the admin`);
    },
  });
  const itemMenu = (it: TeamItem): (MenuItem | null)[] => [
    { label: 'Copy to my work', icon: ICON.copy, onClick: () => run(async () => { const r = await sync.copyToMyWork(it); onCopied(r); }) },
    it.author === s.memberId ? { label: 'Stop sharing', icon: ICON.unlink, onClick: () => run(() => sync.unshare(sid, it.id)) } : null,
    admin && it.author !== s.memberId ? { label: 'Remove from team', icon: ICON.trash, danger: true, onClick: () => setConfirm({
      title: 'Remove this item?', body: `“${it.kind === 'session' ? sessionTitle(it.data as Session) : exerciseTitle(it.data as Exercise)}” by ${name(it.author)} disappears for everyone in the team. Their own copy on their device stays.`,
      label: 'Remove', run: () => sync.unshare(sid, it.id),
    }) } : null,
  ];
  const menu: (MenuItem | null)[] = [
    { label: 'Your name in this team', icon: ICON.person, onClick: () => setRename(true) },
    { label: 'Sync now', icon: ICON.refresh, onClick: () => run(() => sync.sync(sid)), disabled: !!lost },
    DIVIDER,
    admin && !lost ? { label: 'Leave team', icon: ICON.leave, onClick: () => setHandOver(true) } : null,
    admin && !lost ? { label: 'Delete team', icon: ICON.trash, danger: true, onClick: () => setConfirm(deleteConfirm) } : null,
    !admin && !lost ? { label: 'Leave team', icon: ICON.leave, danger: true, onClick: () => setConfirm({
      title: 'Leave the team?', body: 'You stop seeing the team library and your shared items are no longer updated. Your own work stays on this device.', label: 'Leave',
      run: async () => { await sync.leave(sid); go('#/'); },
    }) } : null,
    lost ? { label: 'Remove from this device', icon: ICON.trash, danger: true, onClick: () => run(async () => { await sync.forget(sid); go('#/'); }) } : null,
  ];

  return (
    <div class="page">
      <Header title={s.name || 'Team'} onBack={() => go('#/')} right={<MenuButton label="Team options" items={menu} id="team-menu" />} />
      <div class="page-body"><div class="page-inner">
        <div class="row" style={{ margin: '8px 0 4px', gap: '12px' }}><SyncLine />{admin && <span class="author-chip t-label-medium"><Icon path={ICON.admin} size={14} />Admin</span>}</div>
        {s.removed && <p class="notice warn t-body-medium" role="alert"><Icon path={ICON.alert} size={20} />The admin removed you from this team. Your own work is still on this device.</p>}
        {s.gone && <p class="notice warn t-body-medium" role="alert"><Icon path={ICON.alert} size={20} />This team was deleted. Your own work is still on this device.</p>}
        {!lost && tab !== 'invite' && sync.joinRequests().filter((r) => r.sid === sid).slice(0, 1).map((r) => (
          <p key={r.inviteId} class="notice t-body-medium" role="status" style={{ marginTop: '8px', alignItems: 'center' }}>
            <Icon path={ICON.addPerson} size={20} />
            <span style={{ flex: 1 }}>{r.name ? `${r.name} wants to join with your PIN.` : 'Someone entered your PIN.'}</span>
            <TextButton onClick={() => go(`#/team/${sid}/invite`)}>Review</TextButton>
          </p>
        ))}
        {!lost && (
          <div class="tabs" role="tablist" style={{ marginTop: '8px' }}>
            {([['library', 'Library'], ['coaches', `Coaches (${s.members.length})`], ['invite', 'Invite']] as const).map(([t, l]) => (
              <button key={t} type="button" role="tab" class="tab t-label-large" aria-selected={tab === t} onClick={() => go(`#/team/${sid}${t === 'library' ? '' : '/' + t}`)}>{l}</button>
            ))}
          </div>
        )}
        {!lost && tab === 'library' && <>
          <div class="lib-intro">
            <p class="t-body-small muted">{items.length ? 'Open any item to view it. Only its author can change it; copy it to make your own version.' : 'Nothing shared yet.'}</p>
            <FilledButton id="share-from-library" tone="soft" icon={ICON.plus} onClick={() => setShareSheet(true)}>Share from my library</FilledButton>
          </div>
          {locked > 0 && <p class="notice t-body-small"><Icon path={ICON.info} size={18} />{locked} item{locked === 1 ? '' : 's'} waiting for the new team key. A team mate's device hands it over the next time it is online.</p>}
          {items.map((it) => (
            <div key={it.id} class="row">
              <button type="button" class="lib-row" onClick={() => onOpenItem(s, it)} aria-label={`Open ${it.kind === 'session' ? sessionTitle(it.data as Session) : exerciseTitle(it.data as Exercise)} by ${name(it.author)}`}>
                <Thumb r={it} w={72} h={56} night={pr.night} style={pr.iconStyle} />
                <span class="body">
                  <span class="title t-title-small" style={{ display: 'block' }}>{it.kind === 'session' ? sessionTitle(it.data as Session) : exerciseTitle(it.data as Exercise)}</span>
                  <span class="meta-row" style={{ margin: '4px 0 0' }}>
                    <KindTag kind={it.kind} />
                    <span class="author-chip t-label-small"><Icon path={ICON.person} size={14} />{name(it.author)}</span>
                    <span class="m t-label-medium">{new Date(it.updatedAt).toLocaleDateString(undefined, { day: 'numeric', month: 'short' })}</span>
                  </span>
                </span>
              </button>
              <MenuButton label="Item options" items={itemMenu(it)} />
            </div>
          ))}
        </>}
        {!lost && tab === 'coaches' && <div style={{ marginTop: '8px' }}>
          {s.members.map((m) => (
            <div key={m.id} class="member-row">
              <span class="avatar">{(name(m.id) || '?').slice(0, 1).toUpperCase()}</span>
              <span style={{ flex: 1, minWidth: 0 }}>
                <span class="t-title-small" style={{ display: 'block' }}>{name(m.id)}{m.id === s.memberId && sync.displayName ? ` (${sync.displayName})` : ''}</span>
                <span class="t-body-small muted">{[m.role === 'admin' ? 'Admin' : 'Coach', m.device, s.needsKey.includes(m.id) ? 'waiting for the new key' : ''].filter(Boolean).join(' · ')}</span>
              </span>
              {admin && m.id !== s.memberId && (
                <MenuButton label={`Options for ${name(m.id)}`} items={[
                  { label: 'Make admin', icon: ICON.admin, onClick: () => setConfirm(makeAdmin(m.id)) },
                  { label: 'Remove from team', icon: ICON.removeMember, danger: true, onClick: () => setConfirm({
                    title: `Remove ${name(m.id)}?`, body: 'They lose access at once and the team key is changed, so nothing shared from now on reaches them. What they already copied stays with them.', label: 'Remove',
                    run: () => sync.removeMember(sid, m.id),
                  }) },
                ]} />
              )}
            </div>
          ))}
        </div>}
        {!lost && tab === 'invite' && <>
          <InvitePanel s={s} title={`Join ${s.name || 'the team'}`} />
          {admin && <div class="row" style={{ marginTop: '16px' }}>
            <span class="t-body-small muted" style={{ flex: 1 }}>Shared the code somewhere it should not be? Reset it; old codes and PINs stop working and the team key changes.</span>
            <TextButton id="reset-invite" onClick={() => setConfirm({ title: 'Reset the invite?', body: 'The current QR code, link and any open PINs stop working, and the team key changes, so an old code cannot read anything shared from now on. Coaches already in the team are not affected.', label: 'Reset', run: async () => { await sync.resetInvite(sid); toast('Invite reset. Show the new code to anyone still joining.'); } })}>Reset invite</TextButton>
          </div>}
        </>}
      </div></div>
      {confirm && (
        <Dialog title={confirm.title} onClose={() => setConfirm(null)} actions={<>
          <TextButton onClick={() => setConfirm(null)}>Cancel</TextButton>
          <TextButton tone="danger" onClick={() => { const c = confirm; setConfirm(null); void run(c.run); }}>{confirm.label}</TextButton>
        </>}><p class="t-body-medium muted">{confirm.body}</p></Dialog>
      )}
      {rename && <RenameDialog onClose={() => setRename(false)} />}
      {handOver && <HandOverDialog s={s} name={name} onClose={() => setHandOver(false)} onPick={(id) => { setHandOver(false); setConfirm(makeAdmin(id, true)); }} onDelete={() => { setHandOver(false); setConfirm(deleteConfirm); }} />}
      {shareSheet && <ShareSheet sid={sid} onClose={() => setShareSheet(false)} />}
    </div>
  );
}

/** An admin who wants to leave picks the next admin first (or deletes the team): leaving never deletes a team. */
function HandOverDialog({ s, name, onClose, onPick, onDelete }: { s: SpaceState; name: (id: string) => string; onClose: () => void; onPick: (id: string) => void; onDelete: () => void }) {
  const others = s.members.filter((m) => m.id !== s.memberId);
  const [pick, setPick] = useState(others[0]?.id ?? '');
  return (
    <Dialog title={others.length ? 'Hand over before you leave' : 'You are the only coach'} onClose={onClose} actions={<>
      <TextButton onClick={onClose}>Cancel</TextButton>
      {others.length
        ? <TextButton id="handover-next" disabled={!pick} onClick={() => onPick(pick)}>Continue</TextButton>
        : <TextButton tone="danger" onClick={onDelete}>Delete team</TextButton>}
    </>}>
      {others.length ? <>
        <p class="t-body-medium muted">You are the admin. Choose who takes over, then you leave. Or <button type="button" class="link-btn" onClick={onDelete}>delete the team</button> for everyone.</p>
        <div class="pick-list" role="radiogroup" aria-label="New admin">
          {others.map((m) => (
            <label key={m.id} class="pick-row">
              <input type="radio" name="new-admin" value={m.id} checked={pick === m.id} onChange={() => setPick(m.id)} />
              <span class="avatar" aria-hidden="true">{(name(m.id) || '?').slice(0, 1).toUpperCase()}</span>
              <span class="t-body-large">{name(m.id)}</span>
            </label>
          ))}
        </div>
      </> : <p class="t-body-medium muted">Nobody else is in this team, so there is nobody to hand it to. Delete the team to leave it; your own work stays on this device.</p>}
    </Dialog>
  );
}

function RenameDialog({ onClose }: { onClose: () => void }) {
  const [v, setV] = useState(sync.displayName);
  return (
    <Dialog title="Your name" onClose={onClose} actions={<><TextButton onClick={onClose}>Cancel</TextButton><TextButton disabled={!v.trim()} onClick={() => { void sync.setDisplayName(v); onClose(); }}>Save</TextButton></>}>
      <NameField value={v} onInput={setV} />
      <p class="t-body-small muted">Used in every team and on your linked devices.</p>
    </Dialog>
  );
}

function ShareSheet({ sid, onClose }: { sid: string; onClose: () => void }) {
  const pr = usePrefs();
  const [recs, setRecs] = useState<LibraryRecord[] | null>(null);
  useEffect(() => { listLibrary().then(setRecs); }, []);
  return (
    <Sheet title="Share with the team" onClose={onClose}>
      <p class="t-body-small muted">Shared items stay yours: your later edits reach the team automatically.</p>
      {recs && !recs.length && <p class="t-body-medium muted" style={{ padding: '12px 0' }}>Your library is empty. Make a session or exercise first.</p>}
      {recs?.map((r) => {
        const on = !!r.shared?.[sid];
        return (
          <button key={r.id} type="button" class="lib-row" disabled={on} onClick={async () => { await sync.share(sid, r); toast(`Shared “${recordTitle(r)}”`); onClose(); }}>
            <Thumb r={r} w={72} h={56} night={pr.night} style={pr.iconStyle} />
            <span class="body"><span class="title t-title-small" style={{ display: 'block' }}>{recordTitle(r)}</span><KindTag kind={r.kind} /></span>
            {on ? <span class="t-label-medium muted" style={{ marginRight: '8px' }}>Shared</span> : <Icon path={ICON.plus} class="accent" style={{ marginRight: '8px' }} />}
          </button>
        );
      })}
    </Sheet>
  );
}

// ---------------------------------------------------------------- linked devices

export function DevicesScreen({ go }: { go: (h: string) => void }) {
  useSync();
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState('');
  const [confirm, setConfirm] = useState(false);
  const pair = sync.pairs().find((p) => !p.removed && !p.gone) ?? null;
  const create = async () => {
    setBusy(true); setErr('');
    try { await sync.createPair(); } catch (e) { setErr(errText(e)); } finally { setBusy(false); }
  };
  const devices = pair ? sync.linkedDevices(pair) : [];
  return (
    <div class="page">
      <Header title="Your devices" onBack={() => go('#/')} />
      <div class="page-body"><div class="page-inner">
        <div style={{ marginTop: '8px' }}>{pair && <SyncLine />}</div>
        {!pair && <>
          <p class="t-body-medium muted" style={{ marginTop: '8px', maxWidth: '640px' }}>Keep the same library on this computer and your phone (Android app or iPhone browser). Changes go both ways, as you make them, encrypted end to end. If a device is offline, its changes wait and catch up later.</p>
          {err && <p class="notice warn t-body-medium" style={{ marginTop: '12px' }}><Icon path={ICON.alert} size={20} />{err}</p>}
          <div class="row wrap gap-8" style={{ marginTop: '20px' }}>
            <FilledButton id="pair-create" icon={ICON.qr} onClick={() => void create()} disabled={busy}>{busy ? 'Preparing…' : 'Show a code to scan'}</FilledButton>
            <button type="button" class="outline-btn t-label-large" onClick={() => go('#/join')}><Icon path={ICON.scan} size={20} />This device scans or types a PIN</button>
          </div>
        </>}
        {pair && <>
          <h2 class="t-title-medium section-title">Linked to this device</h2>
          {devices.length === 0 && <p class="t-body-medium muted">No other device yet. Scan the code below with your phone.</p>}
          {devices.map((m) => (
            <div key={m.id} class="member-row">
              <span class="avatar"><Icon path={m.device === 'PC' ? ICON.pc : ICON.phone} size={20} /></span>
              <span style={{ flex: 1 }}><span class="t-title-small" style={{ display: 'block' }}>{m.name || 'Device'}</span><span class="t-body-small muted">{m.device ?? 'Device'} · linked {new Date(m.joinedAt).toLocaleDateString()}</span></span>
            </div>
          ))}
          <InvitePanel s={pair} title="Link another device" />
          <div class="row" style={{ marginTop: '20px' }}>
            <span class="t-body-small muted" style={{ flex: 1 }}>Teams you belong to come along to linked devices, so you are the same coach everywhere.</span>
            <TextButton tone="danger" onClick={() => setConfirm(true)}>Unlink this device</TextButton>
          </div>
        </>}
      </div></div>
      {confirm && pair && (
        <Dialog title="Unlink this device?" onClose={() => setConfirm(false)} actions={<>
          <TextButton onClick={() => setConfirm(false)}>Cancel</TextButton>
          <TextButton tone="danger" onClick={async () => { setConfirm(false); try { await sync.leave(pair.sid); } catch (e) { toast(errText(e)); } }}>Unlink</TextButton>
        </>}><p class="t-body-medium muted">This device stops syncing. Everything already here stays here, and the other devices keep their copies.</p></Dialog>
      )}
    </div>
  );
}
