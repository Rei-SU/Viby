# Contributing to Ondavi

Thanks for taking the time to make Ondavi better.

Follow the repository's commit and CI rules when preparing a change.
[Commit and CI rules](CIRULES.md)

## Before you start

- Read the architecture guide for the app you plan to change. [Desktop architecture](docs/desktop/architecture.md) · [Android architecture](docs/mobile/android-architecture.md)
- Open an issue before starting a new feature, a refactor or a dependency change. It saves you from building something that doesn't fit.
- Small bug fixes and documentation improvements can go straight to a pull request.
- By contributing, you agree that your work is licensed under the project's Apache-2.0 license.

## Set up

The root README covers desktop and Android prerequisites, builds, and local
installation. Run desktop commands from `desktop/` and Android commands
from `mobile/`. [Build from source](README.md#build-from-source)

## Releases

Published installers and release notes are available on the
[GitHub Releases page](https://github.com/Rei-SU/Ondavi/releases). Describe
user-visible changes in your pull request so they can be reflected in the
release notes.

### macOS first launch

The macOS releases are ad-hoc signed. If Gatekeeper blocks the app you
downloaded from the official release, drag it into Applications and remove
the download quarantine from that copy.

```bash
xattr -dr com.apple.quarantine /Applications/Viby.app
```

## Tests

- **Desktop.** Run `npm run typecheck`, `npm run build`, and the suites for
  the files you changed. End-to-end scenarios require a desktop session.
  [Desktop test guide](docs/desktop/TESTING.md)
- **Android.** Run debug lint and the relevant instrumented tests on an
  emulator or connected device. [Android setup](README.md#android) ·
  [Android CI](.github/workflows/android-ci.yml)
- **Shared account contracts.** Run the relevant checks for both apps when
  changing account payloads or sync behavior. [Backend guide](backend/supabase/README.md#testing-changes)

## Style

- Follow the platform's existing conventions for TypeScript and Svelte on desktop, and Kotlin and Compose on Android.
- Match the existing UI: monochrome, restrained motion, no new accent colours.
- Prefer the existing components and helpers over new abstractions.
- New runtime dependencies need a clear reason and a discussion first.
- Comments should explain *why*, not *what*.

## Rules

- No ads, paywalls, tracking, analytics or telemetry. Accounts are optional and exist only for backup and sync — never to unlock playback.
- No bundled credentials, cookies, tokens, signing keys or downloaded media.
- Keep user data local; don't add network calls that aren't needed for a feature the user asked for.
- Don't commit `.env` files, `desktop/resources/python/`, caches, build output, or user data exports.
- One concern per pull request. Include screenshots for UI changes, using sample data.
- Be civil. Harassment, bigotry and bad-faith behaviour are not welcome.

## Pull requests

A good PR:

1. Explains the problem and the approach.
2. Stays focused.
3. Includes the tests you ran.
4. Updates documentation when behaviour changes.
5. Doesn't mix formatting churn with functional changes.
