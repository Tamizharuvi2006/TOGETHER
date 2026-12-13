# TOGETHER

An Android prototype for a private listening space for two people. Kotlin, Jetpack Compose and Material 3, with a dark lavender interface.

## Current status

- Home includes Tamil, Telugu, Malayalam and English, plus mood search shortcuts.
- One search field accepts a song name, artist name or YouTube video link. Name searches require your YouTube Data API v3 key. Results are not fabricated.
- Library supports named playlists, saving into an existing or new playlist, renaming, deletion, and removing individual songs. Data persists locally across restarts. Existing saved songs migrate into a Saved songs playlist.
- Play all appears only inside a playlist. Playback progression stays within that playlist.
- Existing Email/Password authentication, private pairing, presence, queue and playback sync code is retained. This playback migration is being checked on one phone; two-phone synchronization still needs live acceptance. Playlist storage remains local.
- Playback uses native AndroidX Media3 with the extractor chain adapted from SimpMusic. Playback is audio-only with artwork and a synced lyrics view. Video mode has been removed. See the native playback section below for current verification.

This repository is a prototype, not a finished two-phone music service.

## Requirements

- JDK 17
- Android SDK platform 36 and build tools 35.0.0
- Android Studio, or the included Gradle wrapper
- Android 8.0 / API 26 or newer

Build versions: AGP 8.9.1, Gradle 8.11.1, Kotlin and Compose compiler 2.4.21, Google Services plugin 4.6.0, Firebase BoM 35.2.0. Firebase uses the main `firebase-auth` and `firebase-database` modules, not the old KTX modules.

## Local configuration

### YouTube API key

Create `local.properties` from [local.properties.example](local.properties.example) if it does not already exist. Preserve any existing SDK path or key when editing it.

```properties
sdk.dir=D:/tools/android
YOUTUBE_API_KEY=YOUR_API_KEY_HERE
```

Adjust `sdk.dir` to your Android SDK directory. Replace the key placeholder with a Google Cloud Console key for **YouTube Data API v3**, and enable that API in the Google Cloud project. This is separate from Firebase configuration.

Rebuild and reinstall after changing the key. It is read into BuildConfig at build time; restarting an already installed APK does not update it.

`local.properties` is ignored by Git. Never add a real key to Kotlin source, this README, the example file, or a commit. BuildConfig does not make an APK key secret: it can be extracted. Restrict the key to the required API and the Android package/signing identity where supported. The search client supplies `X-Android-Package` and `X-Android-Cert` headers. The application ID is `com.together.music`; obtain the signing SHA-1 with Gradle's `signingReport` task.

Search is debounced by 500 ms and caches up to 20 query/page combinations for ten minutes. Additional result pages load only on request. YouTube links can be recognized without a search key, but playback still needs internet and an embeddable video.

### Firebase

Register Android application **`com.together.music`** in your Firebase project. Download its Android configuration to:

```text
app/google-services.json
```

The file is intentionally excluded from this repository. A fresh checkout must supply it before building with the Google Services plugin. Never place service-account credentials in the Android project.

Use Email/Password Authentication and Realtime Database for the intended integration. Keep database rules secure. **Do not enable public access or Test mode to make a test pass.**

The supplied local configuration was checked against the application ID and included a database URL. Adding this file alone does not implement pairing, presence, shared playlists, or synchronization. `ConnectionRepository` still uses an explicit unavailable implementation until those features and their authorization rules are implemented.

## Build and run

