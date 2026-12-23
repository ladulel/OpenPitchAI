# OpenPitchAI sync relay

A small Node.js server that passes **end-to-end encrypted** items between a coach's devices (phone and PC) and
between the coaches of a team. It stores ciphertext only and never holds a key. The protocol is
[`docs/SYNC_PROTOCOL.md`](../docs/SYNC_PROTOCOL.md) (v1, final).

- No database and no native modules: a directory per space, atomic file writes and lock files, so it runs on shared
  cPanel hosting (Phusion Passenger), including several Passenger processes over one data folder.
- One dependency: [`ws`](https://github.com/websockets/ws).
- Live updates by WebSocket, Server-Sent Events or long-poll; clients pick whichever the host lets through. On a host that
  only allows a few concurrent connections (InterServer shared hosting), `PUSH_MODE=poll` holds no connection at all: the
  relay advertises it at `GET /v1/config` and clients ask for news every few seconds with short requests.
- No accounts, cookies, analytics or logs of content. Request logs are the host's access logs only.

## Run locally

```
npm install
npm start                      # http://localhost:8787, data in ~/openpitchai-data
```

The web app (`web/`, `npm run dev`) finds a relay on `localhost:8787` automatically.

## Scripts

| Command | What |
|---|---|
| `npm test` | API, transport and push-mode tests (`node --test`): 31 tests, in-process relay on a temp folder. |
| `npm run load:poll` | Poll-mode scenario: 50 clients ask every 4 s for 60 s (`CLIENTS`, `POLL_MS`, `DURATION_S`); reports request and delivery latency. |
| `npm run load` | Load sanity test: 20 teams x 5 coaches on WebSocket, 1000 concurrent 8 KB writes; checks every push arrives and p95 latency < 3 s. `TEAMS`, `MEMBERS`, `WRITES`, `ITEM_BYTES` env vars scale it. |
| `npm run check -- <relay-url> <web-origin>` | After deploying: health, CORS, the advertised push mode, and either which live transports get through the host's proxy or (poll mode) median and p95 latency of 20 sequential and 10 parallel polls (creates and removes one empty test space). |
| `npm run zip` | `release/openpitchai-relay.zip` for cPanel upload (no `node_modules`). |

Measured on a Windows 10 laptop (slower file system than the Linux host): 226 writes/s, 4000/4000 pushes delivered,
push latency p50 385 ms / p95 641 ms under that load.

## Configuration (environment variables)

| Variable | Default | Meaning |
|---|---|---|
| `WEB_ORIGINS` | localhost dev origins | Comma-separated web origins allowed by CORS and the WebSocket Origin check. Production: `https://pitch.futurestarsjuba.org`. Native apps send no Origin and are allowed. |
| `DATA_DIR` | `~/openpitchai-data` | Data folder. Must be outside any public web folder. |
| `PUSH_MODE` | `live` | `live`: WebSocket, SSE and long-poll as before. `poll`: nothing is ever held open; WebSocket upgrades get `501`, SSE answers once and closes, long-poll and the PIN answer ignore `wait`. Advertised at `GET /v1/config` and in `/healthz`. Set `poll` on hosts that limit concurrent connections (InterServer). |
| `POLL_MS` | `4000` | How often clients should ask in poll mode (1000 to 60000). |
| `TRUST_PROXY` | `1` | Use `X-Forwarded-For` for rate limits (behind the host's proxy). `0` when exposed directly. |
| `BASE_PATH` | empty | Path prefix if mounted under a path, e.g. `/relay`. |
| `PORT` | `8787` | Local port (Passenger ignores it). |
| `LIMIT_ITEM_BYTES` | 524288 | Max sealed item size. |
| `LIMIT_ITEMS_PER_SPACE` / `LIMIT_BYTES_PER_SPACE` | 2000 / 32 MB | Per team or device group. |
| `LIMIT_TEAM_MEMBERS` / `LIMIT_PAIR_DEVICES` | 50 / 8 | |
| `LIMIT_SPACES` | 5000 | Whole relay. |
| `RATE_*` | see `src/config.js`; `RATE_ANY_PER_MIN` defaults to 240 (live) or 1200 (poll) | Per-IP and per-member rate limits (create, join, PIN claims, writes, streams). |
| `RETAIN_TOMBSTONE_DAYS` / `RETAIN_IDLE_DAYS` | 90 / 400 | Retention of deletion markers and of untouched spaces. |

## Layout

```
app.js            startup file for Passenger / npm start
src/config.js     settings from the environment
src/server.js     HTTP routes, WebSocket, SSE, long-poll, CORS
src/relay.js      the protocol: spaces, members, items, last-write-wins, rotation, PINs
src/store.js      file store: atomic writes, lock files, caches
src/ratelimit.js  token buckets
src/util.js       ids, hashing, errors
test/             node:test suites
scripts/          load test, transport check, zip
```

## Durability

Every change is written as a new file and renamed into place while holding the space's lock file, so a crash never
leaves a half-written file and a reader never sees an index entry without its item. The process keeps a stat-checked
cache of each space and a 32 MB cache of recent items (so one write fanned out to many subscribers reads the file
once); another Passenger process's writes are detected by file mtime, size and inode.

Deploying on InterServer: [`docs/DEPLOY_INTERSERVER.md`](../docs/DEPLOY_INTERSERVER.md).
