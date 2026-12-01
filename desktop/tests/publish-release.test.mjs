import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { createHash, generateKeyPairSync } from 'node:crypto'
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { publishRelease, validateWindowsUpdate, verifyCandidateSignature } from '../scripts/publish-release.mjs'
import { signManifest } from '../scripts/update-manifest.mjs'

const version = '1.2.3'
const tag = 'v1.2.3'
const ref = 'a'.repeat(40)
const installer = 'Viby-windows-x64.exe'
const names = [
  installer, `${installer}.blockmap`, 'latest.yml',
  'Viby-macos-intel.dmg', 'Viby-macos-arm.dmg', 'update-manifest.json'
]
const digest = (bytes) => `sha256:${createHash('sha256').update(bytes).digest('hex')}`
const trustedKey = generateKeyPairSync('ed25519')
const publicKey = trustedKey.publicKey.export({ type: 'spki', format: 'der' }).toString('base64')
const manifestFiles = Object.fromEntries([installer, 'Viby-macos-intel.dmg', 'Viby-macos-arm.dmg']
  .map((name) => [name, digest(name).slice('sha256:'.length)]))

function signedManifest(key = trustedKey.privateKey) {
  const pem = key.export({ type: 'pkcs8', format: 'pem' })
  return { version, files: manifestFiles, signature: signManifest(version, manifestFiles, pem) }
}
const windowsHash = createHash('sha512').update(installer).digest('base64')
const { parseUpdateInfo, resolveFiles } = createRequire(import.meta.url)('electron-updater/out/providers/Provider.js')
const updateBase = new URL('https://example.invalid/releases/download/v1.2.3/')
const feed = `version: ${version}
files:
  - url: ${installer}
    sha512: ${windowsHash}
    size: ${Buffer.byteLength(installer)}
path: ${installer}
sha512: ${windowsHash}
`

async function fixture(t) {
  const dir = await mkdtemp(join(tmpdir(), 'ondavi-release-test-'))
  t.after(() => rm(dir, { recursive: true, force: true }))
  const contents = { 'latest.yml': feed, 'update-manifest.json': JSON.stringify(signedManifest()) }
  await Promise.all(names.map((name) => writeFile(join(dir, name), contents[name] ?? name)))
  return dir
}

// Replace only the HTTP transport. Record release mutations and derive the remote
// digest from the actual bytes sent to the mock API.
function fakeGitHub({
  existing, failUpload, badDigest, missingAsset, liveRef = ref, failPromotion,
  otherReleases = [], newerDuringUpload, currentLatest = 'v1.2.2'
} = {}) {
  let release = existing
  let latest = currentLatest
  const mutations = []
  const assets = existing?.draft
    ? [{ id: 9, name: 'obsolete.exe', size: 0, state: 'starter', digest: null }]
    : []
  const json = (data, status = 200) => Response.json(data, { status })

  async function fetch(url, options) {
    const target = new URL(url)
    assert.equal(options.headers.Authorization, 'Bearer fixture-token')
    const route = target.pathname.replace('/repos/example/ondavi', '')
    const method = options.method
    if (method === 'GET') {
      if (route === `/git/ref/tags/${tag}`) return json({ object: { sha: liveRef } })
      if (route === '/releases') {
        const visible = release ? [...otherReleases, release] : [...otherReleases]
        if (newerDuringUpload && assets.length === names.length) {
          visible.push(newerDuringUpload)
          latest = newerDuringUpload.tag_name
        }
        return json(visible)
      }
      if (route === '/releases/42') return json(release)
      if (route === '/releases/42/assets') {
        return json(assets.filter((asset) => asset.name !== missingAsset))
      }
    }
    mutations.push(method)
    if (method === 'POST' && route === '/releases') {
      const body = JSON.parse(options.body)
      assert.equal(body.draft, true)
      release = { id: 42, ...body }
      return json(release, 201)
    }
    assert.equal(release.draft, true, 'only drafts may be mutated')
    if (method === 'DELETE' && route.startsWith('/releases/assets/')) {
      const index = assets.findIndex((asset) => route === `/releases/assets/${asset.id}`)
      assert.notEqual(index, -1)
      assets.splice(index, 1)
      return new Response(null, { status: 204 })
    }
    if (method === 'POST' && target.host === 'uploads.github.com' && route === '/releases/42/assets') {
      const name = target.searchParams.get('name')
      if (name === failUpload) {
        failUpload = undefined
        options.body.destroy()
        return json({ message: 'fixture upload failed' }, 502)
      }
      const chunks = []
      for await (const chunk of options.body) chunks.push(chunk)
      const bytes = Buffer.concat(chunks)
      const asset = {
        id: assets.length + 10, name, state: 'uploaded', size: bytes.length,
        digest: name === badDigest ? digest('wrong bytes') : digest(bytes)
      }
      assets.push(asset)
      return json(asset, 201)
    }
    if (method === 'PATCH' && route === '/releases/42') {
      const body = JSON.parse(options.body)
      assert.deepEqual(assets.map(({ name }) => name).sort(), [...names].sort())
      assert.equal(body.draft, false)
      assert.equal(body.make_latest, 'true')
      assert.equal(body.body, '### Fixed\n- Restored playback.')
      if (failPromotion) return json({ message: 'fixture promotion failed' }, 422)
      latest = release.tag_name
      release = { ...release, ...body }
      return json(release)
    }
    assert.fail(`Unexpected GitHub request: ${method} ${url}`)
  }

  return { fetch, mutations, get latest() { return latest }, get draft() { return release?.draft } }
}

