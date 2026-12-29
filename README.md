<p align="center">
  <img src="artwork/banner.svg" width="100%" alt="Steamroid: your Steam library, on Android">
</p>

<p align="center">
  <strong>Play the Windows games of your Steam library on an Android device.</strong>
</p>

<p align="center">
  <a href="https://github.com/DanielD2G/Steamroid/releases"><strong>Download</strong></a> &nbsp;·&nbsp;
  <a href="https://danield2g.github.io/Steamroid/">Tested games</a> &nbsp;·&nbsp;
  <a href="#building">Building</a> &nbsp;·&nbsp;
  <a href="#license-and-credits">License and credits</a>
</p>

Steamroid opens your Steam library on Android and runs the Windows games with [Black](https://github.com/DanielD2G/black). It is an ordinary Android app: it installs no Linux system, no Proton and no Steam desktop client.

<table>
  <tr>
    <td width="50%"><img src="artwork/home.webp" alt="Home, with the recent games in a row and the first one selected"></td>
    <td width="50%"><img src="artwork/game-page.webp" alt="A game's page, with Play, its facts and its settings"></td>
  </tr>
  <tr>
    <td align="center">Home, made for a controller</td>
    <td align="center">A game's page</td>
  </tr>
</table>

<sub>Screens of the app with a sample library. The artwork belongs to its owners.</sub>

## What it does

- **Your library.** Signs in to Steam with the QR code or with an account name and password, and installs and updates your games.
- **Your saves.** Keeps them in step with Steam's cloud. If both sides changed, it asks you.
- **Your picture.** Sets the resolution, frame limit, scaling and generated frames for each game.
- **Other games.** Opens Windows games that you add from a folder.

You supply your own games. Games with anti-cheat do not open, and many others have not been tried.

## Tested games

All on a Lenovo Legion Tab Gen 5 (Snapdragon 8 Elite Gen 5, Adreno 840, 12 GB of memory). Open a game for the hardware, the settings and how we measured it.

Large games such as Cyberpunk 2077 nearly fill those 12 GB, which adds to their pauses. We expect them to run better with 16 GB or more, but have not tried it.

<!-- games -->
| Game | Result | Resolution | Frame rate |
| :--- | :--- | :--- | :--- |
| **[Hades II](https://danield2g.github.io/Steamroid/hades-ii/)** | 🟢 Playable | 3040 × 1904 | 165+ FPS |
| **[Dead Cells](https://danield2g.github.io/Steamroid/dead-cells/)** | 🟢 Playable | 3040 × 1904 | 165+ FPS |
| **[Castlevania: Belmont's Curse](https://danield2g.github.io/Steamroid/castlevania-belmonts-curse/)** | 🟢 Playable | 1920 × 1080 | 62–130 FPS |
| **[Ghost of Tsushima Director's Cut](https://danield2g.github.io/Steamroid/ghost-of-tsushima/)** | 🟢 Playable | 1920 × 1080 | 30 FPS |
| **[Cyberpunk 2077](https://danield2g.github.io/Steamroid/cyberpunk-2077/)** | 🟠 Playable with stutter | 1920 × 1080 | 30 FPS |
<!-- /games -->

## What you need

| | |
| :--- | :--- |
| **GPU** | Adreno 840, recommended |
| **Processor** | Snapdragon 8 Elite Gen 5, the one we tested |
| **Memory** | 12 GB; more should help large games |
| **System** | Android 12 or later, on an ARM64 device |

The Adreno 840 is the only GPU we have tested. We do not know how games run on other hardware.

## Installing

1. Download the APK from [Releases](https://github.com/DanielD2G/Steamroid/releases) and open it on the device.
2. Sign in to Steam.
3. Install a game and press Play.

An APK that you build yourself has another signature (Android's public test key), so it does not install over the one from Releases, nor the other way round.

## Building

You need the Android SDK, JDK 17, Python 3.10, Rust with the `aarch64-linux-android` target and two NDKs: the one in [tools/ci/toolchains.env](tools/ci/toolchains.env) for the app and 27.3.13750724 for Black.

```sh
git submodule update --init external/Black external/ZeroFG
./gradlew :app:assembleRelease
```

The APK is left in `app/build/outputs/apk/release`. Valve's library and the Visual C++ runtime are not in it: the app downloads them from Valve and Microsoft when they are needed.

## License and credits

Steamroid is [GPL-3.0](LICENSE). Black is distributed under MIT. Steam is a trademark of Valve Corporation; this project is not affiliated with Valve or with the projects below.

Steamroid is a modified version of [DroidDeck](https://github.com/Droid-Deck/DroidDeck) (GPL-3.0), by Kurt Himebauch, MaxsTechReview, The412Banner, xXJSONDeruloXx, LunaDL, maxjivi05 and [the rest of its contributors](https://github.com/Droid-Deck/DroidDeck/graphs/contributors). It started in December 2026 from commit [`9876ba252`](https://github.com/Droid-Deck/DroidDeck/commit/9876ba2526dc8cc2975d35b8586454fa71bc10fd), whose history has the authorship of the code that comes from there. It no longer follows its development and has removed most of what it did. Of what is left:

- The Steam engine (session, library, downloads) derives from `wn-steam-client`, of [WinNative](https://github.com/WinNative-Emu/WinNative) (GPL-3.0-or-later), by maxjivi05 and contributors. Changes are in its [NOTICE](app/src/main/rust/stores/src/steam/NOTICE.md).
- `steamhost`, which loads Valve's library, is based on `bl-steam-host`, of [Bannerlator](https://github.com/The412Banner/Bannerlator), by [@The412Banner](https://github.com/The412Banner), which in turn follows WinNative (GPL-3.0). Changes are in its [NOTICE](app/src/main/cpp/steamhost/NOTICE.md).
- The performance HUD is [FusionHUD](https://github.com/The412Banner/FusionHUD), by [@The412Banner](https://github.com/The412Banner) (GPL-3.0 with an attribution clause), modified. Its CPU, GPU, temperature and battery readings come from the work of [@xXJSONDeruloXx](https://github.com/xXJSONDeruloXx).
- Frame generation uses [ZeroFG](https://github.com/hy300leosquizz-ctrl/ZeroFG), by hy300leosquizz and contributors (Apache-2.0).
- Reading the sign-in that the Linux Steam client kept follows the format documented by [deadlock-api-ingest](https://github.com/deadlock-api/deadlock-api-ingest).
- The artwork of added games can come from [SteamGridDB](https://www.steamgriddb.com).
- Libraries: Jetpack Compose, Coil, Kotlin Coroutines, ZXing and Apache Commons Compress (Apache-2.0), [zstd-jni](https://github.com/luben/zstd-jni) (BSD-2-Clause) and the [Figtree](https://github.com/erikdkennedy/figtree) typeface (OFL-1.1).
