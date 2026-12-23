// Starts a throwaway relay for the e2e tests (fresh data dir, relaxed rate limits, fast change watcher).
// E2E_PORT / E2E_ADMIN_PORT move it (default 8788 / 8789); PUSH_MODE=poll makes it a poll-mode relay (run on 8790 / 8791).
const PORT = Number(process.env.E2E_PORT || 8788);
const ADMIN_PORT = Number(process.env.E2E_ADMIN_PORT || 8789);
import { mkdtempSync, readFileSync, readdirSync } from 'node:fs';
import { createServer as httpServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { createServer } = require('../../relay/src/server');
const { loadConfig } = require('../../relay/src/config');
const cfg = loadConfig({
  DATA_DIR: mkdtempSync(join(tmpdir(), 'opa-e2e-')), PORT: String(PORT), PUSH_MODE: process.env.PUSH_MODE || 'live', POLL_MS: process.env.POLL_MS || '4000', TRUST_PROXY: '0', WATCH_MS: '150',
  WEB_ORIGINS: 'http://localhost:4173,http://127.0.0.1:4173',
  RATE_CREATE_PER_HOUR: '10000', RATE_JOIN_PER_HOUR: '10000', RATE_PIN_CLAIM: '10000', RATE_ANY_PER_MIN: '100000', RATE_WRITES_PER_HOUR: '100000', RATE_STREAMS_PER_IP: '1000',
});
const { server } = createServer(cfg);
server.listen(PORT, '127.0.0.1', () => console.log(`e2e relay (${cfg.pushMode}) on http://127.0.0.1:${PORT}`));

// Test-only window into what the relay stores (never part of the relay itself): GET /space/<sid> answers the
// space record and every stored envelope, so a test can prove which key an item was sealed with.
httpServer((req, res) => {
  const m = /^\/space\/([A-Za-z0-9_-]{22})$/.exec(req.url || '');
  try {
    if (!m) throw new Error('not found');
    const dir = join(cfg.dataDir, 'spaces', m[1]);
    const space = JSON.parse(readFileSync(join(dir, 'space.json'), 'utf8'));
    const envelopes = {};
    for (const f of readdirSync(join(dir, 'items'))) {
      const id = f.replace(/\.json$/, '');
      const meta = space.items[id];
      if (meta && !meta.deleted) envelopes[id] = { id, type: meta.type, author: meta.author, epoch: meta.epoch, updatedAt: meta.updatedAt, ...JSON.parse(readFileSync(join(dir, 'items', f), 'utf8')) };
    }
    res.writeHead(200, { 'content-type': 'application/json' }).end(JSON.stringify({ epoch: space.epoch, envelopes }));
  } catch { res.writeHead(404).end(); }
}).listen(ADMIN_PORT, '127.0.0.1');
