import type {WindowCondition, WindowConditionOperator, ProductionWindowProfile} from '@/api/resource-management/client'

/** IDTA 02067 Production Calendar, the default calendar submodel of a profile. */
export const PRODUCTION_CALENDAR_SEMANTIC_ID = 'https://admin-shell.io/idta/SubmodelTemplate/ProductionCalendar/1/0'
export const DEFAULT_WINDOW_VARIABLES = ['X-MAINTENANCE']
export const DEFAULT_TIMEOUT_MINUTES = 24 * 60
export const DEFAULT_POLL_INTERVAL_SECONDS = 60
export const MIN_POLL_INTERVAL_SECONDS = 10
export const WINDOW_VARIABLE_PATTERN = /^X-[A-Z0-9-]+$/

export const CONDITION_OPERATORS: WindowConditionOperator[] = [
  'EQUALS', 'NOT_EQUALS', 'IN', 'NOT_IN', 'LESS_THAN', 'GREATER_THAN',
] as WindowConditionOperator[]

/** Numbers are kept as strings or numbers: text fields of type number deliver strings. */
type NumberInput = number | string | null | undefined

export interface ConditionFormData {
  submodelSemanticId: string
  idShortPath: string
  operator: WindowConditionOperator
  values: string[]
  timestampPath: string
  maxAgeSeconds: NumberInput
  description: string
}

export interface ProfileFormData {
  name: string
  description: string
  calendarSemanticId: string
  windowVariables: string[]
  nonProductionTime: boolean
  minRemainingWindowMinutes: NumberInput
  maxCalendarAgeMinutes: NumberInput
  timeoutMinutes: NumberInput
  pollIntervalSeconds: NumberInput
  conditions: ConditionFormData[]
}

export function newConditionFormData(): ConditionFormData {
  return {
    submodelSemanticId: '',
    idShortPath: '',
    operator: 'EQUALS' as WindowConditionOperator,
    values: [],
    timestampPath: '',
    maxAgeSeconds: null,
    description: '',
  }
}

export function newProfileFormData(): ProfileFormData {
  return {
    name: '',
    description: '',
    calendarSemanticId: PRODUCTION_CALENDAR_SEMANTIC_ID,
    windowVariables: [...DEFAULT_WINDOW_VARIABLES],
    nonProductionTime: false,
    minRemainingWindowMinutes: 0,
    maxCalendarAgeMinutes: null,
    timeoutMinutes: DEFAULT_TIMEOUT_MINUTES,
    pollIntervalSeconds: DEFAULT_POLL_INTERVAL_SECONDS,
    conditions: [],
  }
}

export function profileToFormData(profile: ProductionWindowProfile): ProfileFormData {
  return {
    name: profile.name ?? '',
    description: profile.description ?? '',
    calendarSemanticId: profile.calendarSemanticId ?? PRODUCTION_CALENDAR_SEMANTIC_ID,
    windowVariables: [...(profile.windowVariables ?? [])],
    nonProductionTime: profile.nonProductionTime ?? false,
    minRemainingWindowMinutes: profile.minRemainingWindowMinutes ?? 0,
    maxCalendarAgeMinutes: profile.maxCalendarAgeMinutes ?? null,
    timeoutMinutes: profile.timeoutMinutes ?? DEFAULT_TIMEOUT_MINUTES,
    pollIntervalSeconds: profile.pollIntervalSeconds ?? DEFAULT_POLL_INTERVAL_SECONDS,
    conditions: (profile.conditions ?? []).map(condition => ({
      submodelSemanticId: condition.submodelSemanticId ?? '',
      idShortPath: condition.idShortPath ?? '',
      operator: condition.operator ?? ('EQUALS' as WindowConditionOperator),
      values: [...(condition.values ?? [])],
      timestampPath: condition.timestampPath ?? '',
      maxAgeSeconds: condition.maxAgeSeconds ?? null,
      description: condition.description ?? '',
    })),
  }
}

/** Integer of a number input; null if empty or not a whole number. */
export function toInteger(value: NumberInput): number | null {
  if (value === null || value === undefined) {
    return null
  }
  const text = String(value).trim()
  if (text === '' || !/^-?\d+$/.test(text)) {
    return null
  }
  return Number.parseInt(text, 10)
}

function blankToNull(value: string | null | undefined): string | null {
  const trimmed = (value ?? '').trim()
  return trimmed === '' ? null : trimmed
}

function cleanList(values: string[] | null | undefined): string[] {
  return (values ?? []).map(v => String(v).trim()).filter(v => v !== '')
}

