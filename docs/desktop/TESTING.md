# Testing strategy

Run desktop commands from the repository?s `desktop/` directory unless a step specifies another directory.

Run **what the change touches**, not everything. The full suite takes minutes and
plays audio; doing it after every small edit is wasteful and makes it harder to
tell which change broke what.

## The rules

1. **Default:** run the suites mapped to the files you changed (table below).
2. **Escalate to the full suite** when you change a shared contract:
   `src/shared/**`, `src/preload/**`, `src/renderer/lib/api.ts`, or the player
   state machine (`src/renderer/lib/player.svelte.ts`). Those affect everything.
3. **Before a release**, run everything, plus a hands-on pass.
4. **New feature → new scenario + a new row in this table.** A test that is not
   mapped will be forgotten.

## Running things

### One-time setup

The app runs yt-dlp on a vendored CPython, so neither development nor the
shipped build depends on a system Python:

```bash
node scripts/fetch-runtime.mjs          # host platform/arch
npm run runtime:mac                     # both mac architectures, for dist:mac
npm run runtime                         # host only, for dist:dir
```

The runtime lives in `resources/python/<os>-<arch>` and is copied into the app
by electron-builder. `resources/bin/yt-dlp.pyz` is vendored alongside it.

### Node suites (no app needed)

```bash
node tests/unit.mjs lyrics library     # targeted
node tests/unit.mjs                    # regular suites
node tests/unit.mjs catalog-live resolver-live # live YouTube smoke checks
```

Each suite bundles itself with esbuild; `electron` is aliased to a stub for the
ones that touch main-process modules.

