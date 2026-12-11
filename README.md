<p align="center">
  <img src="assets/revu-banner.svg" alt="Revu — your video space, made personal" width="100%">
</p>

<p align="center">
  An independent Android video client for discovering, watching, and keeping track of the content you enjoy.
</p>

<p align="center">
  <a href="https://developer.android.com/"><img alt="Android 8.0 and newer" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white"></a>
  <a href="https://kotlinlang.org/"><img alt="Built with Kotlin" src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white"></a>
  <a href="LICENSE"><img alt="License: GPL-3.0-or-later" src="https://img.shields.io/badge/License-GPL--3.0--or--later-lightgrey?style=flat-square"></a>
  <a href="https://github.com/AyoubElarfaoui666/revu/actions/workflows/android.yml"><img alt="Android CI" src="https://github.com/AyoubElarfaoui666/revu/actions/workflows/android.yml/badge.svg"></a>
</p>

Revu brings videos, Shorts, live streams, and your library into one native app. It uses [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) to retrieve public YouTube content and [Media3](https://developer.android.com/media/media3) for playback. No Google account or API key is required.

## What you can do

| Explore | Watch | Keep |
| --- | --- | --- |
| Browse Home, subscriptions, music, topics, and active live streams. | Play videos and Shorts, adjust quality and speed, and use the floating player. | Keep local subscriptions, history, likes, playlists, and Watch later. |
| Search videos, channels, playlists, Shorts, and live broadcasts. | Read available comments and explore related videos. | Import subscriptions and export your local library as JSON. |

Recommendations use a small **on-device, content-based model**. Recent watching, searches, likes, saves, follows, and feedback influence the order; Shorts and long videos have separate viewing profiles. This is independent of YouTube's signed-in recommendations, and your local actions do not change a YouTube account.

## Get started

You need **JDK 17**, Android SDK **platform 36**, and **build-tools 36.0.0**. Set `ANDROID_HOME`, or put `sdk.dir=/path/to/Android/Sdk` in an untracked `local.properties` file.

```bash
git clone https://github.com/AyoubElarfaoui666/revu.git
cd revu
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Debug builds use the application ID `org.rivu.app.debug` and display **Revu**. The original `org.rivu.app` namespace and stored data format remain in place for compatibility.

Run the local unit suite with:

```bash
./gradlew :app:testDebugUnitTest
```

Live extractor tests are opt-in because they make network requests:

```bash
RIVU_LIVE_TEST=1 ./gradlew :app:testDebugUnitTest --tests '*ExtractorLiveTest'
```

## How discovery works

Home combines public search results, related videos, and a bounded selection of followed or recently watched creators. Subs lists locally followed channels' uploads; Live includes only items the extractor marks as currently broadcasting. Topic feeds can use matching recent interests. Search refinements such as date, duration, Shorts, and Live operate on loaded pages, so they are not a complete catalog-wide filter.

The local library and recommendation signals stay on your device. Public content requests still go to YouTube through the extractor. Some videos, streams, or metadata may be unavailable because of network conditions, regional restrictions, rate limits, or upstream changes. Live chat, account sync, uploads, posting comments, and paid/DRM content are not supported.

## Built with

**Kotlin** · **Jetpack Compose** · **AndroidX Media3** · **NewPipe Extractor** · **Coil** · **OkHttp**

See the [discovery research](docs/discovery-research-2026-12-10.md), [verification notes](docs/verification-2026-12-11.md), and [third-party notices](docs/third-party-notices.md) for implementation details and limitations.

## License

Revu is distributed under [GPL-3.0-or-later](LICENSE). The project retains its original `org.rivu.app` namespace and includes third-party components listed in the [notices](docs/third-party-notices.md).

Revu is an independent project and is not affiliated with YouTube or Google.
