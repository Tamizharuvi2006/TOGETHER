# TOGETHER

An Android prototype for a private listening space for two people. Kotlin, Jetpack Compose and Material 3, with a dark lavender interface.

## Current status

- Home includes Tamil, Telugu, Malayalam and English, plus mood search shortcuts.
- One search field accepts a song name, artist name or YouTube video link. Name searches require your YouTube Data API v3 key. Results are not fabricated.
- Library supports named playlists, saving into an existing or new playlist, renaming, deletion, and removing individual songs. Data persists locally across restarts. Existing saved songs migrate into a Saved songs playlist.
- Play all appears only inside a playlist. Playback progression stays within that playlist.
- Connect has available-user, loading, offline and connected UI states. Live user discovery and pairing are **not implemented**.
- Firebase SDK initialization, anonymous authentication and Realtime Database transport were verified on an Android 15 phone. Shared playlists and synchronized listening are **not implemented**.
- The official YouTube IFrame player and supported controls are implemented. A black player display was observed on the phone and remains unresolved. End-to-end music playback is **not accepted as working yet**.

This repository is a prototype, not a finished two-phone music service.

## Requirements

- JDK 17
- Android SDK platform 35 and build tools 35.0.0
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

Use Anonymous Authentication and Realtime Database for the intended integration. Keep database rules secure. **Do not enable public access or Test mode to make a test pass.**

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

Use Search to find a song or paste a YouTube video link. Tap a result to open the player, or its bookmark to choose a playlist. The embedded player must remain visible and may need a direct user gesture to start. Playback pauses when the app leaves the foreground or the full player is collapsed. Background and screen-off playback are not implemented.

No YouTube audio extraction, video downloads, ad bypassing or unofficial YouTube Music endpoints are used.

## Validation

The following passed on 2026-12-06:

- Debug APK build and Android test APK compilation
- 16 unit tests covering parsing, link routing, saved-song serialization, playlist migration/membership, and playback calculations
- Android lint, with non-blocking warnings
- Three device tests: Firebase configuration initialization, anonymous authentication, and Realtime Database transport connectivity

Run the device checks on an authorized USB phone:

```powershell
.\gradlew.bat connectedDebugAndroidTest
```

`FirebaseSdkConnectivityTest` preserves an existing signed-in identity or signs in anonymously if none exists. It checks the virtual `.info/connected` status without reading or writing application database data or changing database rules. This establishes SDK connectivity, not authorization for future private-room data.

Generated reports are under `app/build/reports/` and are not committed. Release builds, successful live name search, two-user security rules, and two-phone music synchronization have not been verified.

## Source map

- `MainActivity.kt`: screens, playlists, unified search and compact floating navigation
- `data/MusicRepository.kt`: official YouTube search, parsing, caching and link classification
- `data/SavedLibrary.kt` and `data/Playlists.kt`: persistence format, migration and playlist membership
- `data/ConnectionRepository.kt`: live connection interface and explicit unconfigured state
- `viewmodel/TogetherViewModel.kt`: UI state, local preferences and playlist operations
- `playback/YouTubePlayer.kt`: official IFrame WebView, lifecycle and supported callbacks
- `playback/PlaybackSynchronizer.kt`: tested synchronization arithmetic, not connected to a shared service
- `app/src/test/` and `app/src/androidTest/`: local and device checks

Kotlin source files are under `app/src/main/java/com/together/music/`.

## Remaining work

Fix and verify visible YouTube playback, validate live search with a restricted key, provision exactly two approved identities, implement secure presence and pairing, synchronize playlists and playback, and verify two devices including reconnection and unauthorized-user rejection. The intended room is one fixed private space; no create-room or join-code flow is required.

References: [Firebase Android setup](https://firebase.google.com/docs/android/setup), [YouTube search](https://developers.google.com/youtube/v3/docs/search/list), [IFrame Player API](https://developers.google.com/youtube/iframe_api_reference).