| Suite | Covers |
|---|---|
| `resolver` | fake yt-dlp runner, parsing errors, quality tiers, cache hits and persistence across a restart |
| `resolver-live` | bundled yt-dlp resolves a real playable stream and reports elapsed time |
| `resolver-cooldown` | bot checks and HTTP 429, cached playback during cooldown, blocked downloads and retry after expiry, using a fake runner |
| `innertube` | parsing of a captured response, search filters, browse, YouTube's release labels |
| `catalog` | fixture-backed audio-first matching, wrong-artist rejection, and Home song artist links |
| `catalog-live` | live search filters, artist shelves, radio, audio-first matching, and Home browse |
| `thumbs` | thumbnail URLs across surfaces + CDN status |
| `artist-shelves` | prints an artist page's real shelf structure (diagnostic) |
| `library` | favourites, saved releases and playlists CRUD, persistence, self-healing |
| `lyrics` | LRCLIB synced/plain, lyrics.ovh backup, cache, miss |
| `lyrics-sync` | synced line selection at timestamp boundaries, duplicates and past the end |
| `bounded-body` | capped external responses: oversize rejection, JSON/text decoding, interrupted streams |
| `spotify` | Anonymous Spotify pathfinder: 200-track pagination, fields, non-playlist rejection |
| `import` | Link detection, all four non-Spotify adapters, matcher scoring, YouTube exact path |
| `downloads-store` | downloads index: references, shared-file survival, pruning, source-aware collection cancellation, healing, orphan sweep, pinned lyrics, path safety |
| `downloads-manager` | yt-dlp progress parsing (known/unknown totals), transient-vs-permanent failure classification, audio-first download id choice, user pause/resume and restart persistence |
| `audio-cache` | audio cache: sanitized paths/containers, track snapshots and quality tags, LRU eviction and keep protection, failed-unlink retention, missing/truncated-file healing, clear, startup reconciliation (orphan adoption, junk/duplicate cleanup) |
| `cache-policy` | cache-worthiness: favourite, owned playlist, half-played and replay thresholds, one-off misses |
| `recording-alias` | catalog-row ↔ released-audio id map: bidirectional lookup, invalid input, relinking, persistence, cap pruning, corrupt-file sanitizing |
| `download-jobs` | downloads panel grouping: collection coverage, shared jobs, loose songs, live progress and state ordering |
| `download-groups` | Library download split: collection-owned vs loose songs, album order, offline artwork fallbacks |
| `library-items` | unified Library tiles: badges/full/partial marks, no downloaded-playlist duplicates, album coverage, orphan snapshots |
| `startup` | login-item payloads: dev no-op, Windows path/args, macOS bundle, unsupported platforms; defaults |
| `listening` | seven-day summaries, duration weighting, duplicate history, history rows and their artist/release links |
| `artist-credits` | credit parsing: the leading artist run, page-type tags, separator trimming, conservative splitting of combined names, featured names without browse ids, release/artist card counters, structured credits winning over the fallback |
| `entity-lookup` | name-only link identity: accent-insensitive names, exact artist matches, release title plus credited artist, polluted credits |
| `track-metadata` | catalog-first metadata merge: ids survive resolver records, gaps fill, album pairs stay consistent |
| `track-title` | recording identity: official video/audio/lyric/4K and featuring markers ignored, live/remix/acoustic kept distinct, case and spacing normalised |
| `track-match` | release-row matching: ids, featuring-insensitive titles, duplicate titles by duration, version mismatch refused, discovery query titles |
| `artist-releases` | discography grouping: year parsing, missing release labels, Popular interleave, newest-first order, dedupe and missing shelves |
| `artist-queue` | artist Play all tail: newest-first release loading, popular/cross-release dedupe by id or title + duration, five-track batches, header/card cover and album fallback, page-artist fallback, failed-release skip, cancellation, offline, and saved release ids |
| `queue-session` | session windows: short queues, 20-before/100-row caps, absolute index mapping, last-track inclusion, legacy sessions without an offset, round trips |
| `player-source` | source ownership when the player changes tracks or a resolve fails: reuse, detach, keep |
| `audio-track-pick` | audio-first selection never crosses artists: exact artist match, version penalty, no guessing without an artist, page-artist fallback for credit-less rows |
| `pixel-scramble` | dot-matrix boot: random digits, fixed colon, left-to-right lock order and the final landed value |
| `rail-fit` | whole-card rail sizing: column count and card width at real viewport widths |
| `images` | saved-library artwork cache: content addressing, dedupe, bulk resolution, stats, clear |
| `main-guards` | private-address blocking (IPv4/IPv6/mapped) and image extension selection |
| `network` | connectivity state machine with injected link/probe: offline, unreachable debounce, recovery, manual mode, dev override |
| `discord` | Discord Rich Presence: IPC frame codec, pipe discovery, activity mapping (art fallbacks, truncation, timestamps), immediate sends under the update cap, and the client against a fake Discord socket |
| `version` | SemVer ordering for update checks: prereleases, `v` prefix, build metadata, invalid tags |
| `updates` | update state machine with fake adapters: offline, macOS manual download, Windows download/install, overlapping checks, cancel, skipped versions, Ed25519 manifest verification, signed-hash hand-off |
| `release-notes` | release-notes lint: allowed sections, empty/missing/duplicate sections, internal jargon, CRLF |
| `changelog` | baking release notes from tags (sections, plain text, ordering, never ahead of the running version, release links) and which notes a launch shows (first install, upgrade from before the sheet, seen-but-never-shown catch-up, seen/shown baselines) |
| `account-compare` | last-writer-wins ordering: timestamps, device tie-break, tombstone on an exact tie |
| `account-bootstrap` | empty-install attach: no default settings queued, server settings win, later local changes still sync |
| `account-outbox` | per-account queues: replacement, in-flight edits kept, drain and scoping |
| `account-records` | local↔record mapping (playlist metadata plus one record per entry), first-account adoption, diff and tombstones, payload validation, pull application |
| `account-sync` | pull-before-push, batching, revision cursor, tombstones, exact conflict lookups and recovery after corrupt local files (fake PostgREST) |
| `account-tokens` | `safeStorage` encryption at rest, memory-only fallback, corrupt and foreign-keyring files |
| `account-edge` | PKCE-only redirect page and retired Spotify endpoint (local handlers) |
| `library-root` | per-account roots: first-account legacy copy, empty second root, sign-out returns to local |
| `connect` | device channel: per-account lifecycle, presence merge, throttled publish, one claim per start, targeted/fresh command routing, payload validation (fake channel) |

