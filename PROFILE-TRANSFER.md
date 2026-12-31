# Rivu profile transfer

Use the APK that matches your installation. Rivu-global-discovery.apk updates org.rivu.app.global. Rivu-debug.apk updates org.rivu.app.debug. They use separate Android app storage. The Global preview is a debug build of 0.6.5 (14). Updates require a matching signing certificate. Keep the current installation and its data if Android reports a signature conflict.

## Move your profile

1. On the source device, open You → Settings → Your data → Export profile. Read the privacy notice and pick a safe location. The JSON is **unencrypted** and contains private history. Use a trusted transfer method and delete unneeded copies.
2. On the receiving device, export its current profile if you want a way back. Open You → Settings → Your data → Restore profile, select the JSON, and review the item counts.
3. Choose whether to re-enable any previously active Smart Discovery and notification settings. Android permissions remain under your control. Confirm Replace profile to replace the current library and learned preferences. Cancel leaves the profile unchanged.
4. Check Continue watching, likes, subscriptions and recommendation settings. Install any missing AI models through Recommendations & AI. In Downloads, tap a reference from the other device to choose a new download.

For a non-destructive subscriptions merge, use Import subscriptions only with a NewPipe or Rivu subscriptions JSON under 2 MB.

## Data included

- Watch history, likes, Watch later, subscriptions, playlists, searches, custom feeds, region, appearance, autoplay and preview settings.
- Playback positions, watch coverage and intervals, replay and listen counts, skips, dismissals, hidden or muted items, blocks, boosts and impression counts.
- Personalization, private and paused states, allowed actions and training queries, topics, languages, music seeds, AI mode, model Wi-Fi preference, Smart Discovery options and notification preference.
- Download references. Existing local download entries stay on the destination. No source file URIs or download jobs are restored.
- A readable snapshot of inferred topics, podcast subjects and languages under insights. Rivu recalculates these from the imported signals. Model weights, temporary embeddings, cached scores and images, provider responses, usage counters and OS permissions are device-specific. App language follows Android settings.

The portable JSON uses format org.rivu.profile, transferVersion 1 and library schemaVersion 6. Size limit is 16 MiB, with additional nesting and entry limits. Restore also accepts complete schema 6 exports from the previous global preview. Older exports lack positions and background options. They cannot recover information that was never saved. Malformed or unsupported files should be rejected before confirmation. A profile restore replaces library data, it does not merge profiles.
