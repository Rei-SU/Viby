import { createPublicKey, verify } from 'node:crypto'

export const MAX_UPDATE_JSON_BYTES = 1024 * 1024

// The same canonical bytes are used by the signer and by installed clients.
export function manifestPayload(version, files) {
  const lines = Object.keys(files)
    .sort()
    .map((name) => `${name} ${files[name]}`)
  return Buffer.from(`${version}\n${lines.join('\n')}\n`, 'utf8')
}

export function parseManifest(payload) {
  if (
    !payload ||
    typeof payload.version !== 'string' ||
    typeof payload.signature !== 'string' ||
    !payload.files ||
    typeof payload.files !== 'object' ||
    Array.isArray(payload.files)
  ) {
    return null
  }

  const files = {}
  for (const [name, digest] of Object.entries(payload.files)) {
    if (typeof digest !== 'string' || !/^[0-9a-f]{64}$/.test(digest)) return null
    files[name] = digest
  }
  return { version: payload.version, files, signature: payload.signature }
}

export function verifyManifestSignature(manifest, publicKeyBase64) {
  const key = createPublicKey({
    key: Buffer.from(publicKeyBase64, 'base64'),
    format: 'der',
    type: 'spki'
  })
  const payload = manifestPayload(manifest.version, manifest.files)
  return verify(null, payload, key, Buffer.from(manifest.signature, 'base64'))
}
