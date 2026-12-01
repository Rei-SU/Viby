import assert from 'node:assert/strict'
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { mock } from 'node:test'
import { shouldReplaceZipapp } from '../src/main/ytdlp/binary'
import type { RunResult } from '../src/main/ytdlp/exec'
import { Resolver, ResolveError } from '../src/main/ytdlp/resolver'

const trackId = 'dQw4w9WgXcQ'
const unavailableId = 'aaaaaaaaaaa'
const url = `https://music.youtube.com/watch?v=${trackId}`
const bestUrl = 'https://example.invalid/best.m4a'
const cappedUrl = 'https://example.invalid/capped.m4a'
let calls = 0

function audioFormat(url: string, abr: number) {
  return { url, abr, ext: 'm4a', protocol: 'https', vcodec: 'none', acodec: 'aac' }
}

function fakeResolver() {
  return new Resolver(
    async (_command, args): Promise<RunResult> => {
      calls++
      if (args.at(-1)?.endsWith(unavailableId)) {
        return { code: 1, stdout: 'null', stderr: 'ERROR: This video is unavailable', timedOut: false }
      }
      return {
        code: 0,
        stdout: JSON.stringify({
          id: trackId, title: 'Never Gonna Give You Up',
          artist: 'Rick Astley', album: 'Whenever You Need Somebody', duration: 213,
          thumbnail: 'https://example.invalid/cover.jpg', webpage_url: url,
          formats: [audioFormat(bestUrl, 130), audioFormat(cappedUrl, 58)]
        }),
        stderr: '',
        timedOut: false
      }
    },
    async () => ({ command: 'fake', prefix: [], path: 'fake', kind: 'binary' })
  )
}

function failureKind(kind: ResolveError['kind']) {
  return (error: unknown) => error instanceof ResolveError && error.kind === kind
}

assert.equal(shouldReplaceZipapp('2026.10.26', '2026.08.19'), true)
assert.equal(shouldReplaceZipapp('2026.10.21', '2026.10.26'), false)
assert.equal(shouldReplaceZipapp('2026.10.26', '2026.10.26'), false)
assert.equal(shouldReplaceZipapp('2026.10.26', null), true)
assert.equal(shouldReplaceZipapp('nightly', '2026.10.26'), false)
assert.equal(shouldReplaceZipapp('2026.10.26', '2026.10.26.1'), false)
console.log('  PASS  bundled yt-dlp replaces only stale or unknown managed versions')

const dir = mkdtempSync(join(tmpdir(), 'ondavi-resolver-test-'))
mock.timers.enable({ apis: ['setTimeout'] })
try {
  const resolver = fakeResolver()
  await assert.rejects(resolver.resolve(unavailableId), failureKind('unavailable'))
  await assert.rejects(resolver.resolve('https://music.youtube.com/playlist?list=test'), failureKind('playlist'))
  const controller = new AbortController()
  controller.abort()
  await assert.rejects(resolver.resolve(trackId, { signal: controller.signal }), failureKind('cancelled'))
  assert.equal(calls, 1, 'playlist and cancelled requests never run yt-dlp')
  console.log('  PASS  null output, playlists, and cancellation return the expected errors')

  const best = await resolver.resolve(trackId)
  assert.equal(best.stream.url, bestUrl)
  assert.equal(await resolver.resolve(url), best)
  assert.ok(resolver.hasCached(trackId))
  assert.ok(!resolver.hasCached(trackId, 64))
  const capped = await resolver.resolve(trackId, { maxKbps: 64 })
  assert.equal(capped.stream.url, cappedUrl)
  assert.equal(capped.stream.bitrateKbps, 58)
  assert.equal(await resolver.resolve(url, { maxKbps: 64 }), capped)
  assert.equal(calls, 3, 'only cache misses run yt-dlp')
  console.log('  PASS  cache keys normalize video IDs and keep quality tiers separate')

  const file = join(dir, 'stream-urls.json')
  resolver.attachUrlCache(file)
  mock.timers.runAll()
  const restarted = fakeResolver()
  restarted.attachUrlCache(file)
  assert.deepEqual(await restarted.resolve(trackId), best)
  assert.deepEqual(await restarted.resolve(url, { maxKbps: 64 }), capped)
  assert.equal(calls, 3, 'both quality tiers survived restart without another yt-dlp call')
  console.log('  PASS  both quality tiers survive a resolver restart')
} finally {
  mock.timers.reset()
  rmSync(dir, { recursive: true, force: true })
}
