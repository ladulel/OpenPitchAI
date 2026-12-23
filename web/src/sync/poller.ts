// Short polling for relays in poll mode (docs/SYNC_PROTOCOL.md 9.6). One request every few seconds, never held open.
// The schedule is plain functions so it can be tested without a browser.

export const FAST_MS = 1750;             // while a join or approve screen is open and waiting
export const IDLE_AFTER_MS = 60_000;     // no interaction for this long: slow down
export const IDLE_POLL_MS = 15_000;
export const HIDDEN_POLL_MS = 60_000;    // tab in the background
export const ERROR_BACKOFF_MS = [2000, 4000, 8000, 16000, 32000, 60000];
export const FAST_WINDOW_MS = 5 * 60_000; // the approval window; a fast hold never outlives it by default
export const MIN_GAP_MS = 400;           // two polls are never closer than this, whoever asks
export const MIN_GAP_AFTER_ERROR_MS = 1500;

export interface PollContext {
  pollMs: number;      // the relay's advertised interval
  hidden: boolean;     // tab not visible
  idleForMs: number;   // time since the last interaction
  fast: boolean;       // a join/approve screen is waiting
  errors: number;      // consecutive failures
}

/** Jitter of +/-10 % (+/-20 % for error backoff) so clients do not poll in step. */
export const jitter = (ms: number, spread = 0.1, rand: () => number = Math.random) => Math.round(ms * (1 - spread + rand() * 2 * spread));

export function errorDelay(errors: number, rand: () => number = Math.random) {
  const base = ERROR_BACKOFF_MS[Math.min(Math.max(errors, 1) - 1, ERROR_BACKOFF_MS.length - 1)];
  return jitter(base, 0.2, rand);
}

/** The wait before the next poll. */
export function nextDelay(c: PollContext, rand: () => number = Math.random): number {
  if (c.errors > 0) return errorDelay(c.errors, rand);
  if (c.hidden) return jitter(Math.max(HIDDEN_POLL_MS, c.pollMs), 0.1, rand);
  if (c.fast) return jitter(FAST_MS, 0.1, rand);
  if (c.idleForMs >= IDLE_AFTER_MS) return jitter(Math.max(IDLE_POLL_MS, c.pollMs), 0.1, rand);
  return jitter(c.pollMs, 0.1, rand);
}

export interface PollLoopOptions {
  /** One request. Throws on failure. */
  pollOnce(): Promise<void>;
  pollMs(): number;
  hidden(): boolean;
  fast(): boolean;
  /** Called after each request: ok true/false, so the UI can show "connecting" while the relay is unreachable. */
  onResult?(ok: boolean, errors: number): void;
  now?(): number;
  rand?(): number;
}

export class PollLoop {
  private timer: ReturnType<typeof setTimeout> | null = null;
  private running = false;
  private inflight = false;
  private again = false;
  private errors = 0;
  private lastStart = 0;
  private lastActivity: number;
  private now: () => number;
  private rand: () => number;

  constructor(private o: PollLoopOptions) {
    this.now = o.now ?? Date.now;
    this.rand = o.rand ?? Math.random;
    this.lastActivity = this.now();
  }

  get failures() { return this.errors; }
  get isRunning() { return this.running; }

  start() {
    if (this.running) return;
    this.running = true;
    this.schedule(0);
  }

  stop() {
    this.running = false;
    this.again = false;
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }

  /** Poll as soon as allowed: focus, a local edit, a join, approve or share, a changed subscription. */
  nudge() {
    if (!this.running) return;
    if (this.inflight) { this.again = true; return; }
    this.schedule(0);
  }

  /** The user did something. After an idle spell this brings the next poll forward. */
  activity() {
    const wasIdle = this.now() - this.lastActivity >= IDLE_AFTER_MS;
    this.lastActivity = this.now();
    if (wasIdle) this.nudge();
  }

  /** Delay the next poll will use if scheduled now (for tests and the UI). */
  currentDelay() {
    return nextDelay({ pollMs: this.o.pollMs(), hidden: this.o.hidden(), idleForMs: this.now() - this.lastActivity, fast: this.o.fast(), errors: this.errors }, this.rand);
  }

  private schedule(delay: number) {
    if (!this.running) return;
    if (this.timer) clearTimeout(this.timer);
    const gap = this.errors > 0 ? MIN_GAP_AFTER_ERROR_MS : MIN_GAP_MS;
    const wait = Math.max(delay, this.lastStart + gap - this.now(), 0);
    this.timer = setTimeout(() => { this.timer = null; void this.run(); }, wait);
  }

  private async run() {
    if (!this.running) return;
    if (this.inflight) { this.again = true; return; }
    this.inflight = true;
    this.lastStart = this.now();
    let ok = true;
    try { await this.o.pollOnce(); this.errors = 0; }
    catch { ok = false; this.errors++; }
    finally { this.inflight = false; }
    if (!this.running) return;
    this.o.onResult?.(ok, this.errors);
    if (this.again) { this.again = false; this.schedule(0); return; }
    this.schedule(this.currentDelay());
  }
}
