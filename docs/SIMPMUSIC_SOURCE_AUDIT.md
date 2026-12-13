# SimpMusic source inspection and TOGETHER integration

Repository cloned with its core submodule into `D:/music-integrations/SimpMusic`.
Main revision: `0f3dc8c`. Core revision: `7db56229f29ecbdb3522b4a057b16e9722d3ae55`.
The upstream checkout is unmodified.

## Source paths inspected

- `core/service/kotlinYtmusicScraper/src/commonMain/kotlin/com/maxrave/kotlinytmusicscraper/YouTube.kt`: player metadata, stream resolution and validation.
- `core/service/kotlinYtmusicScraper/src/androidMain/kotlin/com/maxrave/kotlinytmusicscraper/extractor/Extractor.android.kt`: local PipePipe, server PipePipe, BravePipe fallback sequence.
- The same extractor directory's `FaradayJsDecoder.kt`, `NewPipeUtils.kt`, `BraveNewPipeUtils.kt`: Android decoder adapters and HTTP transport.
- `core/service/kotlinYtmusicScraper/src/commonMain/kotlin/com/maxrave/kotlinytmusicscraper/cipher/`: player registry, restricted HTTP fetching, JavaScript runtime and cipher solver.
- The same common extractor directory's `AudioTrackOrder.kt`: original audio and language selection.
- `core/data/src/commonMain/kotlin/com/maxrave/data/repository/StreamRepositoryImpl.kt`: audio/video format selection and expiry handling.
- `core/media/media3/src/main/java/com/maxrave/media3/service/mediasourcefactory/MergingMediaSourceFactory.kt`: native media source construction.
- `composeApp/src/commonMain/kotlin/com/maxrave/simpmusic/ui/screen/player/content/NowPlayingContentSpotify.kt`: centered artwork, player header, metadata, transport and lyrics layout.
- `composeApp/src/commonMain/kotlin/com/maxrave/simpmusic/ui/component/LyricsView.kt` and `core/service/lyricsService/`: lyrics providers, timestamp handling and match selection.

## Applied to TOGETHER

- Native Media3 audio-only sources. Video mode and hidden playback WebViews removed.
- Local Faraday/PipePipe decoding, remote PipePipe fallback and alternate BravePipe extraction.
- Selected audio URL health check before playback; bounded refresh/fallback for rejected playback streams.
- Original audio preferred over automatic dubbing. Account errors distinguished from general stream/network errors.
- Public LRCLIB lyrics with timed highlighting, following, line seeking, plain fallback and manual matching.
- Player layout adapted to the upstream source structure while retaining TOGETHER navigation, playlists and Firebase command interface.
- Upstream GPL notices and license retained under `third_party/SimpMusic`.

This is an Android audio playback adaptation, not a copy of every SimpMusic feature.
The app still uses the existing official YouTube Data API for search and the existing Firebase integration.
Account-specific availability and two-phone synchronization require live acceptance.

## REA evidence and limits

REA inspected the downloaded SimpMusic release APK as a package archive:
SHA-256 `ae97636794e27b44c222449be4a2849cf0f618bfd1e63c257d98aa8cc1b19374`.
It inventoried 2,337 file occurrences with no container integrity contradictions.
The retained summary is `captures/simpmusic-rea-inspection.json` (local, ignored).

REA's Android decompiler provider was unavailable because `REA_JADX_MCP_JAR` is not configured.
No decompilation or exact source-to-release equivalence is claimed. Runtime UI was inspected on the USB phone;
implementation findings above come from the cloned source repository, not inferred from the archive inventory.

QuickJS 1.0.15 is used because its Android artifact supports compileSdk 36. Upstream QuickJS 1.1.3
requires SDK 37, which the configured Android SDK repository could not supply. The decoder integration
must therefore pass device checks; source compatibility alone is not proof of runtime equivalence.

## Verification recorded for this integration

- Debug app and test APK compiled; final app installed with data preserved.
- 35 local tests passed (parsing, playlists, pairing/sync arithmetic, lyrics and audio selection).
- Android lint passed with warnings.
- Two foreground Android device tests passed in 24.968 seconds: current catalog audio playback,
  and audio-only MIME/zero-video-track/progress/pause/seek/resume acceptance.
- Device log confirmed the transport check resolved through local decoder tier 0.
- Final UI inspection showed LRCLIB synced lyrics with an active highlighted line during playback.
- Two-phone Firebase sync, all-song availability, account-restricted playback and foreground-service
  background playback were not established by these checks.