/** Request body of the form. The id is assigned by the backend on create. */
export function buildProfileRequest(form: ProfileFormData): ProductionWindowProfile {
  const conditions: WindowCondition[] = form.conditions.map(condition => ({
    submodelSemanticId: condition.submodelSemanticId.trim(),
    idShortPath: condition.idShortPath.trim(),
    operator: condition.operator,
    values: cleanList(condition.values),
    timestampPath: blankToNull(condition.timestampPath),
    maxAgeSeconds: toInteger(condition.maxAgeSeconds),
    description: blankToNull(condition.description),
  }))
  return {
    name: form.name.trim(),
    description: blankToNull(form.description),
    calendarSemanticId: form.calendarSemanticId.trim(),
    windowVariables: cleanList(form.windowVariables).map(v => v.toUpperCase()),
    nonProductionTime: form.nonProductionTime,
    minRemainingWindowMinutes: toInteger(form.minRemainingWindowMinutes) ?? 0,
    maxCalendarAgeMinutes: toInteger(form.maxCalendarAgeMinutes),
    timeoutMinutes: toInteger(form.timeoutMinutes) ?? DEFAULT_TIMEOUT_MINUTES,
    pollIntervalSeconds: toInteger(form.pollIntervalSeconds) ?? DEFAULT_POLL_INTERVAL_SECONDS,
    conditions,
  }
}

/** Problem of a form, as i18n key below `drawer.section.admin.production-windows.validation` plus parameters. */
export interface ProfileFormError {
  key: string
  params?: Record<string, string | number>
}

function isBlankNumber(value: NumberInput): boolean {
  return value === null || value === undefined || String(value).trim() === ''
}

/** Checks of the backend (JobGatesRestController.validate), so the dialog can tell before saving. */
export function validateProfileForm(form: ProfileFormData): ProfileFormError[] {
  const errors: ProfileFormError[] = []
  if (form.name.trim() === '') {
    errors.push({key: 'nameRequired'})
  }
  if (form.calendarSemanticId.trim() === '') {
    errors.push({key: 'calendarSemanticIdRequired'})
  }
  const variables = cleanList(form.windowVariables).map(v => v.toUpperCase())
  const invalidVariable = variables.find(v => !WINDOW_VARIABLE_PATTERN.test(v))
  if (invalidVariable !== undefined) {
    errors.push({key: 'windowVariableInvalid', params: {variable: invalidVariable}})
  }
  if (variables.length === 0 && !form.nonProductionTime && form.conditions.length === 0) {
    errors.push({key: 'windowSourceRequired'})
  }
  const timeout = toInteger(form.timeoutMinutes)
  if (timeout === null || timeout <= 0) {
    errors.push({key: 'timeoutPositive'})
  }
  const poll = toInteger(form.pollIntervalSeconds)
  if (poll === null || poll < MIN_POLL_INTERVAL_SECONDS) {
    errors.push({key: 'pollIntervalMin', params: {min: MIN_POLL_INTERVAL_SECONDS}})
  }
  const minRemaining = toInteger(form.minRemainingWindowMinutes)
  if (!isBlankNumber(form.minRemainingWindowMinutes) && (minRemaining === null || minRemaining < 0)) {
    errors.push({key: 'minRemainingNotNegative'})
  }
  const maxAge = toInteger(form.maxCalendarAgeMinutes)
  if (!isBlankNumber(form.maxCalendarAgeMinutes) && (maxAge === null || maxAge <= 0)) {
    errors.push({key: 'maxCalendarAgePositive'})
  }
  form.conditions.forEach((condition, index) => {
    const number = index + 1
    if (condition.submodelSemanticId.trim() === '' || condition.idShortPath.trim() === '') {
      errors.push({key: 'conditionPathRequired', params: {number}})
    }
    if (cleanList(condition.values).length === 0) {
      errors.push({key: 'conditionValuesRequired', params: {number}})
    }
    const hasTimestamp = blankToNull(condition.timestampPath) !== null
    const hasMaxAge = !isBlankNumber(condition.maxAgeSeconds)
    if (hasTimestamp !== hasMaxAge) {
      errors.push({key: 'conditionTimestampPair', params: {number}})
    } else if (hasMaxAge) {
      const conditionMaxAge = toInteger(condition.maxAgeSeconds)
      if (conditionMaxAge === null || conditionMaxAge <= 0) {
        errors.push({key: 'conditionMaxAgePositive', params: {number}})
      }
    }
  })
  return errors
}

export function isProfileNameTaken(name: string, profiles: ProductionWindowProfile[], ownId?: string | null): boolean {
  const wanted = name.trim().toLowerCase()
  return wanted !== '' && profiles.some(p => p.id !== ownId && (p.name ?? '').trim().toLowerCase() === wanted)
}
