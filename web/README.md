# OpenPitchAI web

The PC (and iPhone) version of OpenPitchAI: the same session planner and pitch editor as the Android app, the same
`.openpitchai` files, plus team sharing and phone/PC linking through the end-to-end encrypted sync relay
([`../relay`](../relay), protocol [`../docs/SYNC_PROTOCOL.md`](../docs/SYNC_PROTOCOL.md)).

- **Stack:** Vite 7, TypeScript, Preact 10, Canvas 2D. Small runtime (about 106 KB gzipped JS, plus a lazily loaded
  QR decoder used only when scanning). Chosen to port the Android Kotlin editor 1:1 (pitch geometry, hit testing,
  rendering order, gestures, Tidy) without a heavy framework, and to run well on modest school laptops and phones.
- **Offline first:** an installable PWA. The service worker precaches the build; the library lives in IndexedDB
  (with `navigator.storage.persist()`); changes made offline queue in an outbox and sync later.
- **Private:** no analytics, trackers, cookies or third-party requests. Fonts (Inter) and icons are bundled.
  The only network traffic is to your own sync relay, and only once you create or join a team or link a device.
- **Design:** colours, type, item sizes and pitch scaling come from [`../docs/design-tokens.json`](../docs/design-tokens.json)
  at build time, mapped like the Android theme (Daylight / Night Studio).

## Commands

```
npm install
npm run dev        # http://localhost:5173 (finds a relay on localhost:8787 when one runs: cd ../relay && npm start)
npm run build      # typecheck + production build into dist/
npm run preview    # serve dist/ on http://localhost:4173
npm test           # vitest: format conformance, schema validation, crypto vectors, preset switch / turn to fit
npm run e2e        # Playwright against dist/ and a throwaway relay (Chromium; iPhone WebKit for tests tagged @iphone)
npm run icons      # PWA icons, favicon, iPhone splash screens into public/icons
npm run zip        # release/openpitchai-web.zip for cPanel upload (after build)
npm run vectors    # regenerate docs/sync-test-vectors.json (independent Node/OpenSSL implementation)
```

E2E needs the browsers once: `npx playwright install chromium webkit`.

## Configuration

`public/config.js` (copied to the site root, editable after upload, no rebuild):

```js
window.OPENPITCHAI_CONFIG = {
  relayUrl: '',                                    // empty: https://pitch.<domain> -> https://sync.<domain>
  donateUrl: 'https://futurestarsjuba.org/donate/' // "Support Future Stars" link; '' hides it everywhere
};
```

Relay resolution order: `localStorage['openpitchai.relay']`, `?relay=` in the URL, `config.js`, `localhost:8787` on
localhost, then the `pitch.` -> `sync.` rule. `?transport=ws|sse|poll` forces a live transport (testing).

Push mode: the app reads `GET <relay>/v1/config` (cached, refreshed on reconnect). A relay that answers `{push: 'poll', pollMs}`
(`PUSH_MODE=poll`, for hosts that cannot hold connections) is served by short polls (`src/sync/poller.ts`): every `pollMs` while
the tab is in use, about 15 s when idle, 60 s when hidden, about 1.75 s while a join or approve screen waits, and at once on focus or
after an edit, join, approve or share. No config, or any other answer, means live push as before (`src/sync/pushmode.ts`).

## Logo

Logo A "Night pitch" from `docs/brand/` (rules in `docs/brand/README.md`). `npm run icons` (`scripts/make-icons.mjs`)
writes `public/icons/` and `public/favicon.ico`. It copies the brand's PNGs (192, 512, maskable 512, apple-touch 180,
favicon.ico) and the small tile `favicon.svg`, which also serves as the header tile. It renders only the iPhone
splash screens. After the brand files change, run `npm run icons` again. `src/ui/brand.ts` sets the header tile;
set it to `null` to show the name alone.

## Layout

```
src/model/     file format (codec), pitch geometry, ops, Tidy, tokens: ports of the Android Kotlin model
src/render/    Canvas renderer, pitch markings, item art
src/editor/    editor controller (undo, tools, selection) and pointer/touch/pinch gestures
src/store/     IndexedDB library
src/sync/      crypto (WebCrypto), links, relay API, transports (WS/SSE/poll), sync engine and outbox
src/io/        import/export (.openpitchai, PNG without watermark, storyboard, print)
src/ui/        screens: start, editor, session plan, teams, join, devices
test/          vitest suites and Android-style fixtures
e2e/           Playwright suites
```

## Browser notes (iPhone Safari)

Works on iOS 17+ Safari, in a tab or added to the Home Screen (standalone, with icon and splash screens). Known
Safari limits, handled as follows:

- No `BarcodeDetector`: QR scanning uses the bundled jsQR decoder on camera frames.
- Storage can be evicted after weeks without use unless the site is added to the Home Screen; the app asks for
  persistent storage and teams/linked devices keep a copy on the relay, but a coach who only uses Safari tabs
  should link a device or export files now and then.
- No "open with" file handling on iOS; `.openpitchai` files open through the Open button (the file picker accepts
  any file there, since iOS greys out unknown types).
- Export uses the share sheet (Save to Files, AirDrop, Messages) instead of a download.
- No generated PDF: "Print / Save as PDF" uses the system print dialog (Android builds the PDF itself).
- Camera access needs HTTPS and a user tap; a denied camera falls back to the PIN or a pasted link.
