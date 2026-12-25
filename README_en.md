<p align="center">
  <img src="app/src/phone/res/mipmap-xxxhdpi/ic_launcher.png" alt="Clio Player icon" width="128">
</p>

<h1 align="center"><strong>Clio Player</strong></h1>

<p align="center">A local-first Android music player: scan only the folders you choose, with multi-provider sources, smart source switching, DLNA casting and status-bar lyrics.</p>

<p align="center">
  <a href="README.md">简体中文</a> |
  <strong>English</strong> |
  <a href="README_ja.md">日本語</a>
</p>

<p align="center">
  <a href="https://github.com/qqqsjy99/clio-player/releases">Releases</a> |
  <a href="https://github.com/qqqsjy99/clio-player/issues">Issues</a>
</p>

## Overview

Clio Player targets Android 13 (API 33) and above, built with Compose and Media3. The library is strictly limited to the music folders you pick — no automatic phone-wide media scan. Online features are provided by pluggable Provider modules for search, source switching and downloads.

The current version is defined by `versionName` in [app/build.gradle.kts](app/build.gradle.kts); downloads and release notes live in [Releases](https://github.com/qqqsjy99/clio-player/releases).

## Features

- **Chosen-folder library**: pick one or more folders with the system picker; only audio inside them is indexed. A–Z index bar, fast jump, sort by title/artist/album/date, and instant cached pull-to-refresh.
- **Providers and search**: `provider-core`, `provider-http`, `local-library`, `folder-scan` and `cast-dlna` are separate modules. NetEase, QQ Music, Kugou and Kuwo are built in, and LX-compatible `.js` source scripts can be imported with diagnostics.
- **Smart source switching**: when playback fails or a track is region-locked, other providers are matched by title, artist, album and duration; manual switching is available from search results and the player.
- **Downloads**: audio is fetched from the resolved source, saved with title/artist/album/cover tags plus an `.lrc` file, written into the scanned folder and added to the library automatically.
- **Playback and lyrics**: Media3 playback, background playback, media notification, speed control, sleep timer, queue reordering, status-bar (dynamic island) lyrics, multi-source lyrics with translation.
- **DLNA**: SSDP discovery of LAN renderers, cast the current track, stop or switch devices.
- **UI**: Hyper / Material / One styles, light/dark/system themes, dynamic color, and consistent navigation transitions.

## Requirements

| Item | Value |
| --- | --- |
| Minimum | Android 13 (API 33) |
| Compile / target SDK | API 37 |
| ABI | `arm64-v8a` |

## Build

JDK 21 and Android SDK 37 are required. Configure `sdk.dir` in `local.properties`, then:

```bash
git clone https://github.com/qqqsjy99/clio-player.git
cd clio-player
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Release builds must point the About page, issue link and in-app updater at this repository; omitting it fails the build so a package with silently missing entries cannot be produced:

```bash
./gradlew :app:assembleCraft \
  -PclioOptimizeCraft=true \
  -PclioCraftDebuggable=false \
  -PclioGithubRepository=qqqsjy99/clio-player \
  --max-workers=2
```

The APK is written to `app/build/outputs/apk/craft/app-craft.apk`. See [RELEASING.md](RELEASING.md) for the release and `update.json` procedure.

## Feedback

Open an [issue](https://github.com/qqqsjy99/clio-player/issues) with device model, OS version, app version and reproduction steps; include Logcat for crashes. Never post credentials, private keys from source scripts, or other personal data.

## License

Distributed under [GNU AGPL-3.0-or-later](LICENSE). Third-party components, ported modules and upstream attributions are listed in [NOTICE.md](NOTICE.md) and must be preserved together with the complete source when redistributing.
