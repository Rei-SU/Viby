# Ondavi Android progress

The Android preview uses the project’s shared `0.7.0` version with a `-dev` suffix. The preview began on `feat/mobile-app` and was tested on an Android Studio emulator and a Galaxy S25. The current release build plays local audio. The network catalog and resolver are available in the developer preview while the release distribution decision remains open. [Project version](../../desktop/package.json) · [Android architecture and release plan](android-architecture.md)

Update this document after each completed Android task. Record what changed, which checks passed on each device, and the remaining work. Keep implementation and verification statuses distinct and tie them to source files where practical.

## Implemented

| Area | Progress and evidence |
| --- | --- |
| Windows tooling and preview | Android Studio, Gradle with the bundled Java runtime, emulator, USB debugging, and APK installs are working. The app derives its version and version code from the shared version in the desktop package manifest. [Android build configuration](../../mobile/app/build.gradle.kts) |
| Player and queue | Native background and lock-screen playback, media session controls, shuffle and repeat, queue restoration paused with the previous track and position, local audio, Best and Data Saver quality, and queue actions. Swiping Ondavi out of Recents stops playback. Drag handles work in normal and shuffled playback. [Playback service](../../mobile/app/src/main/java/space/ondavi/android/PlaybackService.kt) · [Queue](../../mobile/app/src/main/java/space/ondavi/android/PlaybackQueue.kt) |
| Playback and cover caches | Streamed audio uses a 256 MiB disk cache keyed by recording ID and quality. Completed downloads take priority, fully cached streams can replay offline, and playback retries a failed saved source once with a fresh stream while online. Covers share a 32 MiB memory cache and a 64 MiB disk cache across scrolling lists, Now Playing and system media controls. [Audio source selection](../../mobile/app/src/main/java/space/ondavi/android/PlaybackMediaSource.kt) · [Artwork loader](../../mobile/app/src/main/java/space/ondavi/android/ArtworkLoader.kt) |
| Library and listening | Liked Songs, saved albums, editable and ordered local playlists, listening history, recently played, and seven-day listening time, track and play counts, top artists, and busiest day. Listening history records actual playback time. [Local library](../../mobile/app/src/main/java/space/ondavi/android/LocalLibrary.kt) · [Listening history](../../mobile/app/src/main/java/space/ondavi/android/ListeningHistory.kt) |
| Accounts and library sync | Optional sign-in uses the same Supabase project, account IDs, library records and sync API as desktop. Room imports the previous JSON library, can adopt it into the first account once, and stores later accounts and their playback sessions separately. A durable outbox syncs library changes and shared settings. The Account screen provides sign-in, recovery, conflict review, export and deletion. [Account coordinator](../../mobile/app/src/main/java/space/ondavi/android/AccountCoordinator.kt) · [Sync engine](../../mobile/app/src/main/java/space/ondavi/android/AccountSyncEngine.kt) |
| Connect | Android joins the desktop app's private device channel. The Devices screen offers remote controls, seek, mirrored lyrics and handoffs whose receiver claims playback after it starts. [Android Connect](../../mobile/app/src/main/java/space/ondavi/android/ConnectCoordinator.kt) · [Desktop Connect contract](../../desktop/src/shared/connect.ts) |
| Release and updates | Android has a separate build workflow, a manual APK signing workflow, release notes from Android tags, and in-app update checks. APK updates verify the checksum, package and signing identity before opening the system installer. [Release workflow](../../.github/workflows/android-release.yml) · [Update client](../../mobile/app/src/main/java/space/ondavi/android/AndroidUpdateClient.kt) |
| Catalog | Song, artist, album, and playlist search and browsing. Catalog releases preserve track order, artwork and navigable artist credits. Artist pages show top songs, popular releases, and complete discographies in list or grid with album and single filters. [Catalog UI](../../mobile/app/src/main/java/space/ondavi/android/CatalogScreen.kt) · [Catalog provider](../../mobile/app/src/debug/java/space/ondavi/android/YouTubeMusicCatalog.kt) |
| Downloads | Songs, albums, catalog playlists, and catalog tracks in local playlists can be saved, including Liked Songs. Transfers support progress, pause, cancellation, retry, unmetered-only mode, shared stored audio, and offline playback. Bounded transfer requests resolved the S25 download slowdown in user testing. [Download manager](../../mobile/app/src/main/java/space/ondavi/android/OfflineDownloads.kt) · [Transfer source](../../mobile/app/src/main/java/space/ondavi/android/DownloadRangeSource.kt) |
| Lyrics and Song Details | Synced lyrics with tap-to-seek, plain fallback and caching alongside downloads. Song Details shows related tracks and links to the release and credited artists. [Lyrics](../../mobile/app/src/main/java/space/ondavi/android/LyricsRepository.kt) · [Song Details](../../mobile/app/src/main/java/space/ondavi/android/TrackDetailsScreen.kt) |
| Discovery and player actions | Live Home shelves, trending and mood browsing, Start radio, autoplay settings, artist-wide Play all with on-demand release loading, and bulk Play next and Add all to playlist. [Discovery](../../mobile/app/src/main/java/space/ondavi/android/DiscoveryViews.kt) · [Playback continuation](../../mobile/app/src/main/java/space/ondavi/android/RadioAutoplay.kt) |
| Offline mode | A persisted Settings switch and automatic detection of a lost internet connection. Offline Home offers downloaded songs, recent saved plays, albums and playlists, all-download playback, and a route to manage downloads. Manual Offline mode pauses transfers independently of the download pause setting. Downloaded tracks and local files remain playable. [Network state](../../mobile/app/src/main/java/space/ondavi/android/NetworkMode.kt) · [Offline Home](../../mobile/app/src/main/java/space/ondavi/android/OfflineHome.kt) |
| Playlist import | Paste a public playlist link or share it to Ondavi from Android. The preview supports Spotify, Apple Music, Deezer, YouTube Music, and SoundCloud. The review keeps source order, requires an explicit choice for uncertain matches, and saves the confirmed songs as a local playlist. Like desktop, it keeps the first occurrence of each recording. A preview notice appears when a service only provides part of a playlist. [Android import UI](../../mobile/app/src/main/java/space/ondavi/android/PlaylistImportScreen.kt) · [Matching](../../mobile/app/src/main/java/space/ondavi/android/PlaylistImport.kt) · [Provider adapters](../../mobile/app/src/debug/java/space/ondavi/android/PublicPlaylistSources.kt) |

