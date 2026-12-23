import { describe, expect, test } from 'vitest'
import { encodeAasId } from './aasId'

// Same cases as IdEncoderTest of the aas-sdk
describe('encodeAasId', () => {
  test('encodes Base64URL without padding', () => {
    expect(encodeAasId('urn:x:1')).toBe('dXJuOng6MQ')
    expect(encodeAasId('sm-1')).toBe('c20tMQ')
  })

  test('uses the URL alphabet', () => {
    expect(encodeAasId('~~~')).toBe('fn5-')
    expect(encodeAasId('???')).toBe('Pz8_')
  })

  test('encodes UTF-8', () => {
    expect(encodeAasId('https://example.com/ids/sm/1234?x=ä'))
      .toBe('aHR0cHM6Ly9leGFtcGxlLmNvbS9pZHMvc20vMTIzND94PcOk')
  })
})