### Manual update smoke test (Windows, real hardware)

The unit suite proves the state machine; only this proves NSIS can replace a
running per-user install on a real machine.

1. Install the current release (`Viby-windows-x64.exe`) and launch it.
2. Open Settings → Updates → **Check for updates**. With no newer release it
   must say "You're up to date".
3. For an authorized live release check, use a newer version published through
   the desktop release workflow. For a hosted rehearsal, use the separate
   upgrade fixture in the desktop package check.
4. In the installed build: check → **Download**. The progress bar must advance
   and reach 100%, then Ondavi must quit, install and relaunch by itself — no
   second click and no installer wizard.
5. Confirm Ondavi reopens on the new version (`Settings → Updates` shows the new
   current version) and that the What's New sheet names it with its notes. If
   the previous version's sheet never appeared, that version's notes must be in
   the sheet too. Closing it must record the version, so a restart does not
   show it again.
6. Open `%APPDATA%\Viby\logs\updater.log`; it must contain the check, download
   and install entries with no verification errors.
7. Cancel path: start a download, click **Cancel**, then download again. The
   first attempt must stop and the second must complete.
8. Integrity path: publish a build whose `update-manifest.json` does not match
   its installer (or temporarily edit the manifest asset); the download must be
   deleted and the state must show the verification failure, never install.

Verified on Windows 11 (2026-10-25, Electron 45): the NSIS installer replaced the
running per-user install and relaunched successfully. The silent update path
(`--updated /S --force-run`) was re-verified on 2026-10-28; the full in-app
hand-off still needs a newer published release to exercise. Windows 10 uses the
same x64 build and is covered by the Windows 11 pass by maintainer decision.
Re-run this after any updater change.

### Viby-to-Ondavi upgrade smoke test

Start with a Viby 0.6.0 profile on each platform. Save a favourite, a playlist,
an offline download, and a preference. Sign in, restart, and confirm the
session persists before upgrading.

- On Windows, upgrade using the `Viby-windows-x64.exe` update. Confirm that the
  existing install opens as Ondavi and its shortcuts launch the same install.
- On macOS, open the matching DMG and replace the existing app in Applications.
  The bundle filename stays `Viby.app` for the existing install and Keychain identity, and its display name is Ondavi. Open it
  and confirm that the existing Keychain item can still unlock the session on
  the first launch after replacement. Quit and reopen Ondavi to check again.
- On both platforms, check that the new icon appears, the saved library and
  preference survive, the offline download still plays, and an account email
  link still opens the app. Verify the same branding on a clean install.

### E2E scenarios (app must be running)

```bash
# macOS/Linux, in one terminal:
VIBY_DEBUG_PORT=9222 npm run dev
```

```powershell
# Windows PowerShell, in one terminal:
$env:VIBY_DEBUG_PORT='9222'; npm run dev
```

```bash
node tests/e2e/run.mjs lyrics         # targeted
node tests/e2e/run.mjs                # all scenarios
```

Scenarios are independent; each sets up its own state and cleans up. They play
**silently** (volume 0, muted) and restore your settings when finished. Don't use
the app while they run — they own the queue.

