<p align="center">
  <img src="assets/revu-banner.svg" alt="Rivu — your video space, made personal" width="100%">
</p>

# Rivu

Rivu is an independent Android video client for discovering and watching videos, Shorts and live streams. It uses [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor), Kotlin, Jetpack Compose and AndroidX Media3. The GitHub repository retains its existing **revu** name. Android 8.0 or newer is required.

## Rivu 0.6.5 Global Preview

[Download the Global APK](https://github.com/AyoubElarfaoui666/revu/releases/download/v0.6.5-global/Rivu-global-discovery.apk) · [Release notes and checksums](https://github.com/AyoubElarfaoui666/revu/releases/tag/v0.6.5-global) · [Set up background discovery](GLOBAL-DISCOVERY.md)

This debug-signed preview uses `org.rivu.app.global`. It updates the matching Global preview and installs separately from the 0.6.4 Debug and Lite apps. Keep your old installation until you have checked your [profile transfer](PROFILE-TRANSFER.md).

The five tabs keep the selected background without a press flash. Music styles are now in **Settings → Recommendations & AI → Interests**. Choose **Privacy & discovery** to enable scheduled searches and ranking. Android controls when these jobs can run.

The full package includes the optional AI runtime for arm64-v8a and x86_64. Lite omits it. Both start with local recommendations. A debug APK uses `org.rivu.app.debug` by default. The separate Global test package uses `org.rivu.app.global`. The release package uses `org.rivu.app`. Export your profile before switching packages and keep the original installation until you have confirmed the transfer.

## Features

- Browse Home, Subs, Music, Live and Podcasts. Search videos, channels and playlists.
- Watch videos and Shorts, adjust playback quality and speed, use captions when available, and minimize to a floating player.
- Keep subscriptions, history, likes, Watch later and playlists locally, with [profile transfer](PROFILE-TRANSFER.md) and a separate subscriptions import.
- Receive Rivu-branded notifications when locally subscribed channels publish new videos or Shorts. The first check creates a baseline; Android notification permission is required on Android 13 and later. Polling is subject to system scheduling, network availability and provider limits.
- Use Lite recommendations by default or choose one of four optional on-device AI modes. AI model weights are downloaded only with user approval; see [AI model setup](AI_MODEL_SETUP.md).
- Resume an episode, revisit top songs and manage local downloads.
- Continue loading recommendations from multiple sources. Cached Home results can appear while new candidates are retrieved. Available results depend on the provider and are not guaranteed to be unlimited.

When AI is enabled and its models are installed, bounded background preparation may run on validated, unmetered Wi-Fi with battery above 20% and other power and privacy conditions satisfied. Android can defer these jobs. Background searches are controlled separately by the opt-in Smart Discovery setting. See [privacy and network behavior](PRIVACY_AND_LICENSES.md).

## Build and test

Install JDK 17, Android SDK platform 36 and build-tools 36.0.0. Set `ANDROID_HOME` or configure `sdk.dir` in an untracked `local.properties` file. Run the following in the directory containing this README.

```bash
python3 tools/check_locales.py
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:bundleRelease
python3 tools/check_release.py full app/build/outputs/apk/release/app-release-unsigned.apk
```

Copy the full artifacts before running Lite, which uses the same output locations.

```bash
./gradlew -PliteOnly=true :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
python3 tools/check_release.py lite app/build/outputs/apk/release/app-release-unsigned.apk
```

The installable development APK is in `app/build/outputs/apk/debug`. The release APK and bundle are unsigned. The packaging check uses the Android SDK and GNU readelf. Production signing requires the maintainer’s chosen key.

For optional public metadata checks, use `RIVU_LIVE_TEST=1 RIVU_FEED_PROBE=1 ./gradlew :app:testDebugUnitTest --tests '*ExtractorLiveTest' --tests '*ProviderFeedTest'`. Real model tests require `RIVU_HOST_MODELS` pointing to a directory containing the matching model files. Missing model fixtures are reported as skipped. CI does not download model weights. Android tests can replace local data and require a disposable emulator or isolated test installation.

## Privacy and scope

Your subscriptions, library and recommendation signals are local. Public content, thumbnail, search and playback requests still contact YouTube and its delivery providers. Model downloads contact their configured hosts after approval. Rivu does not sync a Google account, post comments, upload videos or play paid/DRM content, and it does not use YouTube's private recommendation algorithm. Extractor results can change or become unavailable upstream.

See the [Global preview guide](GLOBAL-DISCOVERY.md), [privacy and license information](PRIVACY_AND_LICENSES.md), and [third-party notices](docs/third-party-notices.md).

## License

GPL-3.0-or-later; see [LICENSE](LICENSE) and the [third-party notices](docs/third-party-notices.md). Rivu is an independent project and is not affiliated with YouTube or Google.


## Native runtime checks

To rebuild Full's GGUF runtime with the pinned sources, set `ANDROID_NDK_HOME` to NDK r27d and install CMake and Ninja. Run `bash native/build.sh arm64-v8a x86_64`. The Android CMake configuration maps checkout paths to relative names in native diagnostics. The release and source archive checks reject common home directory paths in the bundled runtime.

An optional emulator test checks the two native runtimes and compares the GGUF encoder against the reference vectors. Use an isolated Full Debug installation with the pinned A8M model in the app cache under `encoder-test/`. Pass `-e verifyEncoder true -e class org.rivu.app.LocalRecommendationsTest#bundledRuntimesAndOfflineEncoderParity` to the instrumentation runner. The test uses the local file and never downloads weights.
