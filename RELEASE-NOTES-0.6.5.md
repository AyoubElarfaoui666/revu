# Rivu 0.6.5 Global Preview

Install **Rivu-global-discovery.apk** on Android 8.0 or newer (arm64-v8a or x86_64). This is a debug-signed preview, version code 14.

**Upgrading from Global** — Install over your existing `org.rivu.app.global` preview if the signing certificate matches.

**Coming from 0.6.4 Debug or Lite** — Global installs separately. Keep your original app until you have checked your library. [Profile transfer](https://github.com/AyoubElarfaoui666/revu/blob/v0.6.5-global/PROFILE-TRANSFER.md) supports a Rivu export when available. Treat exported profiles as private files.

## What changed

- The top bar keeps the selected tab highlighted without a flash when you tap it.
- Music opens directly to songs or your Top Songs playlist. Saved styles still guide recommendations. Edit them under **Settings → Recommendations & AI → Interests**.
- Starter topics and searches adapt to language and region. Home, Subs, Music, Live and Podcasts each apply their own filters. Subs stays in upload order, and Live prioritizes followed channels.
- Smart Discovery can prepare all five sections while Rivu is closed. A due search takes priority over rescoring cached results when you leave the app.

## Enable background refresh

Open **You → Settings → Recommendations & AI → Privacy & discovery**. Enable **Allow background discovery** and the general YouTube search option. Keep subscription refresh enabled for followed channels. You can approve personal search topics separately.

Android schedules the work and can delay it. A force-stop suspends jobs until the app is opened again. Neural ranking requires optional models under **AI models**. The APK includes the runtime and starts with local ranking. [Setup and privacy details](https://github.com/AyoubElarfaoui666/revu/blob/v0.6.5-global/GLOBAL-DISCOVERY.md)

## Checks and limitations

179 JVM tests passed, with seven optional network tests skipped. Six Android 15 emulator tests passed. A scheduled run with a synthetic profile and local models returned results for all five feeds while the launcher was in front. Physical phone testing remains open. Some videos may prompt for sign-in or fail to play depending on the provider and network.

Use **SHA256SUMS** to verify the APK and the attached source ZIP.
