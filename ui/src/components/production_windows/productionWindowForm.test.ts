import {describe, expect, test} from 'vitest'
import type {ProductionWindowProfile} from '@/api/resource-management/client'
import {
  buildProfileRequest,
  isProfileNameTaken,
  newConditionFormData,
  newProfileFormData,
  PRODUCTION_CALENDAR_SEMANTIC_ID,
  profileToFormData,
  toInteger,
  validateProfileForm,
} from './productionWindowForm'

const keys = (form: ReturnType<typeof newProfileFormData>) => validateProfileForm(form).map(e => e.key)

describe('productionWindowForm', () => {
  test('defaults match the backend defaults', () => {
    const f = newProfileFormData()
    expect(f.calendarSemanticId).toBe(PRODUCTION_CALENDAR_SEMANTIC_ID)
    expect(f.windowVariables).toEqual(['X-MAINTENANCE'])
    expect(f.timeoutMinutes).toBe(1440)
    expect(f.pollIntervalSeconds).toBe(60)
    expect(f.maxCalendarAgeMinutes).toBeNull()
  })

  test('a new form is invalid only because of the missing name', () => {
    expect(keys(newProfileFormData())).toEqual(['nameRequired'])
    expect(keys({...newProfileFormData(), name: 'Night shift'})).toEqual([])
  })

  test('number inputs arrive as strings and are converted; empty max calendar age becomes null', () => {
    const body = buildProfileRequest({
      ...newProfileFormData(),
      name: ' Line 1 ',
      description: '  ',
      timeoutMinutes: '30',
      pollIntervalSeconds: '15',
      minRemainingWindowMinutes: '5',
      maxCalendarAgeMinutes: '',
      windowVariables: ['x-change-window', ' '],
    })
    expect(body).toMatchObject({
      name: 'Line 1',
      description: null,
      timeoutMinutes: 30,
      pollIntervalSeconds: 15,
      minRemainingWindowMinutes: 5,
      maxCalendarAgeMinutes: null,
      windowVariables: ['X-CHANGE-WINDOW'],
    })
    expect(body).not.toHaveProperty('id')
  })

  test('mirrors the backend validation', () => {
    const base = {...newProfileFormData(), name: 'P'}
    expect(keys({...base, windowVariables: ['MAINTENANCE']})).toContain('windowVariableInvalid')
    expect(keys({...base, windowVariables: [], nonProductionTime: false})).toContain('windowSourceRequired')
    expect(keys({...base, windowVariables: [], nonProductionTime: true})).toEqual([])
    expect(keys({...base, timeoutMinutes: '0'})).toContain('timeoutPositive')
    expect(keys({...base, pollIntervalSeconds: 9})).toContain('pollIntervalMin')
    expect(keys({...base, minRemainingWindowMinutes: -1})).toContain('minRemainingNotNegative')
    expect(keys({...base, maxCalendarAgeMinutes: 0})).toContain('maxCalendarAgePositive')
    expect(keys({...base, calendarSemanticId: ' '})).toContain('calendarSemanticIdRequired')
  })

  test('conditions need path, values and timestamp path together with max age', () => {
    const condition = {...newConditionFormData(), submodelSemanticId: 'urn:sm', idShortPath: 'State'}
    const base = {...newProfileFormData(), name: 'P', windowVariables: []}
    expect(keys({...base, conditions: [condition]})).toEqual(['conditionValuesRequired'])
    expect(keys({...base, conditions: [{...condition, values: ['IDLE']}]})).toEqual([])
    expect(keys({...base, conditions: [{...condition, values: ['IDLE'], timestampPath: 'Ts'}]}))
      .toEqual(['conditionTimestampPair'])
    expect(keys({...base, conditions: [{...condition, values: ['IDLE'], timestampPath: 'Ts', maxAgeSeconds: '60'}]}))
      .toEqual([])
    expect(keys({...base, conditions: [{...condition, idShortPath: '', values: ['IDLE']}]}))
      .toEqual(['conditionPathRequired'])
  })

  test('round trip of a profile keeps all fields', () => {
    const profile: ProductionWindowProfile = {
      id: 'p1',
      name: 'P',
      description: 'd',
      calendarSemanticId: 'urn:cal',
      windowVariables: ['X-MAINTENANCE'],
      nonProductionTime: true,
      minRemainingWindowMinutes: 10,
      maxCalendarAgeMinutes: 120,
      timeoutMinutes: 60,
      pollIntervalSeconds: 30,
      conditions: [{
        submodelSemanticId: 'urn:sm', idShortPath: 'State', operator: 'IN', values: ['IDLE', 'SETUP'],
        timestampPath: 'Ts', maxAgeSeconds: 300, description: null,
      }],
    }
    const {id: _id, ...rest} = profile
    expect(buildProfileRequest(profileToFormData(profile))).toEqual(rest)
  })

  test('toInteger and name check', () => {
    expect(toInteger('12')).toBe(12)
    expect(toInteger('1.5')).toBeNull()
    expect(toInteger('')).toBeNull()
    expect(isProfileNameTaken('p ', [{id: 'a', name: 'P'}])).toBe(true)
    expect(isProfileNameTaken('P', [{id: 'a', name: 'P'}], 'a')).toBe(false)
  })
})
