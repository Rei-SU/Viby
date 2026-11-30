import { parseManifest, verifyManifestSignature } from '../shared/update-manifest.mjs'
import { UpdateIntegrityError } from './updater'
import { UPDATE_PUBLIC_KEY } from './update-key'

export { manifestPayload } from '../shared/update-manifest.mjs'

export type SignedManifest = {
  version: string
  /** Artifact name -> sha256 (hex). */
  files: Record<string, string>
}

/**
 * Verify a signed manifest. Returns null when this build has no key pinned
 * (the feature is not enabled yet); throws on anything that is present but
 * untrustworthy, so an attacker cannot downgrade verification by corrupting it.
 */
export function verifyManifest(
  payload: unknown,
  publicKeyBase64: string = UPDATE_PUBLIC_KEY
): SignedManifest | null {
  if (!publicKeyBase64) return null

  const manifest = parseManifest(payload)
  if (!manifest) {
    throw new UpdateIntegrityError('The update manifest is malformed.')
  }

  let valid = false
  try {
    valid = verifyManifestSignature(manifest, publicKeyBase64)
  } catch {
    throw new UpdateIntegrityError('The update manifest could not be verified.')
  }
  if (!valid) throw new UpdateIntegrityError('The update signature is invalid.')

  return { version: manifest.version, files: manifest.files }
}
