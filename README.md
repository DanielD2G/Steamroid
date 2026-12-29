# <img src="app/src/main/res/drawable-nodpi/logo.png" width="44" height="44" align="absmiddle" alt=""> Steamroid

Steamroid opens your Steam library on Android and runs the Windows games with [Black](https://github.com/DanielD2G/black). It is an ordinary Android app: it installs no Linux system, no Proton and no Steam desktop client.

- Signs in to Steam with the QR code or with an account name and password, installs and updates games, and keeps saves in step with Steam's cloud.
- Also opens Windows games that you add from a folder.

It needs Android 12 or later and an ARM64 device.

## Installing

Download the APK from [Releases](https://github.com/DanielD2G/Steamroid/releases) and open it on the device. An APK that you build yourself is signed with Android's public test key, so neither installs over the other.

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
