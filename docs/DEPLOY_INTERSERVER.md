# Deploying OpenPitchAI web + sync on InterServer (cPanel)

Two subdomains, both changeable:

| What | Subdomain | Kind | Bundle |
|---|---|---|---|
| Web app (static files) | `pitch.futurestarsjuba.org` | plain files in the subdomain's document root | `web/release/openpitchai-web.zip` |
| Sync relay (Node.js) | `sync.futurestarsjuba.org` | cPanel **Setup Node.js App** (LiteSpeed `lsnode` under CloudLinux; Passenger on other cPanel hosts) | `relay/release/openpitchai-relay.zip` |

The relay stores **ciphertext only**: it cannot read sessions, exercises, names or team names. No accounts, no
e-mail, no analytics, nothing loaded from other sites. You never need to give anyone (including this project) a
password: every step below is done by you in your own cPanel.

Build the two zips on your computer first (section 6), or use the ones already in `web/release/` and `relay/release/`.

---

## 1. Before you start: one support ticket

The site has a bot-check page in front of it. A bot check works for people in a browser, but the app talks to the
relay from code (fetch, WebSocket, a live event stream) and **cannot solve a challenge page**; if the relay sits
behind it, sync silently fails. Also, live sync uses WebSockets and a streaming response, which some proxy setups
buffer or block. Send this ticket (copy and paste, fill in the account name):

> Subject: Node.js app on a subdomain: please exempt it from the bot check and allow WebSockets
>
> Hello InterServer support,
>
> On my cPanel account (`<your cPanel user name>`), I am setting up two subdomains:
>
> 1. `pitch.futurestarsjuba.org`: a static website (HTML/JS files).
> 2. `sync.futurestarsjuba.org`: a Node.js application through "Setup Node.js App" (Passenger). It is an API used
>    by our web app and Android app, not by people in a browser.
>
> Could you please:
>
> a) **Exclude `sync.futurestarsjuba.org` from the bot-protection / JavaScript challenge page** (and from any
>    captcha or "browser check") for all paths. Requests come from our app's code (fetch, WebSocket, EventSource),
>    which cannot pass a challenge page. Please keep normal DDoS/rate protection.
> b) Confirm that **WebSocket upgrades** are passed through to the Node.js app on `sync.futurestarsjuba.org`
>    (path `/v1/ws`), and that responses with `Content-Type: text/event-stream` are **not buffered or compressed**
>    (path `/v1/sse`). If WebSockets are not possible on my plan, please tell me; the app falls back to other
>    methods, it would just be slightly slower.
> c) Confirm which **Node.js versions** I can choose in "Setup Node.js App" (I need 18 or newer, 20 or 22 preferred).
> d) Make sure **AutoSSL** covers both subdomains.
> e) For `pitch.futurestarsjuba.org`, the bot check may stay for the first page view, but please allow the files
>    `/sw.js`, `/config.js`, `/manifest.webmanifest` and `/assets/*` to load without a challenge, because the
>    installed app (PWA) fetches them in the background.
>
> Thank you!

You can do sections 2 and 3 while waiting for the answer.

---

## 2. Create the two subdomains

cPanel > **Domains** (or **Subdomains**) > Create:

1. `pitch.futurestarsjuba.org`, document root e.g. `/home/<user>/pitch.futurestarsjuba.org`.
2. `sync.futurestarsjuba.org`, document root e.g. `/home/<user>/sync.futurestarsjuba.org` (Passenger uses it; you
   do not put files there yourself).

cPanel > **SSL/TLS Status** > *Run AutoSSL* so both have HTTPS. Both apps need HTTPS: browsers only allow the
camera (QR scanning), service workers and secure WebSockets on HTTPS pages.

## 3. Install the relay (sync.futurestarsjuba.org)

1. cPanel > **File Manager**: create the folder `/home/<user>/openpitchai-relay` (outside `public_html` and outside
   any document root). Upload `openpitchai-relay.zip` into it and **Extract**. You should now see `app.js`,
   `package.json`, `src/`, `scripts/` directly in that folder.
