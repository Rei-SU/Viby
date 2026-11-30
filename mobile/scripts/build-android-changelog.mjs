#!/usr/bin/env node
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { collectEntries } from '../../scripts/release-changelog.mjs'
import { checkReleaseNotes } from '../../scripts/check-release-notes.mjs'

const mobile = join(dirname(fileURLToPath(import.meta.url)), '..')
const root = join(mobile, '..')
const tagPrefix = 'android-v'
const versionPattern = /^(0|[1-9]\d{0,3})\.(0|[1-9]\d{0,2})\.(0|[1-9]\d{0,2})$/
const tagSignature = /-----BEGIN (PGP SIGNATURE|SSH SIGNATURE|SIGNED MESSAGE)-----\r?\n[\s\S]*?\r?\n-----END \1-----\s*$/
const repo = process.env.GITHUB_REPOSITORY || 'Rei-SU/Ondavi'
const requireCurrent = process.env.ONDAVI_REQUIRE_ANDROID_CHANGELOG === '1'

function git(...args) {
  return execFileSync('git', args, { cwd: root, encoding: 'utf8' })
}

function validVersion(version) {
  const parts = versionPattern.exec(version)
  return parts !== null && Number(parts[1]) <= 2099
}

function readTags() {
  if (!existsSync(join(root, '.git'))) return []

  return git(
    'for-each-ref',
    '--merged=HEAD',
    '--format=%(refname:strip=2) %(objecttype) %(taggerdate:short)',
    `refs/tags/${tagPrefix}*`
  )
    .trim()
    .split(/\r?\n/)
    .map((row) => row.split(' '))
    .filter(([name, type]) => type === 'tag' && validVersion(name.slice(tagPrefix.length)))
    .map(([name, , date]) => {
      const contents = git('for-each-ref', '--format=%(contents)', `refs/tags/${name}`)
      const notes = contents.replace(tagSignature, '')
      return { version: name.slice(tagPrefix.length), date, notes }
    })
}

function validateRelease(version, tags) {
  if (!validVersion(version)) throw new Error(`Invalid Android release version "${version}" in package.json.`)
  const tag = `${tagPrefix}${version}`
  const current = tags.find((entry) => entry.version === version)
  if (!current) throw new Error(`Add an annotated ${tag} tag to the release commit.`)
  if (git('rev-parse', `refs/tags/${tag}^{commit}`).trim() !== git('rev-parse', 'HEAD').trim()) {
    throw new Error(`${tag} must point to the commit being built.`)
  }
  const errors = checkReleaseNotes(current.notes)
  if (errors.length) throw new Error(`Release notes for ${tag} need changes:\n- ${errors.join('\n- ')}`)
}

try {
  const { version } = JSON.parse(readFileSync(join(root, 'desktop', 'package.json'), 'utf8'))
  const tags = readTags()
  if (requireCurrent) validateRelease(version, tags)

  const entries = validVersion(version)
    ? collectEntries(tags, version, repo).map((entry) => ({
        ...entry,
        url: `https://github.com/${repo}/releases/tag/${tagPrefix}${entry.version}`
      }))
    : []
  if (requireCurrent && !entries.some((entry) => entry.version === version)) {
    throw new Error(`Release notes for ${tagPrefix}${version} contain no displayable entries.`)
  }

  const output = process.argv[2] ?? join(mobile, 'app', 'build', 'generated', 'androidReleaseNotes')
  const file = join(output, 'android-release-notes.json')
  mkdirSync(dirname(file), { recursive: true })
  writeFileSync(file, `${JSON.stringify({ entries }, null, 2)}\n`)
  console.log(`android changelog: ${entries.length} release(s) baked`)
} catch (error) {
  console.error(`android changelog: ${error.message}`)
  process.exitCode = 1
}
