const TAG_RE = /^v?(\d+)\.(\d+)\.(\d+)$/

/** `[major, minor, patch]`, or null for a tag we do not ship notes for. */
export function parseTagVersion(tag) {
  const match = TAG_RE.exec(tag.trim())
  return match ? [Number(match[1]), Number(match[2]), Number(match[3])] : null
}

function compareParts(left, right) {
  for (let index = 0; index < 3; index++) {
    if (left[index] !== right[index]) return Math.sign(left[index] - right[index])
  }
  return 0
}

/**
 * Turn one tag message into sections of plain, display-ready bullets.
 *
 * Prose between sections (platform caveats, for example) is left out of the
 * sheet; it still reaches the GitHub release body.
 */
export function parseReleaseNotes(markdown) {
  const sections = []
  let current = null

  for (const raw of String(markdown ?? '').split(/\r?\n/)) {
    const line = raw.trim()
    const heading = /^###\s+(.+?)\s*$/.exec(line)
    if (heading) {
      current = { title: heading[1], items: [] }
      sections.push(current)
      continue
    }
    if (/^#{1,6}\s/.test(line)) {
      current = null
      continue
    }
    if (!current) continue
    const bullet = /^[-*]\s+(.+)$/.exec(line)
    if (!bullet) continue
    const text = plainText(bullet[1])
    if (text) current.items.push(text)
  }

  return sections.filter((section) => section.items.length > 0)
}

/** The sheet renders text, not Markdown, so drop the inline markers. */
function plainText(value) {
  return value
    .replace(/\[([^\]]+)\]\([^)]*\)/g, '$1')
    .replace(/\*\*([^*]+)\*\*/g, '$1')
    .replace(/`([^`]+)`/g, '$1')
    .replace(/\s+/g, ' ')
    .trim()
}

/**
 * Newest first, never newer than the running version, and only tags that
 * actually carry notes. `repo` is the GitHub `owner/name` for the notes link.
 */
export function collectEntries(tags, currentVersion, repo = 'Rei-SU/Ondavi') {
  const current = parseTagVersion(currentVersion)
  if (!current) return []

  return tags
    .map((tag) => ({ ...tag, parts: parseTagVersion(tag.version) }))
    .filter((tag) => tag.parts && compareParts(tag.parts, current) <= 0)
    .sort((left, right) => compareParts(right.parts, left.parts))
    .map((tag) => ({
      version: tag.version.replace(/^v/, ''),
      date: tag.date ?? '',
      url: `https://github.com/${repo}/releases/tag/v${tag.version.replace(/^v/, '')}`,
      sections: parseReleaseNotes(tag.notes)
    }))
    .filter((entry) => entry.sections.length > 0)
}
