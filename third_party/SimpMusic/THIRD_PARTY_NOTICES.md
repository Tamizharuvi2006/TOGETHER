# SimpMusic playback integration

TOGETHER uses AndroidX Media3 and the PipePipeExtractor dependency used by SimpMusic.
NewPipeDownloaderImpl.kt, BraveNewPipeDownloaderImpl.kt and FaradayJsDecoder.kt
are adapted from maxrave-dev/core. The cipher directory is copied from upstream
with the Android unicodeEscape actual implementation adapted for this Android module.

Upstream: https://github.com/maxrave-dev/SimpMusic
Core commit: 7db56229f29ecbdb3522b4a057b16e9722d3ae55
Core source: https://github.com/maxrave-dev/core
License: GNU GPL version 3. See LICENSE in this directory.

The integration uses SimpMusic's local Faraday decoder, remote PipePipe tier,
and alternate BravePipe extractor. Stream URLs are resolved on demand and are not committed.
The YouTube Data API remains responsible for search. Firebase remains responsible
for pairing and playback commands, and does not receive resolved stream URLs.

Distributing an app containing this GPL code requires compliance with GPL-3.0,
including providing the corresponding source under its terms. This notice does
not grant rights to music or represent a YouTube-approved integration.

Lyrics use the public LRCLIB service (https://lrclib.net), also supported by SimpMusic.
Lyrics parsing and UI in TOGETHER are implemented locally; lyric content remains credited to LRCLIB.