2. Create the data folder `/home/<user>/openpitchai-data` (also outside any document root). The relay keeps the
   encrypted libraries there. Back this folder up with your normal cPanel backups.
3. cPanel > **Setup Node.js App** > **Create Application**:
   - Node.js version: the newest offered (18 or newer; 20 or 22 preferred).
   - Application mode: `Production`.
   - Application root: `openpitchai-relay`.
   - Application URL: `sync.futurestarsjuba.org` with the path field left **empty**.
   - Application startup file: `app.js`.
   - Environment variables (*Add Variable* for each):

     | Name | Value |
     |---|---|
     | `WEB_ORIGINS` | `https://pitch.futurestarsjuba.org` |
     | `DATA_DIR` | `/home/<user>/openpitchai-data` |
     | `TRUST_PROXY` | `1` |
     | `PUSH_MODE` | `poll` |

     **`PUSH_MODE=poll` is required on this host (InterServer shared hosting, LiteSpeed/CloudLinux).** It only lets a
     few connections or entry processes reach the Node app at a time. A live connection (WebSocket, event stream or
     long-poll) holds one of them for as long as it is open, so a handful of connected coaches left every other request,
     even `/healthz`, waiting 20 to 60 seconds, and the clients' retries made it worse. In poll mode the relay never
     holds a connection: it tells the apps (`GET /v1/config`) to ask "anything new?" every 4 seconds with a short
     request, and every request is answered at once. Changes reach the other coaches within about 4 seconds, and a PIN
     join or approval within about 2 seconds, while the join screen is open. Leave `PUSH_MODE` unset (live push) only on
     a host that can hold connections (a VPS, for example). Optional: `POLL_MS` (default `4000`, between 1000 and 60000)
     sets how often apps ask; raise it to 6000 if the host is still busy.

     (`BASE_PATH` only if you put the relay under a path instead of its own subdomain, e.g. `/relay`.)
   - **Create**.
4. On the app's page, click **Run NPM Install** (installs the one dependency, `ws`). Then **Restart**.
5. Open `https://sync.futurestarsjuba.org/healthz` in a browser. You should see `{"ok":true,"version":"1.1.0","push":"poll","pollMs":4000,…}`. (Version `1.0.0` or no `push` means the old
   code is still running: upload the new zip, **Run NPM Install**, **Restart**.) `https://sync.futurestarsjuba.org/v1/config`
   should answer `{"push":"poll","pollMs":4000,…}` at once.
   If you see the bot-check page instead, the ticket's point (a) is not done yet.

## 4. Install the web app (pitch.futurestarsjuba.org)

1. File Manager > the document root of `pitch.futurestarsjuba.org`. Upload `openpitchai-web.zip` and **Extract**
   there, so `index.html`, `.htaccess`, `favicon.ico`, `sw.js`, `config.js`, `assets/`, `icons/`, `join/` sit directly in the
   document root. (Show hidden files to see `.htaccess`.)
2. Only if the relay is **not** at `https://sync.<same domain>`: edit `config.js` and set
   `relayUrl: 'https://your-relay-host'`. No rebuild is needed.
3. Open `https://pitch.futurestarsjuba.org`. The start screen appears. Make an exercise, reload: it is still there.

### 4a. Let invite links open the Android app (`/.well-known/assetlinks.json`)

Team invites and device links look like `https://pitch.futurestarsjuba.org/join#…`. The Android app claims these
links (an Android App Link). Android only hands a link to the app after it has checked a small file on the web
host. That file names the app and the fingerprint of the key that signs the APK.

**Until the file is in place, nothing breaks.** Android opens the link in the phone's browser, and the web app's join
page joins the team there. In the Android app, **Teams → Join → Link** also accepts a pasted link, and **Scan**
reads the QR code. Checked on the emulator: an unverified link opened in Chrome, not in the app, and the web join
page joined the team in a phone-sized browser (`docs/screenshots/139_join_link_fallback_web_join_page.png`).