## Remaining

| Priority | Work |
| --- | --- |
| Next · Account and library sync verification | Desktop library transfer to Android passed on the Galaxy S25. Use an isolated Supabase project to verify Android-to-desktop edits, concurrent changes, recovery, sign-out, account changes, export and deletion. The migration that retains deletions for long-offline clients passed local PostgreSQL checks and still needs deployment. [Architecture](android-architecture.md#local-library-and-desktop-interoperability) |
| Connect UX · Deferred | Make the direction of each handoff clearer across Android and desktop. Improve feedback while the receiving device starts playback and when a device is unavailable or the transfer fails. [Connect contract](../../desktop/src/shared/connect.ts) |
| Signed-out device verification | Check playlist reordering and scrolling on long lists, notification and lock-screen artwork, metered networks, storage pressure, and process death on physical devices. Basic lock-screen controls, Bluetooth playback, headset controls and automatic Offline mode passed on the Galaxy S25. [Architecture](android-architecture.md#implementation-and-release) |
| Visual design | The expanded player, Home, Search, Library and Settings have updated previews. Catalog detail and utility screens still need a visual follow-up. Final physical-device review, performance and accessibility checks remain. [Browse preview](android-ui-design/browse-review/README.md) · [Player preview](android-ui-design/player-review/README.md) |
| Public release | Resolve which network catalog and audio resolver can ship. Verify clean installs, data retention across signed upgrades and the hosted update flow with the intended signing identity before publishing an APK. [Release plan](android-architecture.md#implementation-and-release) |

Android uses in-queue drag handles and **Play next** or **Add to queue** from other screens. These work with the phone’s separate browsing and queue screens. Desktop tray, launch-at-login, taskbar controls, and integration with the local Discord desktop app are platform-specific. Android covers system playback controls through Media3. Android release notes and update behavior are part of release work.

## Signed-out parity audit

Reviewed all 196 commits through `main` at `5bebb27` and verified that the remote main branch points to the same commit. The desktop lineage places song and release action menus in `0.5.7`, accounts and Connect in `0.6.0`, and the Ondavi rebrand in `0.7.0`. The gaps below come from comparing that history and main's shipped code with the Android preview source. [Desktop test map](../desktop/TESTING.md)

| Area | Source comparison |
| --- | --- |
| Playback caching and recovery | Android has bounded streamed-audio caching, fresh-stream recovery, provider cooldown, a **Clear playback cache** control and sequential next-track URL prefetch on unmetered networks. A verified audio/video alias can reuse an existing download or a complete cache entry at the matching quality. The tests cover cache clearing and quality-safe reuse. Provider behavior and prefetch on physical networks still need coverage. Desktop commits `0a75b99`, `c36d2a4`, `395b950`. [Android playback source](../../mobile/app/src/main/java/space/ondavi/android/PlaybackMediaSource.kt) |
| Offline artwork | Downloaded song and collection covers are stored separately from the shared cache, backfilled for older downloads, and retained while a completed download owns them. Lock-screen presentation still needs a physical-device check. Desktop commits `2059183`, `622601f`, `46f5739`. [Android download artwork](../../mobile/app/src/main/java/space/ondavi/android/DownloadedArtwork.kt) · [Android media session](../../mobile/app/src/main/java/space/ondavi/android/PlaybackService.kt) |
| Recording and release navigation | Android retains name-only featured credits and searches for an exact artist on tap. Song titles open the corresponding album at the verified row when available and fall back to Song Details. Equivalent matches check recording title, artist, and duration. Desktop commits `ebd5a36`, `b8ebd5f`, `078d455`, `1af8ed9`. [Android recording matching](../../mobile/app/src/main/java/space/ondavi/android/CatalogNavigation.kt) |
| Search and actions | Android has mixed **All** results, recent searches, quick results while typing, direct actions on release results, and search in the playlist picker. Submitted song rows play in the result list. The top result and quick results play a single song. Desktop commits `3dc48a8`, `28f8799`, `074f9b8`. [Android search](../../mobile/app/src/main/java/space/ondavi/android/CatalogScreen.kt) |
| Queue and playlist checks | Android provides **Clear queue** and **Clear upcoming**, plus search in **Add to playlist**. Android uses in-queue dragging and playlist move controls with lazy rows. The upgrade checks preserved stored order for long playlists. Scrolling and reordering a long playlist through the UI and the physical-device playback matrix still need dedicated checks. Desktop commits `c30668d`, `bffc0d4`, `bf69f3e`. [Android queue](../../mobile/app/src/main/java/space/ondavi/android/PlaybackQueue.kt) · [Android library UI](../../mobile/app/src/main/java/space/ondavi/android/LibraryScreen.kt) |
| Android release follow-up | The release build has update checking and **What's New**. The first-upgrade case has automated coverage. The signed install and upgrade still need a device check against release artifacts. Desktop commits `88b264a`, `95b2036`, `0440baf`. [Desktop release checks](../desktop/TESTING.md) |

## Verification log

### 2026-11-28 · Home, Search, Library and Settings redesign

- Home opens with a wide discovery shelf when available. Search has an inline submit button, filled result filters and a two-row Moods and genres rail. Mood cards on both tabs open their catalog pages.
- Library groups its shortcuts, adds illustrated New playlist and Import playlist tiles, and presents playlists in a two-column artwork grid. Settings has icon-led rows, switches and a segmented audio quality selector.
- On the API 37 emulator, verified featured discovery on cold launch, mood navigation, search submission, both playlist entry points, changing audio quality, and the Settings route to Downloads. The quality choices remained accessible at 140% text size. [Browse screenshots](android-ui-design/browse-review/README.md)
- Debug and release builds and lint passed. All 33 Android instrumented tests passed on the emulator. The redesigned `0.7.0-dev` preview was installed in place on the Galaxy S25 and the installed version was verified. Physical-device visual review remains.

### 2026-11-28 · Expanded player redesign preview

- The cover now has its own stage. An artwork-derived backdrop continues behind the full player, lyrics and queue. All three views share the same controls, including seeking, transport, shuffle and repeat. Lyrics has larger timed lines and soft fades at the edges.
- Both APK variants built. The Android instrumented suite passed all 33 tests on the emulator. Smoke checks covered switching views during playback, manual lyric scroll, Follow lyrics, tap-to-seek, and all shuffle and repeat states. The S25 was disconnected at the install check.
- This pass focuses on the expanded player. Home, Search and Library are the next group. [Player, lyrics and queue screenshots](android-ui-design/player-review/README.md)

### 2026-11-28 · Mobile player and motion polish

- Reworked the player after user feedback. Now Playing, Lyrics and Queue have no visible page-title bars. Shuffle and Repeat use icons, the player controls stay within thumb reach, and the active lyric scrolls into a stable position with animated emphasis. The mini-player cover, Play and Next move into their full-player positions.
- Consolidated browse headers, added page and sheet entrances and shared press feedback, and applied the dark startup window. Search shows skeletons and an empty or error state.
- Verified emulator expansion and collapse, a compact viewport with larger type and animations disabled, and the core playback routes. Debug and release builds and lint passed. All 33 Android instrumented tests passed. [Phase 3 screenshots and motion](android-ui-design/phase-3/README.md)
- Confirmed every Shuffle and Repeat icon state. Checked timed lyric seeking, manual scroll and Follow lyrics. Installed the updated preview in place on the Galaxy S25.

### 2026-11-28 · Android screen redesign

- Home leads with recent artwork and discovery. Library has artwork-led collections and quick access to Downloads, Open audio and playlist tools. Search and detail pages have aligned result rows, larger covers, and a pinned title on scroll.
- Now Playing uses the selected cover for its backdrop. Lyrics and Queue have dedicated views, with a shared glass mini player for both local and remote playback. Account is accessible from the header, Devices from signed-in Now Playing, and Downloads from Settings.
- Applied the design system to Settings, Account, Downloads, playlist import, Connect, and Android updates. Recorded before and after screenshots, including labeled sample states for signed-in Account, Connect and release notes. Both APK variants and lint passed. All 33 existing Android instrumented tests passed on the emulator. [Phase 2 gallery](android-ui-design/phase-2/gallery.html)
- Installed the updated `0.7.0-dev` preview in place on the Galaxy S25. The final motion pass and physical layout and performance checks remain.

### 2026-11-28 · Android visual redesign foundation

- The theme now uses shared monochrome colors, Roboto typography, spacing, shapes and motion tokens. Added reusable browsing, playback, form, overlay and status components, plus an artwork color sampler with a neutral fallback.
- Captured the components on the API 37 emulator with dark, warm, pale and missing artwork, and with enlarged text and animations disabled. Built both Android variants. The existing Android instrumented suite passed all 33 tests on the emulator. [Design system and screenshots](android-ui-design/phase-1/README.md)
- In the updated app, played and paused a downloaded track, opened synced lyrics and Downloads, entered manual Offline mode, and restored Search through Go online.

### 2026-11-28 · Android visual redesign audit

- Inventoried the current destinations, reusable components, dialogs and system-owned surfaces. The before gallery includes the developer preview, local-audio release and clearly labeled isolated account, Connect and release-note examples. Captures are from the API 37 emulator. Both project APK variants built successfully.
- The audit records seven placement changes and the redesign order. The user approved the foundation and placement changes. [Audit and placement proposals](android-ui-audit/README.md) · [Before gallery](android-ui-audit/gallery.html)

### 2026-11-28 · Galaxy S25 feedback and Recents dismissal

- The user confirmed that their desktop library transferred after signing in on Android. They also confirmed lock-screen controls, Bluetooth playback, headphone controls and automatic Offline mode after losing connectivity.
- Ondavi now stops playback when dismissed from Recents and restores the queue paused on reopen. Android Home and screen lock use normal background playback. [Media3 task removal](https://developer.android.com/media/media3/session/background-playback#stop-the-service)
- On the emulator, Home and screen lock kept the music playing. Swiping the app out of Recents stopped it. Reopening restored the same 13-song queue, track, and playback position without starting audio.
- Debug and release builds and lint passed. Installed the updated `0.7.0-dev` preview on the Galaxy S25.

### 2026-12-01 · Android release parity and Connect handoff

- Physical-device testing confirmed playback handoffs in both directions with the test-signed Android release and the desktop **Move playback** action. The tester confirmed the previously tested Android release features still worked.
- The desktop regression covers outgoing handoffs, remote Play and incoming Android handoffs. The Android instrumentation suite passed 34 tests, including playback at the transferred position with fixture audio. [Desktop regression](../../desktop/tests/e2e/connect-handoff.mjs) · [Android playback test](../../mobile/app/src/androidTest/java/space/ondavi/android/MediaCacheTest.kt)

### 2026-11-28 · Shared accounts, Connect and Android release

- Work is on `feat/mobile-app`. Desktop `main` and `origin/main` were checked at `5bebb27`. The mobile branch contains the desktop compatibility changes for measured listening time and the shared backend configuration.
- The integrated debug and unsigned release APKs assembled. Debug and release lint each reported zero errors and 15 warnings. The integrated instrumentation suite passed 33 tests on the emulator and Galaxy S25. The emulator opened Account through Settings and retained the preview library across the app update. The tests cover Room migration, outbox and conflict handling, account isolation, encrypted session storage, shared record mapping, Connect wire compatibility, and Android update metadata.
- The desktop typecheck and focused listening, account-record, auth-error and sync suites passed. Android and desktop read the same record fixture and agree on playlists and listening time, including legacy history rows. The full Supabase migration chain passed on isolated PostgreSQL. The tombstone retention migration stopped stale desktop and Android writes from resurrecting a deletion, allowed an intentional newer re-add, and preserved account isolation and deletion. The hosted backend was left as deployed.
- The Android release workflow and notes generator passed fixture checks and `actionlint`. The signing step verified an APK with a temporary key. A separately signed clean install opened on the emulator and checked the Android update feed. Locally signed `0.3.0` and `0.7.0` test APKs exist, and the emulator reports an in-place update to `0.7.0`. The verification record still needs a data-retention result for that signed upgrade.
- The last Connect review added shuffle-order preservation during handoff, kept the peer ID out of Android backup and restricted remote artwork to HTTPS. The refreshed debug APK passed all 33 tests on both devices. After an internal lint failure on one combined rebuild, the latest debug and release lint reports each contain zero errors and 15 warnings.
- Next, exercise real two-way sync and Connect with desktop and Android on an isolated Supabase project. Before publication, resolve the release catalog provider, verify the signed upgrade and hosted update with the intended signing identity, and finish the physical-device checks above.

### 2026-11-28 · Search, release navigation and playback cache parity

- Debug and release APK builds passed. Debug lint reported zero errors and 12 warnings. All 16 Android tests passed on the emulator and Galaxy S25.
- The emulator verified quick and mixed results, release actions, recent searches after restart, and opening “Instant Crush” at its row on *Random Access Memories*. The tests cover incorrect and ambiguous recording matches, preserving name-only featured credits, reusing alternate media at the correct quality, and clearing the stream cache during a read.
- Desktop now writes measured listening milliseconds into the existing history payload while retaining completion. Type checking and the listening, record-mapping, and sync suites passed. Android sync was added in the account phase above.

### 2026-11-28 · Download artwork and queue controls

- Debug and release APK builds passed with zero lint errors. The emulator passed 11 Android tests, including artwork retention through cache eviction and shared ownership, and clearing upcoming tracks in normal and shuffled playback.
- On the emulator, existing album artwork appeared in Downloads and Now Playing after restarting in airplane mode with Wi-Fi disabled. The downloaded album played offline. The Galaxy S25 disconnected before this verification pass.
- The emulator verified **Clear upcoming** and playlist filtering through the UI. The Galaxy S25 later reconnected and passed the artwork ownership tests.

### 2026-11-28 · Streamed audio and cover caching

- Debug and release APK builds passed. Debug lint reported zero errors and 12 warnings.
- All eight Android tests passed on the emulator and Galaxy S25. The three media tests cover shared memory and disk artwork, overlapping cover requests, download priority, replay without another upstream read, separate quality keys, and recovery from unreadable download media without losing the queue or seek position. [Media tests](../../mobile/app/src/androidTest/java/space/ondavi/android/MediaCacheTest.kt)
- On the emulator, compared four live covers before scrolling away and after scrolling back in a 951-song playlist. The returned covers matched.
- Streamed Daft Punk’s “On / Off” on the emulator, then restarted the app and replayed it with airplane mode enabled and Wi-Fi disabled.

### 2026-11-28 · Room library migration and profile storage

- Debug and release APK builds passed. Debug lint reported zero errors and 12 warnings.
- All five storage tests passed on both the emulator and Galaxy S25. They cover fresh installs, upgrade and playlist reordering, concurrent first-account adoption, profile isolation, retry after invalid legacy data, and migration of 5,000 history entries. [Storage tests](../../mobile/app/src/androidTest/java/space/ondavi/android/LibraryStorageTest.kt)
- Upgraded the emulator in place and compared its Room data with its previous JSON library after launch and restart. The stored library matched, including the order of all 979 entries across three playlists.
- Upgraded the Galaxy S25 in place and verified that its existing library matched after launch and restart.

### 2026-11-28 · Discovery and player parity

- Debug and release APK builds passed. Debug lint reported zero errors.
- Emulator verified live Trending and Chill shelves, artist discography filters and layouts, bulk playlist creation with all 13 album tracks, bulk Play next preserving the current song, artist Play all extending into releases with radio off, recorded listening time, and background autoplay. Dragging changed normal and shuffled queue order while keeping the current track.
- Installed and launched the preview on the Galaxy S25. Feature walkthroughs above ran on the emulator.

### 2026-11-28 · Offline mode

- Debug and release APK builds passed. Debug lint reported zero errors and 12 warnings.
- The emulator verified that manual Offline mode hides catalog navigation, survives a force-stop, and shows a transfer pause status in Downloads. **Play downloads** built a queue of 15 saved songs and played a Best-quality copy with Data Saver selected.
- Airplane mode with Wi-Fi disabled opened Offline Home automatically. A saved track played with the radios off, and restoring the connection brought back Search. **Go online** also restored catalog navigation after manually going offline.
- Turning on Offline mode during an uncached stream stopped playback and preserved the current track and queue order.
- **Download Liked Songs** created an offline collection using audio already saved by an album download.
- Installed and launched `0.7.0-dev` on the Galaxy S25. Offline scenarios above were verified on the emulator.

### 2026-11-28 · Playlist import

- The emulator loaded 955 YouTube Music rows across continuation pages and saved 951 unique songs after confirmation. The saved playlist began in the original source order.
- The emulator loaded 16 songs from Apple Music. It selected 14 strong matches, left one uncertain row unselected, and reported one missing song. Selecting a recording for the uncertain row saved a 15-song playlist. [Apple Music test playlist](https://music.apple.com/ie/playlist/daft-punk-essentials/pl.74657640b88c4587a426160f7441de46)
- Android routed a shared Spotify URI to the running app and opened the importer with the link filled in. The emulator reviewed 49 Spotify rows and 50 Deezer rows. [Spotify test playlist](https://open.spotify.com/playlist/5FPvD2X2jBM782H8zGgjT3) · [Deezer test playlist](https://www.deezer.com/playlist/908622995)
- The emulator expanded SoundCloud's ID-only entries and reviewed all 44 rows in source order. It also reopened a previously imported playlist after an app restart. [SoundCloud test playlist](https://m.soundcloud.com/javier121498/sets/playlist-1)
- Both APK builds and debug lint passed. Installed and launched the final `0.7.0-dev` build on the Galaxy S25. The import scenarios ran on the emulator.
