# Ondavi Android player and motion polish

Phase 3 · 28 November 2026

[Player and lyrics comparison](overview.jpg) · [Mini-player transition frames](mini-player-motion.jpg)

[Now Playing](now-playing.webp) · [Lyrics](lyrics.webp) · [Queue](queue.webp) · [Compact Now Playing with enlarged text](compact-player.webp) · [Compact Queue](compact-queue.webp)

[Home](home.webp) · [Search](search.webp) · [Library](library.webp) · [Collection detail](collection.webp) · [Settings](settings.webp) · [Downloads](downloads.webp)

- **Player.** The cover and track details occupy the main view. The seek bar, elapsed and remaining time, and transport stay together near the bottom. Shuffle, Repeat, Repeat One, Lyrics and Queue use icons with their action or state exposed to accessibility services. The player, queue and lyrics keep accessible pane names.
- **Lyrics.** The current line brightens and moves into a reading position near the upper third of the lyrics area. Earlier and upcoming lines use distinct tones. Tap a timed line to seek, or scroll to browse and select Follow lyrics. The artwork wash remains visible throughout. Existing sources supply line timestamps where available.
- **Navigation.** Browse pages use a single title and compact actions. Detail and utility screens use their own back bars. The mini-player cover travels between its thumbnail and the full player while Play and Next move between their two positions. Browse scroll position is kept when the player opens.
- **Polish.** Page and sheet entrances use the shared motion timings. Press feedback covers the shared controls and tappable rows. Search uses skeleton rows and a distinct empty or error state. Android’s startup background matches the dark theme.

Apple Music’s player and queue references informed the clear transport row, a compact view switch, and the priority given to artwork. Apple’s lyrics reference shows why a prominent current line and tap-to-seek are useful together. Its browsing references use a single title and let artwork organize discovery. Ondavi uses its own glyphs, palette, queue actions and lyric emphasis. [Playback](https://support.apple.com/guide/iphone/use-the-music-player-controls-iph676daac9b/ios) · [Lyrics](https://support.apple.com/guide/iphone/iphb9bf483aa/ios) · [Queue](https://support.apple.com/guide/iphone/queue-up-your-music-ipha4521ef7d/ios) · [Home and Library](https://support.apple.com/guide/iphone/iph850be8527/ios) · [Search](https://support.apple.com/guide/iphone/iph4b506b24d/ios)
