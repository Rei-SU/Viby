import { execFileSync } from 'node:child_process'
import { createHash, generateKeyPairSync } from 'node:crypto'
import { createReadStream } from 'node:fs'
import { readFile, readdir, stat } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { checkReleaseNotes } from '../../scripts/check-release-notes.mjs'
import { parseReleaseNotes, parseTagVersion } from '../../scripts/release-changelog.mjs'
import { MAX_UPDATE_JSON_BYTES, parseManifest, verifyManifestSignature } from '../src/shared/update-manifest.mjs'

// The key shipped in v0.7.0 (5bebb279912dc9af206601bf2fc77ce6414d332f,
// src/main/update-key.ts). The candidate checkout cannot redefine that trust.
const RELEASE_PUBLIC_KEY = 'MCowBQYDK2VwAyEAm1zE+wj7lkKH7or9x3KSaShzbIcKTlEgOqbB674RltU='

const windowsInstaller = 'Viby-windows-x64.exe'
const installers = [windowsInstaller, 'Viby-macos-intel.dmg', 'Viby-macos-arm.dmg']
const buildAssets = [...installers, `${windowsInstaller}.blockmap`, 'latest.yml']
const manifestName = 'update-manifest.json'
const releaseAssets = [...buildAssets, manifestName]

async function requireFiles(dir, names) {
  const entries = await readdir(dir, { withFileTypes: true })
  const files = []
  for (const name of names) {
    if (!entries.find((entry) => entry.name === name)?.isFile()) {
      throw new Error(`Missing regular release file: ${name}`)
    }
    const path = join(dir, name)
    const { size } = await stat(path)
    if (size === 0) throw new Error(`Release file is empty: ${name}`)
    files.push({ name, path, size })
  }
  const extra = entries.find((entry) => !names.includes(entry.name))
  if (extra) throw new Error(`Unexpected release file: ${extra.name}`)
  return files
}

async function hashFile(path, algorithm, encoding) {
  const hash = createHash(algorithm)
  for await (const chunk of createReadStream(path)) hash.update(chunk)
  return hash.digest(encoding)
}

export async function validateWindowsUpdate(dir, version) {
  // Use the same YAML and SemVer implementations as the locked updater.
  const require = createRequire(import.meta.url)
  const updaterRequire = createRequire(require.resolve('electron-updater/package.json'))
  const { load } = updaterRequire('js-yaml')
  const { valid } = updaterRequire('semver')
  const feed = load(await readFile(join(dir, 'latest.yml'), 'utf8'))
  if (feed?.version !== version || valid(version) !== version) {
    throw new Error('latest.yml has the wrong or invalid version')
  }
  if (!Array.isArray(feed.files) || feed.files.length !== 1) {
    throw new Error('latest.yml files must be an array containing one installer')
  }
  const [file] = feed.files
  if (feed.path !== windowsInstaller || file?.url !== windowsInstaller) {
    throw new Error('latest.yml points to the wrong installer')
  }
  // GitHubProvider takes a tag from the release, then spreads the YAML over
  // it. The NSIS updater also rejects separate web installer packages.
  if (Object.hasOwn(feed, 'tag')) throw new Error('latest.yml must not override the GitHub release tag')
  if (feed.packages != null) throw new Error('latest.yml must not include web installer packages')

  const path = join(dir, windowsInstaller)
  const { size } = await stat(path)
  const sha512 = await hashFile(path, 'sha512', 'base64')
  if (feed.sha512 !== sha512 || file.sha512 !== sha512 || file.size !== size) {
    throw new Error('latest.yml installer checksum or size does not match')
  }
  if (file.sha2 != null && file.sha2 !== await hashFile(path, 'sha256', 'hex')) {
    throw new Error('latest.yml installer SHA-256 checksum does not match')
  }
}

