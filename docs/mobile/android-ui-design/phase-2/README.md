# Ondavi Android screen redesign

Phase 2 · 28 November 2026

![Before and after for Home, Album and Now Playing](overview.jpg)

[Before and after gallery](gallery.html) · [Phase 0 audit](../../android-ui-audit/README.md) · [Phase 1 design system](../phase-1/README.md)

| Area | Changes |
| --- | --- |
| Home and Offline Home | Recent covers and the first discovery shelf precede Last 7 days. Offline Home shows Play downloads and Continue listening alongside the network state. |
| Library and collections | Liked Songs, Listening History and Downloads stay visible at the top. New playlist and Import playlist sit together. The collection detail gives artwork, the title and playback actions the same hierarchy across collections. Open audio has a visible label on Library and on local-only Home. |
| Search and catalog | Search keeps the existing submit, filters, recents and Show all actions. Album and playlist details give the cover more space, keep an artwork-tinted title visible while scrolling, and retain Play all, Shuffle, Add to queue, and the library and download controls. Artist, song, mood and discography views use the same system. |
| Now Playing, lyrics and Queue | The track’s cover colors reach behind the full player. Seek, elapsed and remaining time, and transport sit together on glass. Lyrics and Queue stay in reach in the lower bar. Queue has its own view with Clear upcoming, Clear queue, track actions and drag handles. The active lyric has a clear visual highlight. Signed-in listeners can open Devices from the player. |
| Mini player and navigation | Both local and remote mini players use the same floating glass bar and keep independent Play and Next controls. The main header gives Account, Settings and the system audio picker a direct route. |
| Settings and utility screens | Settings groups playback, offline and cache controls, with a Downloads shortcut. Downloads leads with saved music. Account presents sync, export and account actions in separate panels. Playlist import gives matching progress and review distinct layouts. Connect and Android updates use the same typography, buttons, and status treatments. |

The visuals use the same playback, account, download and catalog data as the existing screens. The post-upgrade dialog, signed-in account states, and remote device views are also shown with isolated emulator sample data.

Both APK variants built and passed lint. All 33 existing Android instrumented tests passed on the API 37 emulator. Smoke checks covered playback, lyrics and Queue, quick and submitted Search, album scrolling, the Settings return path from Downloads, Offline Home, and public playlist import through review.

The `0.7.0-dev` preview was installed in place on the Galaxy S25. Phase 3 covers the mini-player expansion, screen transitions, reduced motion, the Android launch surface, and remaining layout and accessibility checks. Physical layout and performance verification is pending.
