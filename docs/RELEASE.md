# Releasing the Android app

OpenPitchAI v1 is not on Google Play. Coaches download one **universal APK** (every phone, every CPU) from GitHub
Releases and from futurestarsjuba.org. An Android App Bundle (AAB) can also be built, but nothing uses it yet.

> ## ⚠ The signing key is the app's identity. Back it up before you publish anything.
>
> Android installs an update over an existing app **only if both are signed with the same key**. If the key is lost,
> no coach can ever update: they would have to uninstall (losing every drill on the phone) and install a "new" app.
> If the key leaks, someone else can publish an "update" that phones accept as genuine.
>
> - Keep the `.jks` file and both passwords in **at least two places you control**, for example a password manager
>   (attach the file) and an encrypted USB stick stored away from the computer.
> - Never put the key or its passwords in the repository, a chat, an email or a cloud folder shared with others.
>   `keystore.properties`, `*.jks` and `*.keystore` are git-ignored.
> - Check the backup: copy it back to a temporary folder and run the fingerprint command below on the copy.

## 1. Create the key (once)

Use the `keytool` that ships with Android Studio (`<Android Studio>/jbr/bin/keytool`). Keep the file **outside** the
repository:

```sh
keytool -genkeypair -v -keystore ~/openpitchai-release.jks -alias openpitchai \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=OpenPitchAI"
```

It asks for a keystore password and a key password (you can use the same one). The key is valid for about 27 years;
Android only checks validity when the app is installed or updated.

## 2. Tell the build where the key is

Either create `keystore.properties` in the project root (git-ignored):

```properties
storeFile=C:/Users/you/openpitchai-release.jks
storePassword=...
keyAlias=openpitchai
keyPassword=...
```

or set environment variables (handy on a build server):

| Variable | Meaning |
|---|---|
| `OPENPITCHAI_KEYSTORE` | path to the `.jks` file |
| `OPENPITCHAI_KEYSTORE_PASSWORD` | keystore password |
| `OPENPITCHAI_KEY_ALIAS` | key alias (`openpitchai`) |
| `OPENPITCHAI_KEY_PASSWORD` | key password |

`keystore.properties` wins over the variables. Without either, release builds are unsigned and
`distReleaseApk` stops with an error instead of producing an APK that can't be installed.

## 3. Set the version

Everything release-related is in `gradle.properties`, nowhere else:

```properties
openpitchai.versionName=1.0.0     # what coaches see
openpitchai.versionCode=1         # must go up by at least 1 for every release
openpitchai.updateUrl=https://futurestarsjuba.org/openpitchai/version.json
openpitchai.downloadUrl=https://futurestarsjuba.org/openpitchai/
openpitchai.privacyUrl=https://futurestarsjuba.org/openpitchai/privacy.html
openpitchai.sourceUrl=https://futurestarsjuba.org/openpitchai/#source
openpitchai.webAppUrl=https://pitch.futurestarsjuba.org
```

Android refuses to install a lower `versionCode` over a higher one. Set `sourceUrl` to the public GitHub repository
once it exists (the GPL requires the source to be available; the About screen links to it).

## 4. Build

```sh
./gradlew :app:distReleaseApk      # main artifact
./gradlew :app:bundleRelease       # optional AAB
```

`distReleaseApk` builds the signed, R8-optimised release APK and writes:

- `app/build/dist/OpenPitchAI-<version>.apk`: the file you publish;
- `app/build/dist/OpenPitchAI-<version>.apk.sha256`: its checksum, in `sha256sum` format.

The AAB is at `app/build/outputs/bundle/release/app-release.aab`.

R8 only optimises library code (`androidx` and `kotlinx`; see `optimization.packageScope` in
`app/build.gradle.kts`). The app's own classes, including the `@Serializable` file-format models, the Kotlin standard
library and the AI SDKs are kept as they are, so `.openpitchai` files read and write the same in release as in debug.
(`kotlin.**` is deliberately left out: optimising it broke app start-up with an `IllegalAccessError`.)

R8 needs memory: `gradle.properties` gives Gradle 4 GB (`org.gradle.jvmargs=-Xmx4g`). With less, the release build
fails with `R8: java.lang.OutOfMemoryError: Java heap space`. A release build takes several minutes.

Before publishing, install the APK on a phone or emulator **over the previous release** and check that it starts,
your drills are still there, and a new drill saves and reopens.

### Check the release build before publishing (the QA variant)

R8 changes the code that ships, so the debug build proves nothing about it. Build the **QA variant**: the release build's
R8 settings, but debuggable and signed with the debug key, so you can read stack traces and `run-as` into it.

```sh
./gradlew :app:assembleQa            # app/build/outputs/apk/qa/app-qa.apk
adb install -r app/build/outputs/apk/qa/app-qa.apk
```