function publish(dir, github, notes = '### Fixed\n- Restored playback.') {
  return publishRelease({
    dir, tag, version, ref, notes, publicKey,
    repository: 'example/ondavi', token: 'fixture-token', fetch: github.fetch
  })
}

test('a complete package is uploaded to a draft before promotion', async (t) => {
  const github = fakeGitHub()
  await publish(await fixture(t), github)
  assert.equal(github.latest, tag)
  assert.equal(github.draft, false)
  assert.deepEqual(github.mutations, ['POST', ...names.map(() => 'POST'), 'PATCH'])
})

test('the published v0.7.0 manifest verifies with the default production trust root', async () => {
  const manifestUrl = new URL('./fixtures/update-manifest-v0.7.0.json', import.meta.url)
  const publishedManifest = JSON.parse(await readFile(manifestUrl, 'utf8'))
  assert.doesNotThrow(() => verifyCandidateSignature(publishedManifest))
  assert.throws(() => verifyCandidateSignature(signedManifest()), /trusted release key/)
})

test('the PR rehearsal signs and validates the same-version candidate without production credentials', async (t) => {
  const dir = await fixture(t)
  const packageUrl = new URL('../package.json', import.meta.url)
  const packageVersion = JSON.parse(await readFile(packageUrl, 'utf8')).version
  await rm(join(dir, 'update-manifest.json'))
  await writeFile(join(dir, 'latest.yml'), feed.replace(`version: ${version}`, `version: ${packageVersion}`))
  const candidateScript = fileURLToPath(new URL('../scripts/publish-release.mjs', import.meta.url))
  const notesFile = fileURLToPath(new URL('./fixtures/desktop-release-notes.md', import.meta.url))
  const result = spawnSync(process.execPath, [candidateScript, 'rehearse', dir, notesFile], {
    encoding: 'utf8',
    env: { ...process.env, GH_TOKEN: '', VIBY_UPDATE_KEY: '' }
  })
  assert.equal(result.status, 0, result.stderr)
  const rehearsalManifest = JSON.parse(await readFile(join(dir, 'update-manifest.json'), 'utf8'))
  assert.equal(rehearsalManifest.version, packageVersion)
  assert.equal(Buffer.from(rehearsalManifest.signature, 'base64').length, 64)
  assert.throws(() => verifyCandidateSignature(rehearsalManifest), /trusted release key/)
})