Do this once you have the release signing key (docs/RELEASE.md, steps 1 and 5):

1. **Get the fingerprint.** Either way works:
   - From the release APK: `apksigner verify --print-certs OpenPitchAI-<version>.apk` prints
     `Signer #1 certificate SHA-256 digest: <64 hex characters>`.
   - From the keystore: `keytool -list -v -keystore openpitchai-release.jks -alias openpitchai` prints
     `SHA256: AA:BB:…`, already in the right format.

   The file needs the **uppercase, colon-separated** form (32 pairs). To convert the apksigner digest:

   ```
   # PowerShell
   $h = '<64 hex characters>'; ($h.ToUpper() -split '(..)' -ne '') -join ':'
   # Linux / macOS
   echo <64 hex characters> | tr a-f A-F | sed 's/../&:/g; s/:$//'
   ```

   It is the same fingerprint that **About → Is this the real app?** shows (there in lowercase groups of 8) and
   that you publish on the download page.
2. **Make the file.** Copy `docs/assetlinks.json.example` to a file named `assetlinks.json` and replace the
   placeholder with the fingerprint. Keep the brackets and quotes. Don't add the debug key's fingerprint to the
   live file.
3. **Upload it.** In File Manager, open the document root of `pitch.futurestarsjuba.org` (where `index.html` is).
   Create a folder `.well-known` (with the dot; turn on "Show hidden files"). Upload `assetlinks.json` into it.
   - If `.well-known` already exists (AutoSSL uses it), just add the file next to what is there.
   - Updating the web app later (section 7) does not touch this folder.
   - If you changed `openpitchai.webAppUrl` in `gradle.properties`, the file goes on that host instead. The app
     only claims links on the host it was built with.
4. **Check it.** Open `https://pitch.futurestarsjuba.org/.well-known/assetlinks.json` in a browser. You should see
   the JSON, not the OpenPitchAI start screen. Three things matter:
   - The address must not redirect.
   - It must be served as `application/json`. Apache does this for `.json` by default.
   - The `.htaccess` rewrite only applies to files that don't exist.

   Google's checker should list the statement:
   `https://digitalassetlinks.googleapis.com/v1/statements:list?source.web.site=https://pitch.futurestarsjuba.org&relation=delegate_permission/common.handle_all_urls`
5. **On a phone**, install the release APK, signed with the same key. Android re-checks the link at install time
   and from time to time after that. With a USB cable and adb you can force the check and read the result:

   ```
   adb shell pm verify-app-links --re-verify com.openpitchai.app
   adb shell pm get-app-links com.openpitchai.app      # expect: pitch.futurestarsjuba.org: verified
   ```

   Tapping an invite link in a chat app should now open OpenPitchAI directly.
   Phones that installed the app before the file existed pick it up at their next re-check. To claim the link at
   once on a phone, open Settings → Apps → OpenPitchAI → Open by default → Add link.

## 5. Check that sync works end to end

From any computer with Node.js 18+ (your own PC is fine), in the unzipped relay folder:

```
node scripts/check-transport.js https://sync.futurestarsjuba.org https://pitch.futurestarsjuba.org
```

It first reads the relay's advertised mode (`/v1/config`), then creates one throwaway, empty test space (random bytes,
nothing personal) and removes it at the end. **On this host (`PUSH_MODE=poll`)** it does not try WebSocket, event stream
or long-poll; it times 20 one-after-another polls and a burst of 10 at once and reports the median and p95 latency.
Expected:

```
  ok    health (… ms, version 1.1.0)
  ok    CORS preflight
  ok    advertised push mode (poll, poll every 4000 ms, relay 1.1.0)
  ok    create test space
  ok    20 sequential polls (median … ms, p95 … ms, max … ms)
  ok    burst of 10 parallel polls (median … ms, p95 … ms, max … ms)
  ok    poll sees a new item
  ok    remove test space
Poll mode works: short polls answer quickly and no connection is held open.
```

