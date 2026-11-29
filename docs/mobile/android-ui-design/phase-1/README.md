# Ondavi Android design system

Phase 1 · 28 November 2026

![Ondavi component previews for browsing, playback, warm artwork and status states](overview.jpg)

The Android theme uses the desktop’s white accent, near-black surfaces and the existing Ondavi wordmark. Interface text uses Android’s sans-serif family throughout. Display, destination, section and track styles use weight and size to establish hierarchy. Medium and large spacing follows an 8 dp grid, with half steps for small internal gaps and a 48 dp minimum for interactive controls. [Design tokens](../../../../mobile/app/src/main/java/space/ondavi/android/OndaviTokens.kt)

Album art supplies the two colors in the playback wash. The sampler limits the color intensity so white and secondary text stay readable on bright covers. Glass uses a translucent dark tint over a 32 dp artwork blur on Android 12 and higher. The gradient provides the artwork color on earlier Android versions. Missing artwork uses a neutral wash and disc placeholder. [Artwork rendering](../../../../mobile/app/src/main/java/space/ondavi/android/OndaviArtwork.kt) · [Compose blur behavior](https://developer.android.com/reference/kotlin/androidx/compose/ui/draw/package-summary)

| Component group | Screenshots |
| --- | --- |
| Artwork cards, media rows, search, filters and navigation | [Browse](browse.webp) |
| Mini player, transport, seek, volume, toggle and tinted glass | [Playback](playback.webp) · [Warm cover](warm-cover.webp) · [Bright cover](bright-cover.webp) · [Missing cover](missing-cover.webp) |
| Loading, empty, error, Retry and progress | [States](states.webp) |
| Primary and secondary actions, dialog and full-screen modal | [Dialog](dialog.webp) · [Full screen](full-screen.webp) |
| Enlarged type and Android animations disabled | [Large text](large-text.webp) |
| Shared theme in the running app | [Home](app-home.webp) · [Now Playing](app-player.webp) · [Settings](app-settings.webp) |

The preview uses a separate emulator build to exercise the shared Compose components with sample content. The real app uses the new theme and glass styling. The approved placement changes, screen compositions and full player expansion are scheduled for the next screen and motion phases. This preview covers playback controls visually. Local volume in the real app continues to use Android’s existing controls. [Audit and screen order](../../android-ui-audit/README.md)

The motion scale sets screen transitions to 260 ms, sheets to 340 ms, mini-player expansion to 420 ms, press feedback to 100 ms, and cover crossfades to 300 ms. Cover changes and press feedback are in the shared components. The loading shimmer uses a static appearance when Android animations are disabled. [Components](../../../../mobile/app/src/main/java/space/ondavi/android/OndaviComponents.kt) · [Loading and message states](../../../../mobile/app/src/main/java/space/ondavi/android/OndaviStates.kt)

Debug and release builds and lint passed. All 33 existing Android instrumented tests passed on the API 37 emulator. The running player, synced lyrics, download list, manual Offline mode and return to Search passed smoke checks. The sampler’s maximum wash and glass tint retain at least 4.7:1 theoretical contrast for secondary text. Physical layout and performance checks on the Galaxy S25 are still pending.