for (const name of names) {
  test(`a missing ${name} fails before any release mutation`, async (t) => {
    const dir = await fixture(t)
    const github = fakeGitHub()
    await rm(join(dir, name))
    await assert.rejects(publish(dir, github), { message: new RegExp(name.replaceAll('.', '\\.')) })
    assert.deepEqual(github.mutations, [])
    assert.equal(github.latest, 'v1.2.2')
  })
}

test('an empty installer fails before any release mutation', async (t) => {
  const dir = await fixture(t)
  const github = fakeGitHub()
  await writeFile(join(dir, installer), '')
  await assert.rejects(publish(dir, github), /empty/)
  assert.deepEqual(github.mutations, [])
})

test('a manifest for different installer bytes fails before any release mutation', async (t) => {
  const dir = await fixture(t)
  const github = fakeGitHub()
  await writeFile(join(dir, 'Viby-macos-arm.dmg'), 'different installer')
  await assert.rejects(publish(dir, github), /manifest.*installer/)
  assert.deepEqual(github.mutations, [])
})

for (const [label, replaceDigest] of [
  ['an array', (digest) => [digest]],
  ['a nested array', (digest) => [[digest]]],
  ['an uppercase string', (digest) => digest.toUpperCase()],
  ['null', () => null]
]) {
  test(`a manifest with ${label} as a digest is rejected before staging`, async (t) => {
    const dir = await fixture(t)
    const github = fakeGitHub()
    const manifest = signedManifest()
    manifest.files = { ...manifest.files, [installer]: replaceDigest(manifest.files[installer]) }
    await writeFile(join(dir, 'update-manifest.json'), JSON.stringify(manifest))
    await assert.rejects(publish(dir, github), /manifest/i)
    assert.deepEqual(github.mutations, [])
  })
}

test('a manifest above the installed client download limit blocks staging', async (t) => {
  const dir = await fixture(t)
  const github = fakeGitHub()
  const padded = JSON.stringify({ ...signedManifest(), padding: 'x'.repeat(1024 * 1024) })
  await writeFile(join(dir, 'update-manifest.json'), padded)
  await assert.rejects(publish(dir, github), /manifest.*(limit|large)/i)
  assert.deepEqual(github.mutations, [])
})

test('a valid signature from the wrong key fails before any release mutation', async (t) => {
  const dir = await fixture(t)
  const github = fakeGitHub()
  const wrongKey = generateKeyPairSync('ed25519')
  const wrongManifest = signedManifest(wrongKey.privateKey)
  const wrongPublicKey = wrongKey.publicKey.export({ type: 'spki', format: 'der' }).toString('base64')
  assert.doesNotThrow(() => verifyCandidateSignature(wrongManifest, wrongPublicKey))
  await writeFile(join(dir, 'update-manifest.json'), JSON.stringify(wrongManifest))
  await assert.rejects(publish(dir, github), /signature/i)
  assert.deepEqual(github.mutations, [])
})

for (const [label, signature] of [
  ['missing', undefined],
  ['malformed', 'bad signature'],
  ['noncanonical base64', `${signedManifest().signature}!`]
]) {
  test(`a ${label} signature blocks staging`, async (t) => {
    const dir = await fixture(t)
    const github = fakeGitHub()
    await writeFile(join(dir, 'update-manifest.json'), JSON.stringify({ ...signedManifest(), signature }))
    await assert.rejects(publish(dir, github), /signature/i)
    assert.deepEqual(github.mutations, [])
  })
}

test('release notes missing displayable sections fail before staging', async (t) => {
  const github = fakeGitHub()
  await assert.rejects(publish(await fixture(t), github, 'These notes have no sections.'), /release notes/i)
  assert.deepEqual(github.mutations, [])
})

