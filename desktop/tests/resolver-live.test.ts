/** Live yt-dlp smoke test. Run with node tests/unit.mjs resolver-live. */
import assert from 'node:assert/strict'
import { performance } from 'node:perf_hooks'
import { runnerInfo } from '../src/main/ytdlp/binary'
import { Resolver } from '../src/main/ytdlp/resolver'

const runner = await runnerInfo()
assert.equal(runner.runtime, 'bundled', 'yt-dlp uses the bundled Python runtime')
const id = 'dQw4w9WgXcQ'
const started = performance.now()
const result = await new Resolver().resolve(id)
const elapsed = Math.round(performance.now() - started)
assert.equal(result.track.id, id)
assert.ok(result.track.title.trim())
assert.match(result.stream.url, /^https?:\/\//)
assert.equal(result.stream.kind, 'remote')
console.log(`  PASS  live yt-dlp resolved a playable ${result.stream.ext} stream in ${elapsed}ms`)
