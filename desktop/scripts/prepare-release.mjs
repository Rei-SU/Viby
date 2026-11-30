import { execFileSync } from 'node:child_process'
import { appendFile, writeFile } from 'node:fs/promises'
import { pathToFileURL } from 'node:url'
import { checkReleaseNotes } from '../../scripts/check-release-notes.mjs'

const stableTag = /^v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/

export function prepareRelease({ tag, repository, git }) {
  if (!stableTag.test(tag)) throw new Error('Use a stable desktop release tag (vX.Y.Z)')

  const ref = `refs/tags/${tag}`
  git('fetch', '--quiet', 'origin', '+refs/heads/main:refs/remotes/origin/main', `+${ref}:${ref}`)
  let object, commit
  try {
    object = git('rev-parse', '--verify', `${ref}^{tag}`)
    commit = git('rev-parse', '--verify', `${ref}^{commit}`)
  } catch {
    throw new Error(`Release ${tag} requires an existing annotated tag pointing to a commit`)
  }
  try {
    git('merge-base', '--is-ancestor', commit, 'refs/remotes/origin/main')
  } catch {
    throw new Error(`The commit tagged ${tag} must be on main`)
  }

  const { version } = JSON.parse(git('show', `${commit}:desktop/package.json`))
  if (tag !== `v${version}`) throw new Error(`Tag ${tag} does not match the desktop package version ${version}`)
  const notes = git('for-each-ref', '--format=%(contents)', ref)
  const errors = checkReleaseNotes(notes)
  if (errors.length) throw new Error(`Invalid release notes: ${errors.join(' ')}`)

  let previous = ''
  try {
    previous = git('describe', '--tags', '--match', 'v*', '--abbrev=0', `${commit}^`)
  } catch {
    // The first release has no comparison link.
  }
  const comparison = previous
    ? `\n\n---\n\n**Full changelog:** https://github.com/${repository}/compare/${previous}...${tag}\n`
    : '\n'
  return { object, commit, notes: notes.trimEnd() + comparison }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    const { DESKTOP_RELEASE_TAG: tag, GITHUB_REPOSITORY: repository, GITHUB_OUTPUT: output } = process.env
    const git = (...args) => execFileSync('git', args, { encoding: 'utf8' }).trimEnd()
    const { commit, object, notes } = prepareRelease({ tag, repository, git })
    await writeFile('release-notes.md', notes)
    await appendFile(output, `commit=${commit}\nobject=${object}\n`)
    console.log(`Prepared ${tag} at ${commit} on main.`)
  } catch (error) {
    console.error(error.message)
    process.exitCode = 1
  }
}