for (const [field, damagedFeed, expected] of [
  ['version', feed.replace(version, '1.2.4'), /latest\.yml.*version/],
  ['name', feed.replace(installer, 'Other.exe'), /latest\.yml.*installer/],
  ['size', feed.replace(`size: ${Buffer.byteLength(installer)}`, 'size: 999'), /latest\.yml.*size/],
  ['SHA-512', feed.replaceAll(windowsHash, 'wrong'), /latest\.yml.*checksum/],
  ['mapping masquerading as an array', feed.replace('files:\n  - url:', 'files:\n  length: 1\n  0:\n    url:'), /latest\.yml.*array/],
  ['extra web package', `${feed}packages:\n  x64:\n    path: web.7z\n`, /latest\.yml.*packages/],
  ['overridden GitHub tag', `${feed}tag: v1.2.2\n`, /latest\.yml.*tag/],
  ['conflicting secondary checksum', feed.replace('    size:', '    sha2: wrong\n    size:'), /latest\.yml.*checksum/]
]) {
  test(`invalid Windows feed ${field} blocks staging of the final candidate`, async (t) => {
    const dir = await fixture(t)
    const github = fakeGitHub()
    await writeFile(join(dir, 'latest.yml'), damagedFeed)
    await assert.rejects(publish(dir, github), expected)
    assert.deepEqual(github.mutations, [])
  })
}

test('the installed updater resolves the canonical YAML and cannot resolve an array-like mapping', () => {
  const parse = (yaml) => parseUpdateInfo(yaml, 'latest.yml', updateBase)
  const [file] = resolveFiles(parse(feed), updateBase)
  assert.equal(file.url.href, new URL(installer, updateBase).href)
  assert.equal(file.info.sha512, windowsHash)
  const arrayLike = feed.replace('files:\n  - url:', 'files:\n  length: 1\n  0:\n    url:')
  assert.throws(() => resolveFiles(parse(arrayLike), updateBase), /map/)
})

test('the client supports legacy Windows metadata while publishing requires the modern file array', async (t) => {
  const dir = await fixture(t)
  const legacy = `version: ${version}\npath: ${installer}\nsha512: ${windowsHash}\n`
  const [file] = resolveFiles(parseUpdateInfo(legacy, 'latest.yml', updateBase), updateBase)
  assert.equal(file.url.href, new URL(installer, updateBase).href)
  await writeFile(join(dir, 'latest.yml'), legacy)
  await assert.rejects(validateWindowsUpdate(dir, version), /files.*array/)
})

test('a candidate version that electron-updater cannot parse is rejected', async (t) => {
  const dir = await fixture(t)
  const paddedVersion = '01.2.3'
  await writeFile(join(dir, 'latest.yml'), feed.replace(version, paddedVersion))
  await assert.rejects(validateWindowsUpdate(dir, paddedVersion), /latest\.yml.*version/)
})

test('Windows feed must describe the exact installer and version', async (t) => {
  const dir = await fixture(t)
  await validateWindowsUpdate(dir, version)
  await assert.rejects(validateWindowsUpdate(dir, '1.2.4'), /version/)
  await writeFile(join(dir, installer), 'different installer')
  await assert.rejects(validateWindowsUpdate(dir, version), /checksum/)
})

for (const problem of ['failUpload', 'badDigest', 'missingAsset']) {
  test(`${problem} leaves the release a draft and preserves the previous latest`, async (t) => {
    const github = fakeGitHub({ [problem]: 'Viby-macos-intel.dmg' })
    await assert.rejects(publish(await fixture(t), github))
    assert.equal(github.draft, true)
    assert.equal(github.latest, 'v1.2.2')
    assert.ok(!github.mutations.includes('PATCH'))
  })
}

test('a retry clears incomplete draft assets and publishes the verified replacement set', async (t) => {
  const github = fakeGitHub({ existing: { id: 42, draft: true, tag_name: tag } })
  await publish(await fixture(t), github)
  assert.equal(github.latest, tag)
  assert.deepEqual(github.mutations, ['DELETE', ...names.map(() => 'POST'), 'PATCH'])
})

test('an upload failure can be retried against the same partial draft', async (t) => {
  const dir = await fixture(t)
  const github = fakeGitHub({ failUpload: 'Viby-macos-arm.dmg' })
  await assert.rejects(publish(dir, github), /HTTP 502/)
  assert.equal(github.latest, 'v1.2.2')
  await publish(dir, github)
  assert.equal(github.latest, tag)
  assert.equal(github.mutations.filter((method) => method === 'DELETE').length, 2)
  assert.equal(github.mutations.filter((method) => method === 'PATCH').length, 1)
})

