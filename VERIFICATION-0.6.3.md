# Rivu 0.6.3 verification

## Changes examined

The supplied 30 fps recording showed the watch screen reappearing for four frames at the end of the drag-to-mini-player transition. The player kept its last animated position until the outgoing watch composition was disposed, then its progress was reset. The landscape player settings now have a bounded height and a scrollable list.

Podcast and custom-feed discovery uses multiple bounded public searches with independent continuation pages. Strict freshness, topic, language, duration, block, mute and other existing filters remain active. Unknown spoken language is resolved for a bounded set of likely custom-feed candidates even while playback is active. Creator handles are resolved when ID-based exclusions require it.

## Build and tests

- Android debug APK: `org.rivu.app.debug`, version `0.6.3`, version code `12`. It is signed with the same local debug certificate as the supplied 0.6.2 APK.
- `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --offline --max-workers=2`: passed. JVM suite: 116 tests, 111 passed, five optional tests skipped, no failures.
- A clean build of the GitHub publication checkout passed the JVM suite with 109 passed, seven optional tests skipped and no failures, and passed the same 11 Android emulator checks. Its generated APK was not byte-identical to the previously tested APK; the release includes the previously tested APK.
- Android 15 x86_64 emulator at 450 dpi: 10/10 targeted tests passed across landscape settings, floating player gestures, player options and playback recovery. The recovery fixture rendered video, selected audio and advanced after a broken HLS source fell back.
- A separate emulator screen recording of the drag transition did not show the full watch screen reappearing. The emulator recording averaged about 10 fps, so a higher-frame-rate physical-phone check is still needed for a brief flash.
- Live provider test: Podcasts loaded, a podcast rendered and played, and a custom science feed loaded while playback continued (1/1 test). This depends on the provider and network and does not guarantee results for every topic, language, time window or region.
- The final APK was installed over the 0.6.2 debug build on the emulator without uninstalling or clearing app data. No physical phone was connected.

The Android emulator is not a substitute for a visual and sustained-playback check on the target Redmi phone. Optional AI model downloads, physical-device thermals, every language/region, and real channel-upload notifications were outside this targeted verification.
