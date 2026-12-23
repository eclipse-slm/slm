import { describe, expect, it } from 'vitest'
import { serviceOptionMixin } from './serviceOptionUtil'

const rulesFor = (serviceOption: Record<string, unknown>, definitionMode = false) =>
  serviceOptionMixin.methods.getValidationRulesForServiceOption(serviceOption, definitionMode)

describe('getValidationRulesForServiceOption', () => {
  it('rejects an empty value of a required, editable option when ordering', () => {
    const rule = rulesFor({ optionType: 'ENVIRONMENT_VARIABLE', valueType: 'STRING', required: true, editable: true })
    expect(rule.isValidSync('')).toBe(false)
    expect(rule.isValidSync('value')).toBe(true)
  })

  it('keeps the default value optional in the wizard', () => {
    const rule = rulesFor({ optionType: 'ENVIRONMENT_VARIABLE', valueType: 'STRING', required: true, editable: true }, true)
    expect(rule.isValidSync('')).toBe(true)
  })

  it('does not require options the user cannot edit or the backend fills in', () => {
    expect(rulesFor({ optionType: 'ENVIRONMENT_VARIABLE', valueType: 'STRING', required: true, editable: false })
      .isValidSync('')).toBe(true)
    expect(rulesFor({ optionType: 'ENVIRONMENT_VARIABLE', valueType: 'AUTO_GENERATED_UUID', required: true, editable: true })
      .isValidSync('')).toBe(true)
  })

  it('requires a required port and accepts any volume path', () => {
    const port = rulesFor({ optionType: 'PORT', valueType: 'PORT', required: true, editable: true })
    expect(port.isValidSync(undefined)).toBe(false)
    expect(port.isValidSync(8080)).toBe(true)
    const volume = rulesFor({ optionType: 'VOLUME', valueType: 'VOLUME', required: false, editable: true })
    expect(volume.isValidSync('/data')).toBe(true)
    expect(volume.isValidSync('named_volume')).toBe(true)
  })
})
