# Rivu 0.6.4 verification

The checks and APK hashes below describe the original 0.6.4 build, before the debug launcher name was corrected from Rivu Study to Rivu for publication. The published APKs were rebuilt; see the release checksums for their hashes.

## Changes examined

- **Main UI Shorts removal (Shorts still watchable on demand):** Removed the `Shorts` tab from `RivuBottomBar` (now 3 tabs: `Home`, `Open link`, `You`) and removed dead `ShortsShelf` code. Opening Shorts from Channel profiles (`Shorts` tab), Search (`Shorts` filter), Library history, or direct links opens full-screen Shorts with the bottom bar hidden, preserves the back stack (`vm.back()` stops playback and returns to the caller route), applies system bar insets, and supports real Shorts Search pagination via `#shorts` + matching creators' `shorts` channel tabs.
- **Balanced speed + quality suggestions across all feeds:**
  - Instant cached previews per route/custom feed + fast Lite first-paint followed by non-jumping async AI refinement (`refineSuggestedCandidates`) across Home, Music, Live, Podcasts, and Custom feeds.
  - Pull-to-refresh slot rotation (`refreshNonces`) across Home, Music, Live, Podcasts, and Custom feeds.
  - **Home:** Eliminated redundant cold-start searches on personalized feeds, added early progressive publishing on cold Home, rotating multilingual freshness suffixes, and broader non-ASCII script detection.
  - **Subs:** Instant preview cache, engagement/recency prioritized channel fetching (`prioritizedSubscriptions`), handle-to-`UC...` auto-upgrade + avatar refresh, cursor pruning beyond the configured freshness window, and non-blocking partial-failure notices.
  - **Live:** Combines personalized live search queries with rotating followed channels' active `livestreams` tabs, preserves visible feed items during refresh (3-minute refresh skips while scrolling), boosts followed live channels and concurrent-viewer engagement in `HybridRanker`, and relaxes handle eligibility when no channel-ID exclusions exist.
  - **Podcasts & Custom feeds:** Personalized and language-aware `topicDiscoveryQueries` honoring preferred/excluded languages, user topics, and dynamic topics; Arabic definite-article & compound podcast detection; stem/inflection + Arabic `ال` prefix matching in `UserFeed.matches`; custom-feed query vector & semantic anchoring using expanded feed topics rather than Home watch history.
- **Playback reliability & bug fixes:**
  - Separated foreground playback extraction permits (`streamPermits = Semaphore(3)`) from background enrichment/preview/prefetch (`metadataPermits = Semaphore(2)`) with a transient `IOException` retry for foreground playback.
  - Fixed `PlaybackService` 1-fallback limit so ExoPlayer steps cleanly through up to 6 candidates (including alternate audio codecs/streams in `PlaybackSources`), expands recoverable error codes (`2000..5999`), refreshes expired 403/410 URLs intelligently, canonicalizes `mediaId`, and stops reallocating `PlaybackSources` on every track change.
  - Fixed `Open link` dialog parsing (`extractYoutubeLink`), VPN-over-Wi-Fi network probing (`ModelFiles.kt`), O(N*M)→O(N) impression lookup in `HybridRanker`, O(N²) Subscriptions index lookup in `RivuApp.kt`, `recheck()` no-op publishing, `VideoThumbnail` coroutine gating, `WatchScreen` canonical URL checks, and pre-existing `UnsafeOptInUsageError` lint failure.

## Build and tests

- **Full AI-capable debug APK:** `org.rivu.app.debug`, version `0.6.4`, version code `13` (`45,196,828` bytes, SHA-256 `e2b041a9ab44fa49beb11a5d916bfb73446d64833d8943b74d56e4f8251be78b`). Signed with the same local debug certificate as `0.6.3` (SHA-256 `aafd3b3bb8b582ef393bdc84ea3fa186de43967cbe3e6963c68e69202a1b0835`).
- **Lite-only debug APK (`-PliteOnly=true`):** `19,620,661` bytes (SHA-256 `7355a4d536934172b0290e8202ce5c22c9760cc8ecd552b8fcb0d06167fbf270`), passes JVM unit suite with zero AI native libraries.
- **Offline JVM unit suite (`./gradlew :app:testDebugUnitTest --offline --max-workers=2`):** `125` total, `119` passed, `6` opt-in skipped, `0` failures, `0` errors.
- **Android Lint (`./gradlew :app:lintDebug --offline --max-workers=2`):** Passed with `0` errors.
- **Opt-in live YouTube extraction (`RIVU_LIVE_TEST=1` `ExtractorLiveTest`):** `6/6` passed, including `liveSearchShorts` (`total=68, shorts=68` playable Shorts), `liveSearch` (`combined=0, separate=16, hls=true`), `liveChannel`, `liveBroadcast`, `discoveryPagesOnlyContainActiveBroadcasts`, and `shortsDiscovery`.
- **Android 15 `x86_64` emulator (`rivu-test`, `1080x2400 @ 450 dpi`):**
  - In-place upgrade verified: `0.6.3` (`versionCode=12`) → `0.6.4` (`versionCode=13`) installed via `adb install -r` without uninstalling or clearing app data.
  - Full core instrumentation suite: `52/52` passed (`67.4 s`, 0 failures) — including `MainUiAndShortsFlowTest`, `ChannelUploadNotificationTest`, `LandscapePlayerSettingsTest`, `PlayerOptionsJourneyTest`, `FloatingPlayerJourneyTest`, `PlaybackRecoveryTest`, `LibraryJourneyTest`, `LibraryRecoveryTest`, `SettingsAndFiltersTest`, `AllModesAndFeedAndroidTest`, `CaptionTracksTest`, `DiscoveryPersistenceTest`, `DiscoverySearchTest`, `LocalRecommendationsTest`, and `ExperienceJourneyTest`.
  - Live `TopicFeedsLiveTest` (`-e liveTopicFeed true`): `1/1` passed (`30.1 s`) — live Podcasts loaded and played while a custom Science feed loaded concurrently.
  - Live `PlaybackJourneyTest` (`-e livePlayback true`): `4/4` passed (`98.1 s`) — retry preserving rendered view/position, live stream playback, background audio playback, and live HLS playback.
  - Live `WatchInteractionTest` (`-e livePlayback true`): `1/1` passed (`26.1 s`) — live watch playback, Up Next continuation pagination, controls auto-hide, compact settings sheet, landscape fullscreen, swipe-to-mini-player preserving playback & player instance, re-expand, and close.
  - Live `ExperienceJourneyTest` (`-e livePlayback true`): `3/3` passed (`19.3 s`).
  - Logcat verified `0` `FATAL EXCEPTION` or `ANR` events in `org.rivu.app.debug`.
  - Dark-mode portrait Home screenshot (`reference/rivu-0.6.4-home-phone.png`) confirmed the 3-tab bottom bar (`Home`, `Open link`, `You`), top tabs (`+ | Home | Subs | Music | Live | Podcasts`), and live loaded cards with no Shorts tab or shelf.

## Limitations

No physical Redmi phone was connected during this session. Physical ARM64 device checks (in-place upgrade on the Redmi, real-world playback soak, optional local AI model downloads/benchmarks on ARM64, thermals, VPN/cellular transitions, real upload notifications, and multi-locale RTL visual polish) remain unverified.
