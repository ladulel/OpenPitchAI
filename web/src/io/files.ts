// Import and export: .openpitchai files, PNG images (no watermark), session storyboard and print packet.
import type { Exercise, OpenPitchFile, Session } from '../model/types';
import { exerciseTitle, sessionTitle, EQUIPMENT_LABEL } from '../model/types';
import { decode, encodeFile, fileOf, sanitizeExercise, sanitizeSession, validate, toG } from '../model/codec';
import { saveRecord, stripSync, type LibraryRecord } from '../store/library';
import { newId } from '../model/ids';
import { renderPng } from '../ui/art';
import type { PlayerIconStyle } from '../render/art';
import { offerSupportNote } from '../ui/support';

export const MIME = 'application/vnd.openpitchai+json';

export const safeName = (title: string) =>
  title.trim().replace(/[^A-Za-z0-9_-]+/g, '_').replace(/^_+|_+$/g, '').slice(0, 48) || 'openpitchai';

/** Shares through the system sheet where files can be shared (iOS, Android, some desktops); else downloads. */
export async function deliver(blob: Blob, filename: string, title: string): Promise<'shared' | 'downloaded' | 'cancelled'> {
  const file = new File([blob], filename, { type: blob.type });
  const nav = navigator as Navigator & { canShare?: (d: ShareData) => boolean };
  const touch = matchMedia('(pointer: coarse)').matches;
  if (touch && nav.share && nav.canShare?.({ files: [file] })) {
    try { await nav.share({ files: [file], title }); offerSupportNote(); return 'shared'; }
    catch (e) { if ((e as Error).name === 'AbortError') return 'cancelled'; /* fall through to download */ }
  }
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url; a.download = filename; a.rel = 'noopener';
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 30000);
  offerSupportNote();
  return 'downloaded';
}

/** Files on disk carry no sync fields, so today's Android app (strict decoder) opens them. */
export function fileText(kind: 'session' | 'exercise', data: Session | Exercise) {
  const clean = stripSync(data);
  return encodeFile(kind === 'session' ? fileOf.session(clean as Session) : fileOf.exercise(clean as Exercise), true);
}

export function exportFile(kind: 'session' | 'exercise', data: Session | Exercise) {
  const title = kind === 'session' ? sessionTitle(data as Session) : exerciseTitle(data as Exercise);
  return deliver(new Blob([fileText(kind, data)], { type: MIME }), `${safeName(title)}.openpitchai`, title);
}

const canvasBlob = (cv: HTMLCanvasElement) => new Promise<Blob>((res, rej) => cv.toBlob((b) => (b ? res(b) : rej(new Error('PNG failed'))), 'image/png'));

export async function exportExercisePng(ex: Exercise, style: PlayerIconStyle) {
  return deliver(await canvasBlob(renderPng(ex.graphic, 1600, style)), `${safeName(exerciseTitle(ex))}.png`, exerciseTitle(ex));
}

export function packingSummary(s: Session) {
  const counts = new Map<string, number>();
  for (const e of s.exercises) for (const q of e.graphic.equipment ?? []) counts.set(q.type, (counts.get(q.type) ?? 0) + 1);
  return [...counts.entries()].map(([t, n]) => `${n} ${EQUIPMENT_LABEL[t as keyof typeof EQUIPMENT_LABEL].toLowerCase()}`).join('  ');
}

/** One tall Daylight image: title, meta, gear, then every exercise (exportStoryboardPng). */
export async function exportStoryboard(s: Session, style: PlayerIconStyle) {
  const w = 1080;
  const pngs = s.exercises.map((e) => renderPng(e.graphic, w - 96, style));
  const height = 300 + pngs.reduce((a, p) => a + p.height + 150, 0);
  const cv = document.createElement('canvas');
  cv.width = w; cv.height = Math.max(400, height);
  const c = cv.getContext('2d')!;
  c.fillStyle = '#F8FAFC'; c.fillRect(0, 0, w, cv.height);
  const font = (wt: number, px: number) => `${wt} ${px}px "Inter Variable", Inter, system-ui, sans-serif`;
  c.fillStyle = '#0F172A'; c.font = font(800, 64); c.fillText(sessionTitle(s), 48, 110, w - 96);
  c.fillStyle = '#475569'; c.font = font(400, 36);
  const meta = [s.ageGroup, s.targetDurationMinutes ? `${s.targetDurationMinutes} min` : undefined, s.date].filter(Boolean).join('  |  ');
  if (meta) c.fillText(meta, 48, 170, w - 96);
  const gear = packingSummary(s);
  if (gear) c.fillText(`Gear: ${gear}`.slice(0, 60), 48, 230, w - 96);
  let y = 300;
  s.exercises.forEach((e, i) => {
    c.fillStyle = '#0F172A'; c.font = font(700, 44);
    c.fillText(`${i + 1}. ${exerciseTitle(e)}${e.durationMinutes ? `  (${e.durationMinutes} min)` : ''}`, 48, y + 44, w - 96);
    c.drawImage(pngs[i], 48, y + 72);
    y += pngs[i].height + 150;
  });
  return deliver(await canvasBlob(cv), `${safeName(sessionTitle(s))}.png`, sessionTitle(s));
}

