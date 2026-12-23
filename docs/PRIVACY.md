# OpenPitchAI privacy policy

Effective 23 December 2026. Applies to the OpenPitchAI Android app and the OpenPitchAI web app.

OpenPitchAI is a free, open-source soccer session planner. It has **no accounts, no ads, no analytics and no
tracking**. We (the OpenPitchAI project) do not collect, sell or share personal data. This page explains every case
in which data leaves your device, and who receives it.

## 1. Your drills stay on your device

Sessions, exercises, drawings and settings are saved on your phone (Android app) or in your browser's storage (web
app). Nothing is uploaded unless you use one of the optional features below.

- **Sharing.** When you share an image or an `.openpitchai` file, it goes only to the app or person you pick in the
  share sheet.
- **Android backup.** If Android backup is turned on, the app's library and settings are included in your
  device backup or a device-to-device transfer, under your phone maker's and Google's terms. Your AI keys and Co-Coach
  chats are excluded from backups and transfers.
- Uninstalling the app (or clearing the browser's site data) deletes everything stored by OpenPitchAI on that device.

## 2. Optional team sync and device pairing (end-to-end encrypted)

If you create or join a team, or link your phone and computer, your shared sessions and exercises are synced through
a small relay server run for OpenPitchAI.

- Everything is **end-to-end encrypted** on your device before it is sent. The keys are created on your devices and
  are passed between them only by QR code or invite link. The relay never has them.
- The relay stores only encrypted data, random member IDs, hashed access tokens and timestamps. It cannot read your
  drills, session titles, player names, your display name or the team name.
- The relay can see technical information needed to deliver data: your IP address (used in memory for rate limits),
  which member ID wrote how much data and when.
- Deleting an item removes its content. Team admins can remove members and delete the team. Spaces that nobody uses
  are deleted after 400 days. Deleted-item markers are kept for 90 days.
- The hosting provider's web server may keep standard access logs (IP address, time, requested address) for a short
  time under its own policy.

Sync is off until you create or join a team or link a device.

## 3. Optional AI Co-Coach: bring your own key

The Co-Coach's built-in engine is part of the Android app and the web app. It runs on your device, works offline and
sends nothing anywhere. If you connect an AI provider yourself (OpenRouter, Google Gemini, Anthropic Claude or OpenAI, and
in the Android app also a local Ollama server):

- Your prompt, the drill on screen (positions, labels and notes) and short coaching context are sent **directly from
  your device to the provider you chose**, using your own API key. OpenPitchAI has no server in between and sees none
  of it.
- That provider handles the data under **its own terms and privacy policy**. Check them before connecting.
- A local Ollama server keeps everything on your own network. On-device Gemini Nano (offered only on supported
  phones) keeps everything on the phone.
- In the Android app your API key is encrypted with the Android Keystore. In the web app it is kept in the browser tab and
  forgotten when you close the tab. If you choose **Remember the key on this device**, it stays in that browser's storage,
  not encrypted, until you remove it, so choose this only on a device that is yours.
- Your API key is never logged, never included in exports, files, backups or team sync, and never sent anywhere except to
  that provider.

## 4. Camera (QR codes only)

The Android app asks for camera permission only when you choose to scan a QR code to join a team or link a computer.
Camera frames are processed on the device to read the code and are never saved or sent. You can always type the
6-digit PIN instead, and you can revoke the permission at any time in Android settings.

The app does not use the microphone or your location.

## 5. Update check

The Android app is installed from our website, not an app store. **Check for updates** in About downloads a small
public file (`version.json`) from futurestarsjuba.org that lists the latest version. The request is a plain download
that carries no identifiers, account or device information. Like any web request, it reveals your IP address to the
web server, which may keep standard access logs.

Automatic checks (once a day when the app opens) are **off by default**. You can turn them on or off in About. The
app never downloads or installs updates by itself.

## 6. Children

OpenPitchAI is a tool for coaches. Coaches may write player first names or numbers into drills. That information
stays on their device, or end-to-end encrypted within their team, as described above.

## 7. Supporting Future Stars (optional link)

OpenPitchAI is made by Future Stars, a youth football charity in Juba, South Sudan. The apps and the download page can show a "Support Future Stars" link. It is an ordinary link that opens the charity's own website (futurestarsjuba.org) in your browser, and only if you tap it. OpenPitchAI takes no payments, has no payment code, and sends nothing when the link is shown or used; whatever you do on the charity's site is covered by that site's own policy. The apps may show a small, dismissible note about the link after you export or share something, at most once a month. The time it was last shown is kept on your device only.

## 8. Open source

OpenPitchAI's source code is public (GPL-3.0), so anyone can check that it does what this policy says.

## 9. Changes and contact

If this policy changes, the new version will be published at the same address with a new effective date. For
questions, use the contact details on futurestarsjuba.org.