| Scenario | Covers |
|---|---|
| `images` | Home artwork actually renders, home carousels stay inside the docked page, no broken images |
| `home` | recent history rows, the history panel, weekly listening stats (pixel clock with HRS/MIN units, no chart or progress bars), the one-shot scramble on return, mood icons and mood pages |
| `carousel` | rails hide their scrollbar, header chevrons page the row, the wheel scrolls sideways on Windows |
| `changelog` | after an update the What's New sheet shows the running version's notes once, includes a version marked seen without a sheet, caps a multi-version jump at three with the earlier count, Escape/Close dismiss it, and Settings reopens it |
| `shortcuts` | Space, transport/seek/volume keys, mute/shuffle/repeat/like, Escape, `/`, and text-field guards |
| `playback` | start, seek a cached file, auto-advance, dock sync, quality tag |
| `playback-failure` | media errors stop the fake Pause, show the loading state, and recover from a download or show a visible error. The test profile needs an existing playable download |
| `reconnect` | a dead source on resume shows the spinner and re-resolves |
| `autoplay` | radio extension when the queue ends |
| `links` | player-bar title → song page, artist link, related list, every credited artist linked in the dock |
| `release-focus` | song row/card bodies play while only the title text opens the release at the row and flashes it; a single opens the song page; queue titles follow; release names stay links |
| `lyrics` | panel opens docked beside the page, page width shrinks and restores, synced active line, click-to-seek, closes |
| `queue` | queue docks beside the page, count and Clear, grip reorder by pointer and keyboard, remove, empty state, lyrics sharing the panel, and dragging any song row onto the empty queue / a slot / the drop bar / the queue button |
| `lyrics-change` | a new track's lyrics reset to the top (no inherited scroll) |
| `library` | playlists and saved releases appear, open, and delete cleanly |
| `resume` | session save → reload → restored paused at the timestamp |
| `navigation` | drag strip, full-bleed artist banner, titlebar back/forward, artist page from search, history restore |
| `quick-search` | centered titlebar field, recents, grouped songs/artists/playlists, show-more filters, Enter routing, song click, arrow navigation, right-click keeps the palette open |
| `context-menu` | right-click menus from quick search, song top result and album cards; song and release actions; Escape dismissal; Add to queue; Add to playlist hover flyout with search/create/list; Save to Library toggles |
| `settings` | sidebar entry, quality/autoplay/cache-cap persist, clear control |
| `offline` | manual offline: local-first Home, titlebar pill, gated Import, Charts page stays gone, Library stays and opens, separate Downloads page is gone, auto restores |
| `import` | paste a Spotify link, match 50 tracks, create and clean up a playlist |

### Behaviour suite (separate)

```bash
node tests/behaviour.mjs
```

Queue editing and reordering, `insertAt` for drag-to-queue, repeat modes, shuffle, favourites,
history, media session. It owns the queue for its duration and restores settings afterwards.

## Impact map

Find the row for what you changed; run what it lists.

