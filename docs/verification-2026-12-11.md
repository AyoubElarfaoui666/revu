# Discovery verification — December 11, 2026

## Automated checks

- Debug app and Android test APK build successfully. The standard unit run passed 52 tests; five opt-in network tests were skipped in that run. A separate opt-in run passed all five network tests, including public search and pagination, channel and Shorts discovery, a playable broadcast, and first/continuation Live pages.
- The Android 15 emulator run reported 10 tests with no failures; one live-Short preloading test was skipped by its opt-in condition. It covered search filter application and clearing, selected-channel visibility, local persistence, settings, and navigation.
- On the connected Android 16 phone, the three deterministic search and persistence tests passed. An additional opt-in playback test also passed: the next Short was prepared, played after advancing, and stopped when leaving Shorts. The installation was isolated as `org.rivu.app.debug`, with a separate local library from existing Rivu installations.

## Physical phone observations

- NASA channel search showed circular portraits. Following NASA produced its latest uploads in Subs; the Home feed subsequently included NASA candidates. Music displayed music videos.
- The Live feed showed active broadcasts including the followed NASA channel. Opening one reached its first frame; a single observed run took about 4.9 seconds from playback request to first frame.
- A combined Videos, under-three-minute, past-month and newest filter displayed matching results; clearing the filters restored mixed results. Live search showed broadcasts marked LIVE, and the Shorts search returned short-form items.
- A Short played, the local Like state changed, and a swipe advanced the pager. The UI showed the existing local subscription after creator metadata resolved.
- Six slow feed swipes and reverse swipes completed without a crash. In that one run, Android `gfxinfo` reported 1,150 frames and seven janky frames after resetting its counters. A cold launch reported approximately 2.0 seconds. These are observations on one device and workload, not a controlled comparison or a guarantee of performance.

The public extractor can encounter network failures, rate limits, restrictions, missing metadata, or upstream changes. Search refinements that operate on loaded pages cannot promise complete catalog results. Ranking uses only local Rivu activity, not an authenticated YouTube account.
