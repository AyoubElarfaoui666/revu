# Rivu Global preview · December 31, 2026

This debug-signed Android preview uses `org.rivu.app.global`, version 0.6.5 (14). It supports arm64-v8a and x86_64 devices running Android 8.0 or newer.

## Using the update

Install the Global APK over the matching Global preview. If Android rejects the update, keep the installed app and export your profile before changing packages. Profile exports contain private information.

- The top bar shows one persistent selected pill. Pressing a tab does not add another background. Music goes directly to tracks or the existing top songs playlist.
- You → Settings → Recommendations & AI → Interests still lets you choose music styles. The Music ranker also learns from eligible tracks, likes and listening history. A new profile starts with language and region settings, without a particular listener’s favorite artists.
- Under **Privacy & discovery**, switch on **Allow background discovery**. For general searches across sections, also enable **Search YouTube for general videos, music, live streams and podcasts in my languages**. Leave **Refresh subscriptions** on for followed channels. Choose personal search topics explicitly. Each setting is stored on that device.
- For neural scoring, choose an installed model under **AI models**. Model files are optional and are not bundled. Rivu uses the local behavior and text ranker when neural inference is unavailable or delayed.
- New schedules default to hourly. Existing choices, including manual-only, remain in place. The app requests a catch-up check after leaving if a refresh is due. WorkManager can delay or skip runs. Battery, storage, connectivity, playback, quiet hours, data limits and privacy settings apply. The default is unmetered Wi-Fi. Public searches slow to daily after two days of inactivity. A force-stop suspends work until the app is started again.

## How the feeds work

The worker saves one on-device snapshot with separate filtered results per tab. Home prioritizes recent, relevant uploads. Subs keeps followed uploads in date order. Music checks for actual songs, removes duplicate recordings and spaces artists. Live prioritizes followed streams and expires observations after five minutes. Podcasts requires episode evidence and at least ten minutes of duration. A video can qualify for more than one section.

General searches rotate through built-in phrases in eligible languages. If personal topic search is enabled, an approved phrase may also narrow Live and Podcasts. Public searches do not send raw history or inferred artist names. Network requests still reveal terms, language, region and requested channels to the provider.

One model verification is shared across each background search run. Neural scoring uses a bounded shortlist, with separate anchors for each destination. A second, local preparation task cycles through cached Home, Music and Podcasts candidates. It skips expired live data and does not change subscription chronology.

## Building

With JDK 17 and Android SDK 36 installed, run `./gradlew -PrivuDebugSuffix=.global :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug`. Local ONNX tests use the optional RIVU_HOST_MODELS directory. The opt-in RIVU_FEED_PROBE diagnostic checks public metadata.
