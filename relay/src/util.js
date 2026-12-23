'use strict';
const crypto = require('crypto');

const B64U = /^[A-Za-z0-9_-]*$/;

function b64uDecode(s) {
  if (typeof s !== 'string' || !B64U.test(s)) return null;
  try { return Buffer.from(s, 'base64url'); } catch { return null; }
}

/** True when s is unpadded base64url of exactly `bytes` bytes (or at most `max` bytes). */
function isB64u(s, bytes, max) {
  const b = b64uDecode(s);
  if (!b) return false;
  if (bytes !== undefined && b.length !== bytes) return false;
  if (max !== undefined && b.length > max) return false;
  return b64u(b) === s; // canonical, no padding, no stray bits
}

const b64u = (buf) => Buffer.from(buf).toString('base64url');
const sha256hex = (buf) => crypto.createHash('sha256').update(buf).digest('hex');
const randomId = (bytes = 16) => b64u(crypto.randomBytes(bytes));
const isHex64 = (s) => typeof s === 'string' && /^[0-9a-f]{64}$/.test(s);
const isId = (s) => isB64u(s, 16);
const ITEM_ID = /^[A-Za-z0-9_-]{4,64}$/;
const isItemId = (s) => typeof s === 'string' && ITEM_ID.test(s);
const ISO = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/;
const isIso = (s) => typeof s === 'string' && ISO.test(s) && !Number.isNaN(Date.parse(s));
const nowIso = (ms = Date.now()) => new Date(ms).toISOString();

/** Constant-time comparison of two hex digests. */
function hexEq(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || a.length !== b.length) return false;
  return crypto.timingSafeEqual(Buffer.from(a, 'utf8'), Buffer.from(b, 'utf8'));
}

/** Hash of a b64u secret (token or invite) as the relay stores it. */
function secretHash(b64uSecret) {
  const b = b64uDecode(b64uSecret);
  return b ? sha256hex(b) : null;
}

class HttpError extends Error {
  constructor(status, code, message, extra) {
    super(message || code);
    this.status = status;
    this.code = code;
    this.extra = extra;
  }
}

module.exports = { b64u, b64uDecode, isB64u, sha256hex, randomId, isHex64, isId, isItemId, isIso, nowIso, hexEq, secretHash, HttpError };
