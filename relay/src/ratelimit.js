'use strict';

/** In-memory token buckets keyed by (rule, key). `n` tokens refill evenly over `perMs`. */
class RateLimiter {
  constructor() {
    this.buckets = new Map();
    this.paused = new Map(); // rule -> until (ms)
  }

  /** Returns 0 when allowed (and spends `cost`), else the milliseconds to wait. */
  take(ruleName, rule, key, cost = 1, now = Date.now()) {
    const until = this.paused.get(ruleName) || 0;
    if (until > now) return until - now;
    const k = `${ruleName}|${key}`;
    let b = this.buckets.get(k);
    if (!b) { b = { tokens: rule.n, at: now }; this.buckets.set(k, b); }
    const refill = ((now - b.at) / rule.perMs) * rule.n;
    b.tokens = Math.min(rule.n, b.tokens + refill);
    b.at = now;
    if (b.tokens >= cost) { b.tokens -= cost; return 0; }
    return Math.ceil(((cost - b.tokens) / rule.n) * rule.perMs);
  }

  /** Global failure counter: past the limit the whole rule pauses for rule.pauseMs. */
  fail(ruleName, rule, now = Date.now()) {
    if (this.take(`${ruleName}:fail`, rule, '*', 1, now) > 0) this.paused.set(ruleName, now + rule.pauseMs);
  }

  sweep(now = Date.now()) {
    for (const [k, b] of this.buckets) if (now - b.at > 2 * 3600 * 1000) this.buckets.delete(k);
    for (const [k, until] of this.paused) if (until < now) this.paused.delete(k);
  }
}

module.exports = { RateLimiter };