export function verifyCandidateSignature(manifest, publicKey = RELEASE_PUBLIC_KEY) {
  const encoded = manifest?.signature
  const signature = typeof encoded === 'string' ? Buffer.from(encoded, 'base64') : Buffer.alloc(0)
  if (signature.length !== 64 || signature.toString('base64') !== encoded) {
    throw new Error('The update manifest signature is missing or malformed')
  }
  const parsed = parseManifest(manifest)
  if (!parsed) throw new Error('The update manifest is malformed')
  if (!verifyManifestSignature(parsed, publicKey)) {
    throw new Error('The update manifest signature does not match the trusted release key')
  }
  return parsed
}

export async function validateCandidate({ dir, version, notes, publicKey }) {
  const noteErrors = checkReleaseNotes(notes)
  if (noteErrors.length || parseReleaseNotes(notes).length === 0) {
    throw new Error(`Invalid release notes: ${noteErrors.join(' ') || 'no displayable sections'}`)
  }

  const files = await requireFiles(dir, releaseAssets)
  await validateWindowsUpdate(dir, version)
  const manifestFile = files.find(({ name }) => name === manifestName)
  if (manifestFile.size > MAX_UPDATE_JSON_BYTES) {
    throw new Error('The update manifest exceeds the installed client download limit')
  }
  for (const file of files) file.digest = `sha256:${await hashFile(file.path, 'sha256', 'hex')}`

  const manifest = JSON.parse(new TextDecoder().decode(await readFile(manifestFile.path)))
  const signed = verifyCandidateSignature(manifest, publicKey)
  const installerFiles = files.filter(({ name }) => installers.includes(name))
  const hasAllInstallers = Object.keys(manifest.files).length === installers.length &&
    installerFiles.every(({ name, digest }) => signed.files[name] === digest.slice('sha256:'.length))
  if (signed.version !== version || !hasAllInstallers) {
    throw new Error('The signed manifest does not describe the candidate version and all three installers')
  }
  return files
}

export async function publishRelease({
  dir, repository, token, tag, version, ref, notes, publicKey, fetch = globalThis.fetch
}) {
  const versionParts = parseTagVersion(version)
  if (!versionParts || tag !== `v${version}` || !/^[a-f0-9]{40}$/.test(ref)) {
    throw new Error('Release requires a matching stable version and tag object')
  }
  if (!token || !/^[\w.-]+\/[\w.-]+$/.test(repository)) {
    throw new Error('Release requires an explicit GitHub repository and token')
  }
  const files = await validateCandidate({ dir, version, notes, publicKey })

  const repoPath = `/repos/${repository}`
  async function request(path, { method = 'GET', data, file } = {}) {
    const host = file ? 'uploads.github.com' : 'api.github.com'
    const headers = {
      Authorization: `Bearer ${token}`,
      Accept: 'application/vnd.github+json',
      'X-GitHub-Api-Version': '2022-11-28'
    }
    const options = { method, headers, redirect: 'error', signal: AbortSignal.timeout(300_000) }
    if (file) {
      headers['Content-Type'] = 'application/octet-stream'
      headers['Content-Length'] = String(file.size)
      options.body = createReadStream(file.path)
      options.duplex = 'half'
    } else if (data) {
      headers['Content-Type'] = 'application/json'
      options.body = JSON.stringify(data)
    }
    const response = await fetch(`https://${host}${repoPath}${path}`, options)
    if (!response.ok) throw new Error(`GitHub ${method} ${path} failed (HTTP ${response.status})`)
    return response.status === 204 ? undefined : response.json()
  }

  async function list(path) {
    const items = []
    for (let page = 1; ; page++) {
      const batch = await request(`${path}?per_page=100&page=${page}`)
      items.push(...batch)
      if (batch.length < 100) return items
    }
  }

  async function checkTag() {
    const current = await request(`/git/ref/tags/${encodeURIComponent(tag)}`)
    if (current.object?.sha !== ref) throw new Error(`Release tag ${tag} changed during the build`)
  }

  async function checkPublishedReleases() {
    const releases = await list('/releases')
    const matching = releases.filter((release) => release.tag_name === tag)
    if (matching.some((release) => release.draft === false)) {
      throw new Error(`Release ${tag} is already public`)
    }
    for (const release of releases) {
      if (release.draft || release.prerelease || !release.tag_name.startsWith('v')) continue
      const parts = parseTagVersion(release.tag_name)
      if (!parts) continue
      const difference = parts.findIndex((part, index) => part !== versionParts[index])
      if (difference >= 0 && parts[difference] > versionParts[difference]) {
        throw new Error(`A newer desktop release (${release.tag_name}) is already public; refusing ${tag}`)
      }
    }
    if (matching.length > 1) throw new Error(`More than one draft exists for ${tag}`)
    return matching[0]
  }

  await checkTag()
  const metadata = { name: `Ondavi ${version}`, body: notes }
  const draft = await checkPublishedReleases() ?? await request('/releases', {
    method: 'POST',
    data: { ...metadata, tag_name: tag, draft: true, prerelease: false }
  })
  const releasePath = `/releases/${draft.id}`
  async function checkDraft() {
    const current = await request(releasePath)
    if (current.id !== draft.id || current.draft !== true || current.tag_name !== tag) {
      throw new Error(`Release ${tag} is no longer the expected draft`)
    }
  }

  await checkDraft()
  const assetPath = `${releasePath}/assets`
  for (const asset of await list(assetPath)) {
    await request(`/releases/assets/${asset.id}`, { method: 'DELETE' })
  }
  for (const file of files) {
    await request(`${assetPath}?name=${encodeURIComponent(file.name)}`, { method: 'POST', file })
  }

  const uploaded = await list(assetPath)
  if (uploaded.length !== files.length || files.some((file) => !uploaded.some((asset) =>
    asset.name === file.name && asset.state === 'uploaded' &&
    asset.size === file.size && asset.digest === file.digest
  ))) {
    throw new Error(`Draft ${tag} does not contain the complete verified asset set`)
  }
  await checkTag()
  await checkDraft()
  // The GitHub Actions publisher lock covers our runs. Check again for a
  // release written outside that lock during our uploads.
  await checkPublishedReleases()
  await request(releasePath, { method: 'PATCH', data: { ...metadata, draft: false, make_latest: 'true' } })
  console.log(`Published ${tag} with ${files.length} verified assets.`)
}

