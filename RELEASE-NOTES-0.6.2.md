# Rivu 0.6.2

- The category selector clips its touch feedback to the rounded tab. Player settings use a narrower sheet with direct access to quality, speed, captions, audio, lock, and listening mode.
- The watch-to-floating-player transition fades the details promptly and carries the most recent video frame across the player-surface handoff.
- Lite recommendations are selected by default in the unified AI-capable build. The AI models remain optional downloads and Lite can be selected again at any time.
- Home and Music continue through source-specific continuation pages. Existing feed rows remain in place while newly found results are appended; cached Home results can appear immediately at startup. Empty or failed sources provide a retry instead of pretending the entire catalog has been exhausted.
- Home and custom feeds continue to obey the chosen freshness window. Shorts and Up next may include older videos. Shorts can find starter channels on a new installation, and a Short opened from elsewhere remains the selected video.
- When AI is selected and its models are installed, Android may prepare newly found cached suggestions in bounded background runs on unmetered Wi-Fi with battery above 20%. Playback, private mode, battery saver, heat, low storage, or foreground browsing can defer this work. Separate Smart Discovery settings govern background searches; selecting AI does not silently enable those searches.
- Channel upload notifications check locally subscribed channels for new videos and Shorts. The first successful check establishes a baseline and does not alert about existing uploads. Android 13 and later require notification permission. Checks rotate through channels in batches and are subject to Android scheduling, network availability, and provider limits, so alerts are not instantaneous.

The app continues to use public extractor results. It cannot guarantee an unlimited supply, bypass upstream restrictions, or reproduce YouTube's private recommendation algorithm. AI model downloads and the associated network/storage costs remain opt-in.
