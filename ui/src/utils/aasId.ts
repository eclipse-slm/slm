/**
 * Encodes an AAS identifier (e.g. a semantic id) for use in a URL path as the SLM backends expect it: Base64URL of the
 * UTF-8 bytes without padding (counterpart of `org.eclipse.slm.aas.core.id.IdEncoder`).
 */
export function encodeAasId (id: string): string {
  let binary = ''
  for (const byte of new TextEncoder().encode(id)) {
    binary += String.fromCharCode(byte)
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}