async function main() {
  const [command, dir, notesFile, ref] = process.argv.slice(2)
  if (command === 'validate-build' && dir) {
    await requireFiles(dir, buildAssets)
    return
  }
  const { version } = JSON.parse(await readFile(new URL('../package.json', import.meta.url), 'utf8'))
  if (command === 'validate-windows' && dir) {
    await validateWindowsUpdate(dir, version)
    return
  }
  if (command === 'rehearse' && dir && notesFile) {
    const notes = await readFile(notesFile, 'utf8')
    await requireFiles(dir, buildAssets)
    const { privateKey, publicKey } = generateKeyPairSync('ed25519')
    execFileSync(process.execPath, [fileURLToPath(new URL('./update-manifest.mjs', import.meta.url)), 'sign', dir], {
      stdio: 'inherit',
      env: { ...process.env, VIBY_UPDATE_KEY: privateKey.export({ type: 'pkcs8', format: 'pem' }) }
    })
    await validateCandidate({
      dir, version, notes, publicKey: publicKey.export({ type: 'spki', format: 'der' }).toString('base64')
    })
    console.log(`Rehearsed desktop candidate v${version}, including notes, Windows feed and test signature.`)
    return
  }
  if (command === 'publish' && dir && notesFile && ref) {
    const tag = process.env.DESKTOP_RELEASE_TAG
    if (!tag?.startsWith('v')) throw new Error('Publishing requires the prepared desktop release tag')
    await publishRelease({
      dir, version: tag.slice(1), ref, notes: await readFile(notesFile, 'utf8'),
      tag, repository: process.env.GITHUB_REPOSITORY,
      token: process.env.GH_TOKEN
    })
    return
  }
  throw new Error('Expected validate-build, validate-windows, rehearse, or publish with a candidate directory')
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  await main().catch((error) => {
    console.error(error.message)
    process.exitCode = 1
  })
}
