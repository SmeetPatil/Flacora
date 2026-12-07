# Flacora Android

Native Android port of [Flacora](https://github.com/spotbye/Flacora), built with Kotlin, Jetpack Compose, Material 3, OkHttp, Coil, and Media3 (ExoPlayer).

> Fork repository: [`SmeetPatil/Flacora`](https://github.com/SmeetPatil/Flacora)

## Features

- **Downloads Queue & Share Target**: Paste links directly or share URLs from Spotify, Apple Music, Qobuz, Tidal, Deezer, Amazon Music, YouTube Music, or Bandcamp via Android's `ACTION_SEND` / `ACTION_VIEW` share sheet. Runs queued jobs in the background via `DownloadForegroundService`.
- **Link Resolution & Built-in Engines**: Seeds 20 built-in Kotlin extension engines (resolvers, downloaders, catalog browsers, lyrics fetchers, and tag writers) and supports importing/decrypting `.fext` (`FEXT\x01` AES-256-GCM), `.flacora`, and `.zip` extension packages with matching Android engine IDs.
- **Catalog Browser**: Browse charts, home feeds, searches, albums, playlists, and artists, with multi-track selection and quick-queueing.
- **Library & Pure-Kotlin FLAC Codec**: Inspect `STREAMINFO` audio specs, edit `VORBIS_COMMENT` metadata and `PICTURE` cover art directly via [FlacCodec.kt](app/src/main/java/app/flacora/android/core/FlacCodec.kt), view `.lrc`/`.ttml`/`.srt`/`.musicbrainz.json` sidecars, export CSV/JSON history, and play tracks in-app with ExoPlayer.
- **Scoped Storage Ready**: Writes and tags FLAC files cleanly under app storage while publishing audio tracks to Android's shared `Music/Flacora` `MediaStore` collection (plus optional custom Storage Access Framework folders).
- **Astryx Themes**: Supports Neutral plus 6 bundled Astryx theme presets (`Butter`, `Chocolate`, `Gothic`, `Matcha`, `Stone`, `Y2K`) across Light, Dark, and System modes.

## Requirements

- Android Studio Ladybug+ (AGP `8.7.3`, Kotlin `2.1.0`)
- JDK 17
- Android SDK Platform 35 (`minSdk = 26`, `targetSdk = 35`)

## Build & Test

Run unit tests:

```bash
./gradlew testDebugUnitTest
```

Build a debug APK (`app/build/outputs/apk/debug/app-debug.apk`):

```bash
./gradlew assembleDebug
```

Install onto a connected device or emulator:

```bash
./gradlew installDebug
```

## Project Layout

```text
app/src/main/java/app/flacora/android/
  core/       # Protocol, Services, TrackLinks, OutputLayout, FlacCodec, Stores, UpdateCheckers
  engine/     # BuiltInExtensions, ExtensionRuntime, Resolvers, Downloaders, Lyrics, Catalogs, MediaPublisher
  service/    # DownloadForegroundService
  state/      # FlacoraViewModel, FlacoraState, JobModels
  ui/         # AstryxTheme, FlacoraRoot, reusable components, and 5 feature screens
app/src/main/assets/
  themes/     # Bundled Astryx theme preset JSONs
  fonts/      # Figtree & Poppins fonts
  manifests.json & extension-updates.json
app/src/test/java/app/flacora/android/
  *Test.kt    # JVM unit test suites
```