test('a rejected promotion leaves the verified package in the draft', async (t) => {
  const github = fakeGitHub({ failPromotion: true })
  await assert.rejects(publish(await fixture(t), github), /HTTP 422/)
  assert.equal(github.draft, true)
  assert.equal(github.latest, 'v1.2.2')
})

test('an already-public release cannot be changed by a retry', async (t) => {
  const github = fakeGitHub({ existing: { id: 42, draft: false, tag_name: tag } })
  await assert.rejects(publish(await fixture(t), github), /already public/)
  assert.deepEqual(github.mutations, [])
})

test('a moved tag fails before any release mutation', async (t) => {
  const github = fakeGitHub({ liveRef: 'b'.repeat(40) })
  await assert.rejects(publish(await fixture(t), github), /tag.*changed/i)
  assert.deepEqual(github.mutations, [])
})

test('a newer stable desktop release prevents an older draft retry from mutating anything', async (t) => {
  const github = fakeGitHub({
    existing: { id: 42, draft: true, tag_name: tag },
    otherReleases: [{ id: 50, tag_name: 'v1.10.0', draft: false, prerelease: false }],
    currentLatest: 'v1.10.0'
  })
  await assert.rejects(publish(await fixture(t), github), /newer.*v1\.10\.0/)
  assert.deepEqual(github.mutations, [])
  assert.equal(github.latest, 'v1.10.0')
})

test('newer Android releases, desktop drafts, and prereleases do not block desktop promotion', async (t) => {
  const github = fakeGitHub({
    otherReleases: [
      { id: 50, tag_name: 'android-v2.0.0', draft: false, prerelease: false },
      { id: 51, tag_name: 'v1.3.0', draft: true, prerelease: false },
      { id: 52, tag_name: 'v1.4.0', draft: false, prerelease: true }
    ]
  })
  await publish(await fixture(t), github)
  assert.equal(github.latest, tag)
})

test('a newer external release appearing during draft upload blocks promotion', async (t) => {
  const github = fakeGitHub({
    newerDuringUpload: { id: 50, tag_name: 'v1.2.4', draft: false, prerelease: false }
  })
  await assert.rejects(publish(await fixture(t), github), /newer.*v1\.2\.4/)
  assert.equal(github.draft, true)
  assert.equal(github.latest, 'v1.2.4')
  assert.equal(github.mutations.includes('PATCH'), false)
})

test('the signer uses the tag version in the existing manifest format', async (t) => {
  const dir = await fixture(t)
  const script = fileURLToPath(new URL('../scripts/update-manifest.mjs', import.meta.url))
  const key = trustedKey.privateKey.export({ type: 'pkcs8', format: 'pem' })
  const result = spawnSync(process.execPath, [script, 'sign', dir, version], {
    env: { ...process.env, VIBY_UPDATE_KEY: key }, encoding: 'utf8'
  })
  assert.equal(result.status, 0, result.stderr)
  const signed = JSON.parse(await readFile(join(dir, 'update-manifest.json'), 'utf8'))
  assert.deepEqual(verifyCandidateSignature(signed, publicKey), signedManifest())
})

test('manual publisher validates the tag version and rejects a disposable signature before GitHub writes', async (t) => {
  const dir = await fixture(t)
  const notesFile = fileURLToPath(new URL('./fixtures/desktop-release-notes.md', import.meta.url))
  const script = fileURLToPath(new URL('../scripts/publish-release.mjs', import.meta.url))
  const result = spawnSync(process.execPath, [script, 'publish', dir, notesFile, ref], {
    env: { ...process.env, GITHUB_REF_NAME: 'main', DESKTOP_RELEASE_TAG: tag, GITHUB_REPOSITORY: 'example/ondavi', GH_TOKEN: 'fixture-token' },
    encoding: 'utf8'
  })
  assert.equal(result.status, 1)
  assert.match(result.stderr, /signature does not match the trusted release key/i)
})
