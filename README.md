<p align="center"><img src="docs/brand/png/openpitchai-logo-1024.png" alt="OpenPitchAI logo: the letters OP with a small AI, on a night pitch" width="440"></p>

# OpenPitchAI

**The free, open-source soccer session planner.** Draw drills on a real-proportion pitch, plan whole practices slot by
slot, and share them with your staff. There are no accounts, no ads, no paywall and no watermark. Your work stays on
your device.

| Editor | Co-Coach suggestion | Session planner | Night Studio |
|---|---|---|---|
| ![Editor](docs/screenshots/99_cocoach_10v8_accepted_day.png) | ![Co-Coach suggestion](docs/screenshots/96_cocoach_attacker_1v1_ghost_diff.png) | ![Session](docs/screenshots/62_session_generate_with_ai.png) | ![Night](docs/screenshots/102_cocoach_10v8_night.png) |

## Features

- **A pitch that looks like a pitch.** 11v11, 9v9, 7v7, half pitch, build-up third, boxes and blank grass, horizontal
  or vertical, with channels and thirds. Items stay real-size in yards or metres, also when you switch pitch size.
- **Fast drawing.** Players (pawns or badges), cones, discs, poles, mannequins, goals, ladders and hurdles; pass, run,
  dribble, shot and counter lines with 1-2-3 sequence numbers; zones and labels. Undo, multi-select, pinch, twist.
- **A calm board.** Sequence badges, balls and labels move out of the way automatically, so a busy drill stays readable.
  Item size Small / Medium / Large. "Turn to fit" when a drill would show bigger the other way round.
- **Session planner.** Age groups, topics, intensity, timings, a packing list and a debrief.
- **Co-Coach (optional AI).** Type "5v2 rondo in a 15x15" and preview the drill before accepting it. Works offline
  with a built-in engine. Or connect your own key for OpenRouter, Gemini, Claude, OpenAI, a local Ollama server, or
  on-device Gemini Nano on supported phones.
- **Open file format.** `.openpitchai` files (JSON, schema in `schema/`) open on Android and in the web app.
- **Team sync (optional, end-to-end encrypted)** on Android and the web. Invite coaches with a QR code, link or PIN
  (with a safety code to compare). Everyone sees who shared what, opens other coaches' work read-only and can copy it
  to their own library. Only the author edits an item; the admin can remove coaches and items.
- **Phone ↔ computer linking.** Scan the web app's *Link devices* code and both keep the same library and teams.
  The relay only ever stores ciphertext. The Android app asks for the camera only to scan these codes.
- **Daylight and Night Studio**, left-handed layout, docked or floating tools, large touch targets.

## Install

- **Android 8.0+:** download the APK from **[futurestarsjuba.org/openpitchai](https://futurestarsjuba.org/openpitchai/)**
  or from this repository's **GitHub Releases**. The download page explains how to allow the install and how to check
  the file's SHA-256 and signing fingerprint. The app is not on Google Play. It tells you about new versions in
  *About → Check for updates*.
- **iPhone, iPad, Windows, Mac, Linux:** use the web app at **[pitch.futurestarsjuba.org](https://pitch.futurestarsjuba.org)**.

## Build from source

Requirements: Android Studio (recent, with JDK 17+ bundled) and the Android SDK with API 37.

```sh
./gradlew :app:assembleDebug          # debug APK in app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest      # unit tests
./gradlew :app:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true
```

Pass `leaveApksInstalledAfterRun` to connected tests: without it the test task uninstalls the app and deletes its data.

Signed release builds (a universal APK named `OpenPitchAI-<version>.apk` plus its SHA-256) are described in
[docs/RELEASE.md](docs/RELEASE.md). Version and links are set in `gradle.properties`.

Web app (Node.js 20+): `cd web && npm ci && npm run dev` (tests: `npm test`; production build: `npm run build`).
Relay: `cd relay && npm ci && npm start` (tests: `npm test`).

## Self-hosting the web app and relay

The web app (`web/`) is a static site, and the relay (`relay/`) is a small Node.js app that stores only encrypted
team data. Both run on ordinary shared hosting (for example cPanel with "Setup Node.js App"). The step-by-step guide
for cPanel hosting, including building the two zips, the environment variables in `relay/.env.example` and an
end-to-end sync check, is [docs/DEPLOY_INTERSERVER.md](docs/DEPLOY_INTERSERVER.md); the same steps apply to any host
with static files plus Node.js 20.
The sync protocol is specified in [docs/SYNC_PROTOCOL.md](docs/SYNC_PROTOCOL.md).

## Documentation

- [docs/DESIGN.md](docs/DESIGN.md): how the pitch and items are drawn (shared by Android and web), with numbers in
  [docs/design-tokens.json](docs/design-tokens.json).
- [docs/RELEASE.md](docs/RELEASE.md): signing, building and publishing the APK, and the update file.
- [docs/PRIVACY.md](docs/PRIVACY.md): privacy policy (also as [docs/privacy.html](docs/privacy.html)).

## Licenses

- **Apps** (`app/`, `web/`, `relay/`, and everything else unless a folder says otherwise): **GNU GPL v3.0**, see
  [LICENSE](LICENSE). You may use, study, share and change them. If you distribute a changed version, you must share
  its source under the same license.
- **File format and shared content** (`schema/`, community drill packs in `packs/`, the future MCP bridge in
  `mcp/`): **MIT**, see the `LICENSE` file in each folder, so any app, club or tool can read, write and reuse them.