/** Print packet (the PDF packet on Android): one page per exercise; the browser's print dialog saves it as PDF. */
export function printSession(s: Session, style: PlayerIconStyle) {
  const root = document.getElementById('print-root')!;
  root.innerHTML = '';
  const esc = (t: string) => t.replace(/[&<>"]/g, (ch) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[ch]!));
  const pages = s.exercises.length ? s.exercises : [null];
  pages.forEach((e, i) => {
    const page = document.createElement('section');
    page.className = 'print-page';
    let html = `<h1>${esc(i === 0 ? sessionTitle(s) : `${sessionTitle(s)} (cont.)`)}</h1>`;
    if (i === 0) {
      const meta = [s.date, s.ageGroup, s.playerCount ? `${s.playerCount} players` : '', s.targetDurationMinutes ? `${s.targetDurationMinutes} min` : '', ...(s.topicTags ?? [])].filter(Boolean).join(' · ');
      if (meta) html += `<p class="meta">${esc(meta)}</p>`;
      const gear = packingSummary(s);
      if (gear) html += `<p class="meta">Gear: ${esc(gear)}</p>`;
    }
    if (!e) html += '<p>No exercises yet.</p>';
    else {
      html += `<h2>${i + 1}. ${esc(exerciseTitle(e))}${e.durationMinutes ? ` · ${e.durationMinutes} min` : ''}</h2>`;
      html += `<img alt="" src="${renderPng(e.graphic, 1400, style).toDataURL('image/png')}">`;
      const facts = [e.sets ? `${e.sets} sets` : '', e.repsOrInterval ?? '', e.fieldDimensions ?? ''].filter(Boolean).join(' · ');
      if (facts) html += `<p class="meta">${esc(facts)}</p>`;
      if (e.setupNotes) html += `<p><b>Set-up.</b> ${esc(e.setupNotes)}</p>`;
      if (e.rulesAndScoring) html += `<p><b>Rules.</b> ${esc(e.rulesAndScoring)}</p>`;
      if (e.coachingPoints?.length) html += `<ul>${e.coachingPoints.map((c) => `<li>${esc(c)}</li>`).join('')}</ul>`;
    }
    page.innerHTML = html;
    root.appendChild(page);
  });
  const done = () => { root.innerHTML = ''; window.removeEventListener('afterprint', done); offerSupportNote(); };
  window.addEventListener('afterprint', done);
  // Let the images decode before the print snapshot.
  setTimeout(() => window.print(), 120);
}

// ---- import ----

export interface ImportResult { opened?: LibraryRecord; count: number; errors: string[] }

/** Reads one or more .openpitchai files into the library. Ids that already exist get fresh ids, so nothing is overwritten. */
export async function importFiles(files: File[], existing: (id: string) => Promise<unknown>): Promise<ImportResult> {
  const out: ImportResult = { count: 0, errors: [] };
  for (const f of files) {
    if (f.size > 5 * 1024 * 1024) { out.errors.push(`${f.name}: larger than 5 MB`); continue; }
    let file: OpenPitchFile;
    try { file = decode(await f.text()); } catch (e) { out.errors.push(`${f.name}: not a valid OpenPitchAI file (${(e as Error).message})`); continue; }
    const problems = validate(file);
    if (problems.length) { out.errors.push(`${f.name}: ${problems[0]}`); continue; }
    const fresh = async <T extends { id: string }>(x: T, prefix: string): Promise<T> => ((await existing(x.id)) ? { ...x, id: newId(prefix) } : x);
    if (file.kind === 'exercise' && file.exercise) {
      out.opened = await saveRecord('exercise', await fresh(sanitizeExercise(file.exercise), 'ex'));
      out.count++;
    } else if (file.kind === 'session' && file.session) {
      out.opened = await saveRecord('session', await fresh(sanitizeSession(file.session), 's'));
      out.count++;
    } else if (file.pack) {
      for (const e of file.pack.exercises) { await saveRecord('exercise', await fresh(sanitizeExercise(e), 'ex')); out.count++; }
      out.opened = undefined;
    }
  }
  return out;
}

export const graphicIsEmpty = (e: Exercise) => {
  const g = toG(e.graphic);
  return !g.players.length && !g.equipment.length && !g.lines.length && !g.zones.length && !g.labels.length;
};