Open the project in Android Studio, select JDK 17, configure the SDK and local files above, and sync Gradle. From a terminal with Java configured:

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug
```

The `build.ps1` helper is configured for the development tools under `D:\tools\android`; use it if your tools are installed there.

APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Use Search to find a song or paste a YouTube video link. Tap a result to open the player, or its bookmark to choose a playlist. The native player shows artwork or lyrics. Playback pauses when the app leaves the foreground. Background and screen-off playback are not implemented.

## Native playback integration

The playback engine now uses AndroidX Media3 1.5.1 and the same pinned
PipePipeExtractor revision (78e6f0d162) used by the inspected SimpMusic core.
The adapter follows SimpMusic's Android local Faraday/PipePipe decoder, remote
PipePipe fallback, and BravePipe fallback chain, validates stream URLs, and retries
rejected/expired streams with another tier. Original audio is preferred over
automatic dubs. This is a playback subset, not the entire SimpMusic app.
QuickJS 1.0.15 is used for compileSdk 36 compatibility; the upstream 1.1.3 artifact
requires SDK 37, which is unavailable in the configured SDK repository.
It relies on unofficial endpoints and may require YouTube sign-in or stop working
when the provider changes. The YouTube Data API key still powers search only.

- Playback: audio-only source, no video source or hidden playback WebView.
- Video mode and the embedded YouTube player have been removed.
- Lyrics use LRCLIB, also supported by SimpMusic: timed highlighting, auto-scroll, tap-to-seek, plain-lyrics fallback, and manual match selection. Lyrics availability varies by song/version.
- Native playback continues when browsing inside the app, and pauses on app backgrounding.
- Existing Firebase play/pause/seek/queue methods use the same engine interface.
- Sound controls include local device volume and optional YouTube sign-in. Cookies
  stay in Android WebView's local cookie store and are not written to Firebase.
- Stream URLs are temporary, resolved on demand, and not persisted or logged.

Copied/adapted source and dependencies carry GPL obligations. See
[playback notices](third_party/SimpMusic/THIRD_PARTY_NOTICES.md) and
[upstream license](third_party/SimpMusic/LICENSE). This does not grant music rights.

Run `NativePlaybackTest` on the USB device to check MIME, zero video tracks,
progressing audio, pause, seek and resume. Network/provider failures remain a live
acceptance gate, not a successful test result.



## Validation

This integration passed 35 local tests, Android lint and two foreground native playback
device tests. The final app is installed on the USB phone. See [source inspection notes](docs/SIMPMUSIC_SOURCE_AUDIT.md).

The native playback acceptance test checks a real audio stream on a USB phone,
including audio MIME type, zero video tracks, advancing position, pause, seek,
and resume. It must run with TOGETHER visible because Android restricts audio
focus for background apps without a foreground media service.

```powershell
.\gradlew.bat assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug
.\gradlew.bat connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.together.music.NativePlaybackTest
```

Local tests include lyrics timestamp parsing, seek highlighting, version matching,
link routing, playlist persistence, pairing and synchronization calculations.
The playback check does not prove all-song availability, persistent background
playback, or two-phone synchronization. A provider outage or account restriction
must be reported separately from build/unit-test results.

## Source map

- `MainActivity.kt`: screens, playlists, unified search and compact floating navigation
- `data/MusicRepository.kt`: official YouTube search, parsing, caching and link classification
- `data/SavedLibrary.kt` and `data/Playlists.kt`: persistence format, migration and playlist membership
- `data/ConnectionRepository.kt`: live connection interface and explicit unconfigured state
- `viewmodel/TogetherViewModel.kt`: UI state, local preferences and playlist operations
- `playback/PlaybackEngine.kt` and `playback/StreamResolver.kt`: native audio-only Media3 playback and stream resolution
- `LyricsPanel.kt` and `data/LyricsRepository.kt`: LRCLIB lyrics, timestamp parsing and song matching
- `playback/PlaybackSynchronizer.kt`: synchronization arithmetic
- `app/src/test/` and `app/src/androidTest/`: local and device checks

Kotlin source files are under `app/src/main/java/com/together/music/`.

## Remaining work

Verify two devices including reconnection and unauthorized-user rejection, shared playlist persistence, and account-restricted streams. Full background playback requires a foreground media service and is not part of this foreground audio-only migration.

References: [Firebase Android setup](https://firebase.google.com/docs/android/setup), [YouTube search](https://developers.google.com/youtube/v3/docs/search/list), [IFrame Player API](https://developers.google.com/youtube/iframe_api_reference).
