// The Support Future Stars pieces: the Start screen entry, the guide's About card, and the gentle note after an export.
import { useEffect, useState } from 'preact/hooks';
import { Icon, ICON } from './kit';
import { SUPPORT, donateUrl, onSupportNote, stopSupportNotes } from './support';

/** Opens in a new tab, no referrer-bound scripts, nothing loaded from the other site. */
export function SupportLink(p: { url: string; class?: string; children: preact.ComponentChildren; id?: string; onClick?: () => void }) {
  return <a id={p.id} class={p.class} href={p.url} target="_blank" rel="noopener" onClick={p.onClick}>{p.children}</a>;
}

/** A quiet line at the foot of the Start screen. Renders nothing when the donate link is empty. */
export function SupportFoot() {
  const url = donateUrl();
  if (!url) return null;
  return (
    <footer class="start-foot">
      <SupportLink url={url} id="support-link" class="support-link t-label-large"><Icon path={ICON.heart} size={18} />{SUPPORT.title}</SupportLink>
    </footer>
  );
}

/** "About OpenPitchAI" at the bottom of the guide. Renders nothing when the donate link is empty. */
export function AboutCard() {
  const url = donateUrl();
  if (!url) return null;
  return (
    <section class="about-card" id="about-openpitchai" aria-labelledby="about-title">
      <h2 class="t-title-medium" id="about-title">{SUPPORT.aboutTitle}</h2>
      <p class="t-body-large">{SUPPORT.about}</p>
      <SupportLink url={url} id="about-support-link" class="support-link t-label-large"><Icon path={ICON.heart} size={18} />{SUPPORT.aboutLink}</SupportLink>
    </section>
  );
}

/**
 * The gentle note: an inline card at the bottom of the screen, never a modal, never in the way (the page stays usable
 * under it). It leaves by itself after 30 seconds, which counts as "Not now".
 */
export function SupportNote() {
  const [open, setOpen] = useState(false);
  useEffect(() => onSupportNote((o) => setOpen(o)), []);
  useEffect(() => {
    if (!open) return;
    const h = setTimeout(() => setOpen(false), 30000);
    return () => clearTimeout(h);
  }, [open]);
  const url = donateUrl();
  if (!open || !url) return null;
  return (
    <div class="support-note-wrap">
      <aside class="support-note" id="support-note" role="region" aria-label={SUPPORT.title}>
        <Icon path={ICON.heart} size={20} class="support-heart" />
        <p class="t-body-medium">{SUPPORT.note}</p>
        <div class="support-actions">
          <SupportLink url={url} id="support-yes" class="filled-btn t-label-large" onClick={() => setOpen(false)}>{SUPPORT.supportButton}</SupportLink>
          <button type="button" id="support-later" class="text-btn t-label-large" onClick={() => setOpen(false)}>{SUPPORT.notNowButton}</button>
          <button type="button" id="support-never" class="text-btn t-label-medium muted" onClick={() => { stopSupportNotes(); setOpen(false); }}>{SUPPORT.dontShowAgain}</button>
        </div>
      </aside>
    </div>
  );
}
