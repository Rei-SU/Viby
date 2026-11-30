type Manifest = {
  version: string
  files: Record<string, string>
  signature: string
}

export const MAX_UPDATE_JSON_BYTES: number
export function manifestPayload(version: string, files: Record<string, string>): Buffer
export function parseManifest(payload: unknown): Manifest | null
export function verifyManifestSignature(manifest: Manifest, publicKeyBase64: string): boolean