| You changed | Run |
|---|---|
| `src/main/ytdlp/**` | unit `resolver` (incl. the data-saver ceiling) · smoke `resolver-live` · e2e `playback` |
| `src/main/innertube/**` | unit `innertube`, `catalog`, `thumbs`, `audio-track-pick` · smoke `catalog-live` · e2e `images`, `navigation`, `home` |
| `src/main/lyrics.ts` | unit `lyrics` · e2e `lyrics` |
| `src/main/bounded-body.ts` | unit `bounded-body` · e2e `lyrics`, `import` |
| `src/main/import/**` | unit `import`, `spotify`, `main-guards` · e2e `import` |
| `src/renderer/components/ImportView.svelte` | e2e `import` |
| `src/main/library.ts` | unit `library` · e2e `library` · behaviour |
| `src/main/session.ts` | e2e `resume` |
| `src/main/cache/**`, `src/main/media.ts`, `viby-media://` handler | unit `audio-cache`, `cache-policy` · e2e `playback`, `resume` |
| `src/main/recording-alias.ts`, `src/main/safe-name.ts` | unit `recording-alias`, `audio-cache`, `downloads-store` · e2e `offline`, `playback` |
| `src/main/settings.ts`, `src/renderer/components/SettingsView.svelte` | unit `startup` · e2e `settings`, `playback` (volume restore) · behaviour · visual check: marked settings icon opens the update card, scrolled and flashed |
| `src/main/startup.ts`, `src/main/index.ts`, `src/main/windows.ts` | unit `startup` · e2e `settings` |
| `src/main/background.ts`, `src/main/lifecycle.ts` | e2e `settings` · manual: close-to-tray hides the window and keeps playback, tray Quit exits |
| `src/main/taskbar.ts` | manual Windows: taskbar previous/play/next, progress and overlay controls |
| `src/main/updater*.ts`, `updater-manual.ts`, `update-key.ts`, `release-feed.ts`, `update-manifest.ts`, `src/renderer/lib/updates.svelte.ts` | unit `version`, `updates` · manual update smoke test (Windows) |
| Desktop release workflows, `scripts/prepare-release.mjs`, `scripts/publish-release.mjs`, `scripts/update-manifest.mjs`, `scripts/check-macos-packages.sh`, `scripts/check-release-notes.mjs`, `src/shared/update-manifest.mjs` | `node --test tests/prepare-release.test.mjs tests/publish-release.test.mjs`, unit `release-notes` and `updates`, and the read-only rehearsal with same-version installers and a disposable signing key |
| `src/main/json-store.ts` | unit `library` · e2e `library`, `resume` |
| `src/main/downloads/**`, `src/main/network.ts` | unit `downloads-store`, `downloads-manager`, `network` · e2e `offline`, `playback` |
| `src/renderer/lib/download-jobs.ts`, `download-groups.ts`, `DownloadPanel.svelte`, `SidePanel.svelte` | unit `download-jobs`, `download-groups` · e2e `queue`, `lyrics` (shared panel shell) · visual check of the downloads panel |
| `src/renderer/components/DownloadIndicator.svelte` | e2e `playback`, `offline` · visual check: the titlebar indicator appears while work is active |
| `src/renderer/lib/downloads.svelte.ts`, `src/renderer/lib/network.svelte.ts`, `OfflineHome` | e2e `offline`, `playback`, `navigation` · unit `download-groups` |
| `src/renderer/lib/library-items.ts`, `LibraryView`, `DownloadBadge`, `DownloadCollectionView.svelte`, `saved-albums.svelte.ts` | unit `library-items` · e2e `offline`, `library` |
| `src/renderer/lib/artwork.svelte.ts`, `src/main/cache/images.ts`, `private-address.ts`, `image-extension.ts` | unit `images`, `main-guards` · e2e `offline`, `images` |
| `src/main/ipc.ts` | depends on the handler; if the request/response shape changed → **everything** |
| `src/main/account/**`, `src/shared/account.ts`, `src/preload/index.ts` account bridge | unit `account-compare`, `account-bootstrap`, `account-outbox`, `account-records`, `account-sync`, `account-tokens`, `library-root` · the live account checklist below |
| `src/main/connect/**`, `src/shared/connect.ts`, `src/renderer/lib/connect.svelte.ts`, `DevicesPanel.svelte` | unit `connect` · live two-device checklist below |
| `src/renderer/lib/account.svelte.ts`, `AccountSheet`, `SignInForm`, `SettingsView` account row | no automated e2e (needs a live mailbox) · manual account checklist · `npm run typecheck` |
| `src/renderer/lib/player.svelte.ts`, `player-source.ts`, `queue-session.ts` | e2e `playback`, `playback-failure`, `reconnect`, `autoplay`, `resume`, `links`, `queue` · behaviour · unit `artist-credits`, `listening`, `queue-session`, `player-source` · manual: relaunch mid-discography restores the right track and keeps the artist tail |
| `src/main/updater.ts`, `src/main/updater-native.ts` | unit `updates` · packaged Windows update check (silent install + relaunch) |
| `src/main/changelog.ts`, `src/renderer/lib/changelog.svelte.ts`, `ChangelogDialog`, `scripts/build-changelog.mjs` | unit `changelog`, `release-notes` · e2e `changelog`, `settings` |
| `src/shared/version.ts`, `src/main/version.ts` | unit `version`, `updates`, `changelog` |
| `src/renderer/lib/nav.svelte.ts`, `release.ts`, `album.ts`, `artist.ts`, `entity-lookup.ts`, `entity-search.ts`, `EntityLink.svelte`, `src/shared/entity-identity.ts`, `src/shared/track-match.ts` | e2e `navigation`, `links`, `release-focus` · unit `track-title`, `track-match`, `entity-lookup`, `audio-track-pick` · visual check: search and history titles open the album, scroll to the row and flash it |
| `src/renderer/components/SearchBar.svelte`, `src/renderer/components/SearchView.svelte`, `src/renderer/lib/search.svelte.ts` | e2e `quick-search`, `navigation`, `links`, `shortcuts`, `release-focus` |
| `src/renderer/lib/context-menu.svelte.ts`, `context-menu-entries.ts`, `context-item.ts`, `collection-tracks.ts`, `components/ContextMenu.svelte`, `src/shared/release-context.ts` | e2e `context-menu`, `quick-search`, `navigation` · visual check: song and release menus at the pointer, Escape/arrows, edge flipping |
| `src/renderer/lib/lyrics.svelte.ts`, `lyrics-sync.ts`, `LyricsPanel.svelte` | e2e `lyrics`, `lyrics-change` · unit `lyrics-sync` |
| `src/renderer/lib/side-panel.svelte.ts`, `SidePanel`, `QueuePanel` | e2e `queue`, `lyrics`, `lyrics-change`, `release-focus` · behaviour (reorder) |
| `src/renderer/lib/history.svelte.ts`, `HistoryPanel`, `favorites.svelte.ts` | unit `listening` · e2e `home`, `queue` · behaviour |
| `src/renderer/components/MoodGrid.svelte`, `MoodView.svelte`, `src/renderer/lib/moods.svelte.ts` | unit `innertube` · e2e `home`, `navigation`, `carousel` |
| `src/renderer/lib/playlists.svelte.ts`, `LibraryView`, `CollectionView`, `PlaylistPicker`, `CollectionDownloadButton` | e2e `library`, `context-menu` · behaviour · visual check of download/pause/resume/cancel on an album and a playlist page |
| `src/renderer/lib/artist.ts` | e2e `links`, `navigation` |
| `src/shared/artist-credits.ts`, `ArtistLinks`, `src/renderer/lib/track.ts`, `src/main/track-metadata.ts` | unit `artist-credits`, `entity-lookup`, `track-metadata`, `listening`, `import`, `downloads-store` · e2e `links`, `playback` |
| `src/shared/track-title.ts`, title navigation metadata | unit `track-title`, `innertube`, `listening` · e2e `release-focus` |
| `src/renderer/components/TrackRow.svelte`, `SubtitleParts.svelte` | e2e `links`, `navigation`, `lyrics`, `home`, `shortcuts`, `release-focus`, `queue`, `context-menu` · visual check |
| `src/renderer/lib/track-drag.svelte.ts`, `toast.svelte.ts`, `QueueDropBar` | e2e `queue` · native drag via CDP `Input.setInterceptDrags` |
| `src/renderer/components/PlayerBar.svelte`, `src/renderer/lib/format.ts`, `quality.ts` | e2e `playback`, `links`, `lyrics`, `queue`, `context-menu` |
| `src/renderer/lib/rail-fit.ts`, `Rail.svelte` | unit `rail-fit` · e2e `carousel`, `images`, `home` |
| `src/renderer/lib/keyboard.ts` | e2e `shortcuts` · behaviour |
| `src/renderer/components/HomeView.svelte`, `MediaCard`, `src/renderer/lib/catalog-cache.svelte.ts` | e2e `navigation`, `images`, `carousel`, `home`, `release-focus`, `context-menu` |
| `src/renderer/components/DetailView.svelte`, `DiscographyView.svelte`, `DiscographyRelease.svelte`, `InlineAlert.svelte`, `src/renderer/lib/artist-releases.ts`, `src/renderer/lib/artist-queue.ts`, `ListeningDashboard.svelte` | e2e `navigation`, `home`, `carousel`, `library`, `release-focus` · unit `listening`, `artist-releases`, `artist-queue` · visual check: Popular 5→10, Play all queues the popular set plus the lazy discography tail, Discography tabs, Show all defaults to list with lazy tracks, grid toggle persists, filters and Back |
| `src/renderer/components/PixelClock.svelte`, `src/renderer/lib/pixel-scramble.ts` | unit `pixel-scramble` · e2e `home` |
| `src/renderer/components/TrackView.svelte` | e2e `links` |
| `src/renderer/components/Icon.svelte`, `Cover.svelte` | e2e `images` · visual check |
| `src/renderer/App.svelte`, `main.ts` | all e2e (layout, routes, panels) |
| `src/main/discord/**`, `App.svelte` presence effect | unit `discord` · manual Discord check (Listening label, album art, Get Ondavi button, pause clears, switching tracks never blanks the card) |
| `src/renderer/styles/global.css` | visual check · e2e `images` as a sanity pass |
| `src/shared/**`, `src/preload/**`, `src/renderer/lib/api.ts` | **everything** (contract) |
| `electron.vite.config.ts`, `package.json`, `electron-builder.yml` | build + launch smoke test; e2e `images` |
| `scripts/fetch-runtime.mjs`, `src/main/ytdlp/binary.ts` | unit `resolver` · smoke `resolver-live` (asserts the vendored runtime) · packaged smoke test (below) |
| `src/main/ytdlp/resolver.ts` | unit `resolver`, `resolver-cooldown` · e2e `playback`, `autoplay` · manual: browse and hover without issuing stream resolves, then play and check the next track |
| `scripts/make-icons.py`, `resources/icon.*`, `src/main/menu.ts` | `npm run icons` · `npm run dist:dir` · check `CFBundleIconFile` and the packaged menu name |

