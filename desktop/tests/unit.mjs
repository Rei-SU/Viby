import { execFileSync } from 'node:child_process'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

/**
 * Runs the Node-side suites (no app required).
 *
 *   node tests/unit.mjs lyrics library
 *   node tests/unit.mjs            # regular suites
 *   node tests/unit.mjs catalog-live resolver-live
 */
const suites = {
  resolver: { file: 'resolver.test.ts', electron: true },
  'resolver-live': { file: 'resolver-live.test.ts', electron: true },
  'resolver-cooldown': { file: 'resolver-cooldown.test.ts', electron: true },
  innertube: { file: 'innertube.test.ts' },
  catalog: { file: 'catalog.test.ts' },
  'catalog-live': { file: 'catalog-live.test.ts' },
  thumbs: { file: 'thumbs.test.ts' },
  'artist-shelves': { file: 'artist-shelves.test.ts' },
  library: { file: 'library.test.ts', electron: true },
  'artist-credits': { file: 'artist-credits.test.ts' },
  'audio-track-pick': { file: 'audio-track-pick.test.ts' },
  'entity-lookup': { file: 'entity-lookup.test.ts' },
  'artist-releases': { file: 'artist-releases.test.ts' },
  'artist-queue': { file: 'artist-queue.test.ts' },
  'queue-session': { file: 'queue-session.test.ts' },
  'track-metadata': { file: 'track-metadata.test.ts' },
  'track-title': { file: 'track-title.test.ts' },
  'track-match': { file: 'track-match.test.ts' },
  'pixel-scramble': { file: 'pixel-scramble.test.ts' },
  startup: { file: 'startup.test.ts', electron: true },
  lyrics: { file: 'lyrics.test.ts', electron: true },
  spotify: { file: 'spotify-import.test.ts' },
  import: { file: 'import-adapters.test.ts' },
  'downloads-store': { file: 'downloads-store.test.ts', electron: true },
  'downloads-manager': { file: 'downloads-manager.test.ts', electron: true },
  'audio-cache': { file: 'audio-cache.test.ts', electron: true },
  'cache-policy': { file: 'cache-policy.test.ts' },
  'recording-alias': { file: 'recording-alias.test.ts', electron: true },
  'download-jobs': { file: 'download-jobs.test.ts' },
  'lyrics-sync': { file: 'lyrics-sync.test.ts' },
  'download-groups': { file: 'download-groups.test.ts' },
  'library-items': { file: 'library-items.test.ts' },
  listening: { file: 'listening.test.ts' },
  'player-source': { file: 'player-source.test.ts' },
  'rail-fit': { file: 'rail-fit.test.ts' },
  images: { file: 'images.test.ts', electron: true },
  network: { file: 'network.test.ts', electron: true },
  version: { file: 'version.test.ts' },
  discord: { file: 'discord.test.ts' },
  'bounded-body': { file: 'bounded-body.test.ts' },
  'main-guards': { file: 'main-guards.test.ts' },
  updates: { file: 'updates.test.ts' },
  'release-notes': { file: 'release-notes.test.ts' },
  changelog: { file: 'changelog.test.ts' },
  'account-compare': { file: 'account-compare.test.ts' },
  'account-bootstrap': { file: 'account-bootstrap.test.ts', electron: true },
  'account-outbox': { file: 'account-outbox.test.ts', electron: true },
  'account-records': { file: 'account-records.test.ts', electron: true },
  'account-sync': { file: 'account-sync.test.ts', electron: true },
  'account-tokens': { file: 'account-tokens.test.ts', electron: true },
  'account-otp': { file: 'account-otp.test.ts' },
  'account-auth-errors': { file: 'account-auth-errors.test.ts', electron: true },
  'account-edge': { file: 'account-edge.test.ts' },
  connect: { file: 'connect.test.ts' },
  'device-clock': { file: 'device-clock.test.ts' },
  'library-root': { file: 'library-root.test.ts', electron: true }
}

const requested = process.argv.slice(2)
const unknown = requested.filter((name) => !suites[name])

if (unknown.length > 0) {
  console.error(`Unknown suite(s): ${unknown.join(', ')}`)
  console.error(`Available: ${Object.keys(suites).join(', ')}`)
  process.exit(2)
}

const selected = requested.length > 0 ? requested : Object.keys(suites).filter((name) => !name.endsWith('-live'))
// On Windows, bin/esbuild is a Node.js shim, so it must be run through Node.
// On macOS/Linux npm replaces it with the native esbuild executable, so run it
// directly. The `.bin` shim is not resolvable by execFileSync on Windows.
const esbuildEntry = join(process.cwd(), 'node_modules', 'esbuild', 'bin', 'esbuild')
const esbuildCommand = process.platform === 'win32' ? process.execPath : esbuildEntry

let failures = 0
for (const name of selected) {
  const suite = suites[name]
  const out = join(tmpdir(), `viby-${name}.mjs`)

  const args = [
    ...(process.platform === 'win32' ? [esbuildEntry] : []),
    `tests/${suite.file}`,
    '--bundle',
    '--platform=node',
    '--format=esm',
    '--alias:@shared=./src/shared',
    ...(suite.electron ? ['--alias:electron=./tests/electron-stub.ts'] : []),
    `--outfile=${out}`,
    '--log-level=warning'
  ]

  console.log(`\n▶ ${name}`)
  try {
    execFileSync(esbuildCommand, args, { stdio: 'inherit' })
    execFileSync(process.execPath, [out], { stdio: 'inherit' })
  } catch {
    failures++
  }
}

console.log(`\n${failures === 0 ? 'ALL SUITES PASSED' : `${failures} SUITE(S) FAILED`}`)
process.exit(failures === 0 ? 0 : 1)
