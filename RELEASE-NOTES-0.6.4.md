# Rivu 0.6.4 preview

- Correct the launcher name in both debug builds to **Rivu**.

- Remove the Shorts tab and shelf from the main page so the bottom bar shows `Home`, `Open link`, and `You`. Shorts remain fully watchable from channel profiles (`Shorts` tab), Search (`Shorts` filter with real Shorts pagination), Library history, and direct links, with clean back navigation and inset-aware full-screen playback.
- Improve suggestion speed and quality across Home, Subs, Live, Podcasts, Custom feeds, Music, and Up Next: instant per-feed previews, fast Lite first-paint with non-jumping async AI refinement, pull-to-refresh rotation, prioritized Subscriptions with handle-to-channel auto-upgrade, personalized Live (including followed live channels) without blanking on refresh, language-aware personalized Podcasts and Custom feeds, Arabic/stem topic matching, and isolated topic anchoring for Custom feeds.
- Strengthen video playback reliability: prioritize foreground playback extraction ahead of background enrichment, step through up to 6 fallback stream candidates (including alternate audio codecs/streams), recover cleanly from expired 403/410 stream URLs and audio-track errors, and fix canonical video ID tracking.
- Fix additional bugs and performance issues: flexible `Open link` URL extraction, VPN-over-Wi-Fi connectivity checks, Up Next continuation stability, O(N) ranker impression lookup, Compose list recomposition/scroll optimizations, and zero Android Lint errors.

This is a debug build signed with the same local debug certificate as `0.6.3` for in-place updates. All strict freshness, topic, language, block, mute, and opt-in AI privacy defaults remain preserved.