## Windows notes

- **Local packaging** needs Developer Mode enabled (Settings → Privacy & security →
  For developers → Developer Mode), otherwise electron-builder cannot extract the
  `winCodeSign` archive (it contains macOS symlinks). CI runners already have it on.
- **Environment variables** in PowerShell use `$env:NAME='value'`, not the POSIX
  `NAME=value` form. Example: `$env:VIBY_DEBUG_PORT='9222'; npm run dev`.
- **`npm run measure`** is macOS-only (`ps` and macOS process paths). **`npm run icons`** runs on Windows too: the script writes the `.icns` itself (Pillow, no `iconutil`) and only needs Python 3 + Pillow.
- The unit runner (`tests/unit.mjs`) now resolves esbuild via Node and writes
  bundles to the OS temp dir, so it runs on Windows too.

## What the suites cannot check

- **The OS media keys / Now Playing panel** — needs a human.
- **Discord Rich Presence as friends see it** — the fake-socket unit test proves the
  protocol, but the Listening label, album art, buttons (which only other users
  can see) and pause-clears need a real Discord client and a second account.
- **Window drag/resize** — needs a human (the drag strip's computed style is
  asserted, but not that the window moves).
- **Close-to-tray** — with background playback on, closing the window must hide
  it and keep audio going; the tray/menu **Quit** must exit for real. Needs a
  packaged or dev window and a human.
