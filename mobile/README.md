# Boozie Archive for Android

A native Android client for this archive — not a Navidrome/Subsonic client.
It talks to Boozie Archive's own API, so every track reads exactly as it does
on the site: the scanner's multi-artist joins (`¥$ • Kanye West`), credits,
ReplayGain, BPM/key and lossless/hi-res flags all come from the same index.

```
mobile/
├── core/      Rust: HTTP client + cookie jar, offline cache (SQLite), downloads,
│              the play-count rule. Exposed to Kotlin through UniFFI.
├── android/   Kotlin + Jetpack Compose UI, Media3/ExoPlayer playback service.
└── ci/        smoke.sh — installs and launches the APK on an emulator in CI.
```

## Install

Every push that touches `mobile/` builds a signed APK
(`.github/workflows/android.yml`). On the `claude/android-app` branch it is
also published as a pre-release: open **Releases** on GitHub from the phone,
download `BoozieArchive-1.0.N.apk`, and allow installs from the browser when
Android asks. Later builds install over the top.

Sign in with your archive account. The address defaults to the Funnel URL;
tap "Use a different archive address" for a LAN address such as
`http://192.168.1.20:1981`.

## Direct play

Audio is never transcoded. The player streams `/api/stream/:id` — the
original file, with range requests — and downloads save the same bytes.
ExoPlayer decodes losslessly with float output, so 24-bit material isn't
truncated to 16-bit on the way to Android's mixer.

What Android does after that is outside any app's control: the phone speaker
and Bluetooth are resampled by the system (usually to 48 kHz), and Bluetooth
re-encodes with its own codec. For truly bit-perfect output, plug in a USB
DAC and turn on **Settings › Bit-perfect output** (Android 14+); ReplayGain is
then forced off, since any gain changes the samples.

Formats Android can't decode natively (WavPack, APE, Musepack, WMA, DSD) won't
play — the same set the browser can't play on the site.

## How it fits the backend

- Cookie session, exactly like the browser. Writes send
  `X-Requested-With: boozie-archive`, which is how the server's CSRF check
  accepts a client that sends no `Origin`. No backend change was needed.
- Plays are logged with the web player's rule (min(4 min, 50%) of continuous
  listening), ported in `core/src/tracker.rs`. Plays made offline are queued and
  sent later.
- Listening status, listen-along, admin holds/skip/notices use the same
  polling and heartbeats as `PresenceContext` — no websockets.
- Library pages are cached on the phone, so browsing works offline; signing
  out clears that cache (downloads stay).

## Building locally

Needs the Android SDK + NDK, Rust with the `aarch64-linux-android` target and
`cargo-ndk`:

```bash
cd mobile/core
cargo ndk -t arm64-v8a --platform 29 -o ../android/app/src/main/jniLibs build --release
cargo build --lib
cargo run --bin uniffi-bindgen -- generate --library target/debug/libboozie_core.so \
  --language kotlin --out-dir ../android/app/src/main/kotlin --no-format
cd ../android && ./gradlew assembleRelease
```

The generated bindings and `jniLibs/` are build outputs (git-ignored).

## Signing

Without secrets, CI signs with one cached debug key so updates still install.
For a permanent key, add these repository secrets: `BOOZIE_KEYSTORE_BASE64`
(the `.jks`, base64-encoded), `BOOZIE_KEYSTORE_PASSWORD`, `BOOZIE_KEY_ALIAS`,
`BOOZIE_KEY_PASSWORD`. Switching keys means uninstalling once.