It installs **beside** the real app (`com.openpitchai.app.qa`, version name `1.0.0-qa`), with its own data. Never
publish it. Run this list on it (an emulator is fine) and fix anything that differs from the debug build:

1. Create a team; show a device-link code (Your devices, Link another phone, Show a code); kill and relaunch: the team is still there.
2. Open and save an exercise; export and import an `.openpitchai` file.
3. Open the help guide and a Try it sample; ask Co-Coach (offline engine) for "4v4 rondo".
4. About: the signing fingerprint shows, Check for updates answers (it may say it failed until `version.json` is uploaded).
5. With a **slow** sync server (hold every call for 30 seconds with a small proxy), create a team: its screen must open at once
   and the team list must show it. (This was the "This team is not on this device" bug.)
6. Join a team from the web app by PIN and share an exercise both ways.

Only then run `distReleaseApk` and install that APK **over the previous release**: it must start, your drills must still
be there, and a new drill must save and reopen.

## 5. Verify the APK and get the fingerprint

`apksigner` is in the Android SDK (`<sdk>/build-tools/<version>/apksigner`, `apksigner.bat` on Windows):

```sh
apksigner verify --verbose --print-certs app/build/dist/OpenPitchAI-1.0.0.apk
```

It must say `Verified using v2 scheme (APK Signature Scheme v2): true` and print a line like:

```
Signer #1 certificate SHA-256 digest: <64 hex characters>
```

That SHA-256 digest is the **signing fingerprint**. It is the same for every release signed with the key. Publish it
on the download page and in the GitHub release notes, so coaches can compare it with **About → Is this the real
app?** (the app shows the same value in groups of 8 characters).

## 6. Checksums

The build already writes `OpenPitchAI-<version>.apk.sha256`. To make or check one by hand:

```sh
sha256sum OpenPitchAI-1.0.0.apk > OpenPitchAI-1.0.0.apk.sha256    # Linux, macOS: shasum -a 256
sha256sum -c OpenPitchAI-1.0.0.apk.sha256                         # check
```

```powershell
Get-FileHash OpenPitchAI-1.0.0.apk -Algorithm SHA256              # Windows PowerShell
```

## 7. Publish

1. **GitHub Releases:** create a release tagged `v<version>`. Upload `OpenPitchAI-<version>.apk` and its `.sha256`.
   Paste the changelog, the SHA-256 of the APK and the signing fingerprint into the notes.
2. **futurestarsjuba.org:** upload to the `openpitchai/` folder:
   - `OpenPitchAI-<version>.apk` (and the `.sha256`);
   - `index.html`: `docs/download.html`, after editing the `RELEASE` block at its top (version, date, size,
     SHA-256, fingerprint, links);
   - `privacy.html`: `docs/privacy.html`;
   - `version.json`: last, once the APK is downloadable (see below).
3. Open the download page on a phone, download, install over the previous version and check
   **About → Check for updates** says you have the latest version.

## 8. `version.json` (the update notice)

The app is not updated automatically. **About → Check for updates** (and, only if the coach turns it on, a check once a
day when the app opens) downloads `openpitchai.updateUrl`. The request is a plain GET with no identifiers.
If `versionCode` is higher than the installed one, the app shows the changelog and a button that opens
`downloadPage` in the browser. The app never downloads or installs the APK itself.

Example (`docs/version.json.example`):

```json
{
  "versionCode": 2,
  "versionName": "1.1.0",
  "released": "2027-02-01",
  "minSdk": 26,
  "downloadPage": "https://futurestarsjuba.org/openpitchai/",
  "apkUrl": "https://futurestarsjuba.org/openpitchai/OpenPitchAI-1.1.0.apk",
  "apkSizeBytes": 31457280,
  "sha256": "…",
  "changelog": ["Turn to fit …", "Fixes and small improvements."]
}
```

| Field | Required | Meaning |
|---|---|---|
| `versionCode` | yes | Same number as `openpitchai.versionCode` of the release. |
| `versionName` | yes | Shown to the coach. |
| `released` | no | Date shown under the version (any text, ISO date suggested). |
| `minSdk` | no | If the phone's Android is older, the app says the update needs a newer Android instead of offering it. |
| `downloadPage` | no | Opened by the button. Must be `https://`; otherwise the built-in `openpitchai.downloadUrl` is used. |
| `apkUrl`, `apkSizeBytes`, `sha256` | no | For people and tools; the app does not download the APK. |
| `changelog` | no | Up to 12 short lines are shown. |

Unknown fields are ignored, so the format can grow. Keep the file small (the app refuses anything over 64 KB).
Upload it **after** the APK, or coaches will be sent to a page that doesn't have the new file yet.