- **Memory/CPU budget** — `npm run measure` against the packaged app (run `npm run dist:dir` first). It samples RSS/CPU per process across idle, playback, lyrics and a 2-minute soak.
- **Login-item registration and a minimized login launch** — need a packaged build. Check Login Items (macOS) or Startup apps (Windows), sign out/in, and confirm Ondavi starts (minimized when that toggle is on). Dev runs never touch the OS login items.
- **Packaging** — run `npm run dist:dir`, launch the app in `dist/mac/`, play a
  track, and confirm `ps` shows `Viby.app/Contents/Resources/python/bin/python3`
  running `yt-dlp-src/__main__.py`. That is the "no system Python" proof.
- **Audio actually audible** — tests mute; a human must listen.
- **In-place Windows updates** — the state machine is unit-tested with fakes;
  NSIS replacing a running install needs the manual smoke test above.
- **Live accounts** — email delivery, deep links, two-device merge, password reset
  and account deletion touch a real Supabase project and a real inbox. Use the
  checklist below; the unit suites only prove the local engine.

### Live account smoke test

1. Supabase dashboard → Authentication → URL Configuration: add
   `https://pnemhyszhbgmhnaudpze.supabase.co/functions/v1/auth-open` (and keep
   `viby://auth/callback`). For mail, either enable the deployed `send-email`
   Send Email hook with a Resend key (recommended; see the [backend runbook](../../backend/supabase/README.md)) and
   raise the email rate limit, or turn **Confirm email** off for sync-only
   testing (sign-up then returns a session immediately). The built-in mail
   service only sends a couple of messages per hour for the whole project.