Healthy is a p95 of well under a second (it passes up to 3 s). If the burst is slow (many seconds) the host is still
starving the app: tell support, and raise `POLL_MS`.

**On a host that can hold connections (`PUSH_MODE` unset)** it tries all three live methods. Expected:

```
  ok    health
  ok    CORS preflight
  ok    create test space
  ok    WebSocket (live push in … ms)
  ok    Server-Sent Events (ready after … ms, push in … ms)
  ok    long-poll (woke after … ms)
  ok    remove test space
Live sync works via: WebSocket, Server-Sent Events, long-poll
```

- `WebSocket` FAIL only: fine, the app uses the event stream. Ask support about point (b) if you want the fastest path.
- `Server-Sent Events` FAIL with "buffers the stream": the proxy buffers; the app falls back to long-poll (works,
  a little slower). Ask support to disable buffering for `/v1/sse`.
- `health` FAIL or HTML in the output: the bot check is still in front of the relay (ticket point a), or the app is
  not started (Setup Node.js App > Restart, then look at the app's log file `stderr.log` in the application root).
- `CORS` FAIL: `WEB_ORIGINS` does not exactly match the web address (scheme, no trailing slash).

Then the real test, two browsers (or a computer and a phone):

1. Computer: Start screen > **Create team**, name it, your name > the QR code appears.
2. Phone: scan the QR with the camera (or open the link) > name > **Join team**. Or on the phone: Join team >
   Enter PIN, using **Show a PIN** on the computer. The computer then shows the phone's name and a 4-digit
   safety code; check the phone shows the same code and press **Approve** (or **Deny**).
3. Computer: Team > **Share from my library**. The phone shows it within a second or two on live push, or within about
   4 seconds with `PUSH_MODE=poll` (the team screen then says "Up to date · polling").

## 6. Building the zips yourself

On a computer with Node.js 20+:

```
cd web   && npm ci && npm run build && npm run zip     # -> web/release/openpitchai-web.zip
cd relay && npm run zip                                # -> relay/release/openpitchai-relay.zip (no node_modules)
```

The web zip is the content of `web/dist` (static files only). The relay zip contains `app.js`, `package.json`,
`package-lock.json`, `src/`, `scripts/`, `README.md` and `.env.example`; cPanel's **Run NPM Install** fetches `ws`.

## 7. Updating later

- Web: upload the new `openpitchai-web.zip` over the old files (Extract, overwrite). Keep your edited `config.js`
  (the zip's `config.js` has the default). Open apps pick up the new version on their next start.
- Relay: upload the new `openpitchai-relay.zip` into the application root, extract over the old files, **Run NPM
  Install**, **Restart**. Data in `openpitchai-data` is kept. Running clients reconnect on their own, and apps pick up a change of `PUSH_MODE` when they next reconnect (or within 10 minutes).

## 8. What lives where, and retention

- `openpitchai-data/spaces/<id>/`: one folder per team or linked-device group: `space.json` (member ids, token
  hashes, key metadata, item index) and `items/*.json` (encrypted items). Nothing readable without the keys, which
  only the coaches' devices hold.
- Deleted items leave a small tombstone for 90 days (`RETAIN_TOMBSTONE_DAYS`) so offline devices learn about the
  deletion. Spaces untouched for 400 days are removed (`RETAIN_IDLE_DAYS`). A device link that nobody joined is
  removed after 24 hours. PINs expire after 10 minutes; once someone types one, the inviting device has 5 minutes
  to approve or deny.
- Limits (env vars, see `relay/README.md`; poll mode raises the per-address request limit to 1 200 a minute): 50 coaches per team, 8 linked devices, 2000 items and 32 MB per space,
  512 KB per item.

## 9. Things that are your decision

- Node.js version offered by InterServer (ticket point c).
- Whether to keep the bot check on `pitch.` for first visits (it does not hurt the installed app if point e is done).
- Retention numbers above.
