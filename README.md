<p align="center">
  <img src="assets/revu-banner.svg" alt="Revu — your video space, made personal" width="100%">
</p>

# Rivu

Rivu is an independent Android video client for discovering and watching videos, Shorts and live streams. It uses [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor), Kotlin, Jetpack Compose and AndroidX Media3. The GitHub repository retains its existing **revu** name. Android 8.0 or newer is required.

## Download

[Rivu 0.6.4 preview](https://github.com/AyoubElarfaoui666/revu/releases/tag/v0.6.4) includes two installable debug APKs: the standard AI-capable build and the smaller Lite-only build. Both appear as **Rivu** and install as `org.rivu.app.debug`. They are development builds, not release-signed production apps. Android only permits in-place updates from APKs signed with the same key. The standard build supports `arm64-v8a` and `x86_64`; AI models are optional downloads.

## Features

- Browse Home, subscriptions, Music, live videos and topics; search videos, channels and playlists.
- Watch videos and Shorts, adjust playback quality and speed, use captions when available, and minimize to a floating player.
- Keep subscriptions, history, likes, Watch later and playlists locally, with JSON library import and export.
- Receive Rivu-branded notifications when locally subscribed channels publish new videos or Shorts. The first check creates a baseline; Android notification permission is required on Android 13 and later. Polling is subject to system scheduling, network availability and provider limits.
- Use Lite recommendations by default or choose one of four optional on-device AI modes. AI model weights are downloaded only with user approval; see [AI model setup](AI_MODEL_SETUP.md).
- Continue loading recommendations from multiple sources. Cached Home results can appear while new candidates are retrieved. Available results depend on the provider and are not guaranteed to be unlimited.

When AI is enabled and its models are installed, bounded background preparation may run on validated, unmetered Wi-Fi with battery above 20% and other power and privacy conditions satisfied. Android can defer these jobs. Background searches are controlled separately by the opt-in Smart Discovery setting. See [privacy and network behavior](PRIVACY_AND_LICENSES.md).

## Build and test

Install JDK 17, Android SDK platform 36 and build-tools 36.0.0. Set `ANDROID_HOME`, or configure `sdk.dir` in an untracked `local.properties` file.

```bash
git clone https://github.com/AyoubElarfaoui666/revu.git
cd revu
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Live extractor tests are opt-in using `RIVU_LIVE_TEST=1`; real model tests require `RIVU_HOST_MODELS` pointing to a directory containing the matching model files. CI does not download optional AI weights. For the original 0.6.4 build, JVM tests, Android lint, Android 15 emulator tests and live playback checks passed. Physical-phone verification, AI performance and a real new-upload notification remain to be checked. See [0.6.4 verification](VERIFICATION-0.6.4.md) for details.

## Privacy and scope

Your subscriptions, library and recommendation signals are local. Public content, thumbnail, search and playback requests still contact YouTube and its delivery providers. Model downloads contact their configured hosts after approval. Rivu does not sync a Google account, post comments, upload videos or play paid/DRM content, and it does not use YouTube's private recommendation algorithm. Extractor results can change or become unavailable upstream.

See the [0.6.4 release notes](RELEASE-NOTES-0.6.4.md), [privacy and license information](PRIVACY_AND_LICENSES.md), and [third-party notices](docs/third-party-notices.md).

## License

GPL-3.0-or-later; see [LICENSE](LICENSE) and the [third-party notices](docs/third-party-notices.md). Rivu is an independent project and is not affiliated with YouTube or Google.