2. Sign up in the app; the confirmation email carries a numeric code. Enter it
   in the account sheet and you must land signed in. `select count(*) from
   public.sync_records;` should then grow after the first sync.
3. Favourite a song, create a playlist and play a track past 30 seconds; wait for
   "Last synced …" in the account sheet. The rows for that user must carry the
   same kinds.
4. Sign in on a second install of the same account; its empty library must merge
   the server copy. Add a different track to the same playlist on each device:
   both entries must survive in order. Sign out and back in: no duplicates and no
   backlog. A deliberately conflicting setting edit must show that a change was
   replaced by another device, and the account sheet must list it. Remote changes
   must appear in open views without navigating away and back.
5. Sign out and sign in with a **different** account on the same machine: its own
   root starts empty and pulls only that account's data; the first account's
   library returns when you sign back in. Downloads/cache are device-level.
6. Request a password reset, enter the code from the email, and set a new
   password. The old password must fail and the new one must work; sync starts
   only after the new password is saved.
7. Delete the account. The auth user and its `sync_records` rows disappear; local
   files stay. With the app signed out, the network log must show no Supabase
   request at all.
8. Leave a sign-up unconfirmed, then sign in with its password: the sheet must
   switch to code entry and send a fresh code, not show "Email not confirmed".
   Signing up again with that same address must say the account already exists
   instead of waiting on a code that never arrives.
9. Sign in on two computers running the current build. Open Devices in the player bar on each: both must
   appear within ~10 s with the right name and platform. Play on A — B must
   pause (if it was playing) and A's row must show Playing with the track. B's
   player bar must switch to A's track, label it "Playing on <A>", tick the
   elapsed time, and its play/pause, next/previous and volume must act on A.
   From B, pause/next and the volume slider must act on A within a second or
   two. Pressing Play in B's bar while A plays must pause A (not start B), and
   Space / ⌘-or-Ctrl+arrows in B must follow A as well. Dragging B's seek bar
   (or the plain arrow keys) must move A's playhead, and picking any song or
   playlist in B must play it on A while B stays a controller. Lyrics opened in
   B must show A's track and highlight in step with A; clicking a line must seek
   A to it.
   Press "Play here" on A's row from B: B adopts the queue, position,
   shuffle and repeat and starts, then A pauses. If B cannot start the track,
   A keeps playing. Quit A: its row must disappear; quit B too and
   signing back in must show "No other devices are online."

### PostgreSQL sync migration test

Install `embedded-postgres` into an isolated scratch directory and pass that
directory to `node tests/sync-postgres.mjs <directory>`. The test creates a
temporary loopback database, applies the migrations and checks account RLS,
client grants, the write RPC and concurrent commit ordering on PostgreSQL.
