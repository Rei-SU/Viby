import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { prepareRelease } from '../scripts/prepare-release.mjs'

const tag = 'v1.2.3'
const ref = `refs/tags/${tag}`
const object = 'a'.repeat(40)
const commit = 'b'.repeat(40)
const notes = '### Fixed\n- Restored playback.'

function fixture({ exists = true, annotated = true, onMain = true, version = '1.2.3', releaseNotes = notes } = {}) {
  const routes = new Map([
    [`fetch --quiet origin +refs/heads/main:refs/remotes/origin/main +${ref}:${ref}`, exists ? '' : null],
    [['rev-parse', '--verify', `${ref}^{tag}`].join(' '), annotated ? object : null],
    [['rev-parse', '--verify', `${ref}^{commit}`].join(' '), commit],
    [['merge-base', '--is-ancestor', commit, 'refs/remotes/origin/main'].join(' '), onMain ? '' : null],
    [['show', `${commit}:desktop/package.json`].join(' '), JSON.stringify({ version })],
    [['for-each-ref', '--format=%(contents)', ref].join(' '), releaseNotes],
    [['describe', '--tags', '--match', 'v*', '--abbrev=0', `${commit}^`].join(' '), 'v1.2.2']
  ])
  return {
    tag, repository: 'Rei-SU/Ondavi',
    git: (...args) => {
      const answer = routes.get(args.join(' '))
      if (answer == null) throw new Error(`Git rejected ${args.join(' ')}`)
      return answer
    }
  }
}

test('prepares the exact annotated tag on main and includes the previous version link', () => {
  const release = prepareRelease(fixture())
  assert.deepEqual(release, {
    commit, object,
    notes: `${notes}\n\n---\n\n**Full changelog:** https://github.com/Rei-SU/Ondavi/compare/v1.2.2...${tag}\n`
  })
})

for (const [changes, reason] of [
  [{ exists: false }, /Git rejected fetch/i],
  [{ annotated: false }, /annotated tag/i],
  [{ onMain: false }, /belongs to main|on main/i],
  [{ version: '1.2.4' }, /package version/i],
  [{ releaseNotes: 'invalid notes' }, /release notes/i]
]) {
  test(`rejects ${JSON.stringify(changes)}`, () => assert.throws(() => prepareRelease(fixture(changes)), reason))
}

test('rejects malformed refs before invoking Git', () => {
  assert.throws(() => prepareRelease({ ...fixture(), tag: 'v1.2.3^', git: assert.fail }), /stable/i)
})

test('the manual main release uses one environment and confines the key and write scope to the publisher', () => {
  const require = createRequire(import.meta.url)
  const { load } = createRequire(require.resolve('electron-updater'))('js-yaml')
  const workflow = name => load(readFileSync(new URL(`../../.github/workflows/${name}.yml`, import.meta.url), 'utf8'))
  const release = workflow('release')
  const check = workflow('desktop-package-check')
  assert.deepEqual(Object.keys(release.on), ['workflow_dispatch'])
  assert.deepEqual(Object.keys(check.on), ['pull_request'])
  assert.deepEqual(check.permissions, { contents: 'read' })
  assert.ok(!JSON.stringify(check).includes('VIBY_UPDATE_KEY'))

  const jobs = release.jobs
  assert.match(jobs['prepare-release'].if, /github\.ref == 'refs\/heads\/main'/)
  assert.deepEqual(jobs['publish-release'].needs, ['prepare-release', 'macos', 'windows'])
  for (const [id, job] of Object.entries(jobs)) {
    const shouldPublish = id === 'publish-release'
    assert.equal(job.environment, shouldPublish ? 'desktop-release' : undefined)
    assert.deepEqual(job.permissions ?? release.permissions, { contents: shouldPublish ? 'write' : 'read' })
    const checkout = job.steps.find(step => step.uses?.startsWith('actions/checkout@'))
    assert.equal(checkout.with['persist-credentials'], false)
    if (id === 'macos' || id === 'windows') assert.match(checkout.with.ref, /needs\.prepare-release\.outputs\.release-commit/)
  }
  const publisher = jobs['publish-release'].steps
  assert.equal(publisher[0].with.ref, '${{ github.sha }}')
  const keyUsers = Object.values(jobs).flatMap(job => job.steps.filter(step => step.env?.VIBY_UPDATE_KEY))
  assert.equal(keyUsers.length, 1)
  assert.ok(publisher.includes(keyUsers[0]))
  assert.match(keyUsers[0].run, /update-manifest\.mjs sign/)
  const inventory = publisher.findIndex(step => step.run?.includes('validate-build'))
  assert.ok(inventory >= 0 && inventory < publisher.indexOf(keyUsers[0]))
  assert.ok(publisher.indexOf(keyUsers[0]) < publisher.findIndex(step => step.run?.includes('publish-release.mjs publish')))
  assert.equal(jobs['publish-release'].concurrency.queue, 'max')
})
