# Rivu 0.6.3 development build

- Keep the watch screen at its final animated position until it is removed, preventing the brief full-screen flash during the transition to the floating player.
- Make playback settings compact and scrollable in landscape, and show the audio-track row only when there is a choice.
- Search multiple bounded sources for Podcasts and custom feeds and continue those sources independently. Keep recent-only, topic, language, duration, block and mute filters in force.
- Resolve missing spoken-language information for promising custom-feed candidates even while a video is playing. Resolve creator handles when necessary to honor channel-ID exclusions.

This is a debug build. Podcast and custom-feed availability depends on public provider results and on the selected filters; videos with unverified required metadata are not treated as matches. Optional AI downloads and discovery privacy settings are unchanged.
