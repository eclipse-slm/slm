/**
 * Helpers of the list editors of the service offering version wizard (port mappings, volumes, labels, environment
 * variables, service options): unique vee-validate field names and row removal.
 */
import { toRaw } from 'vue'

interface FieldNameServiceOption {
  relation?: string
  key: string
  optionType: string
}

let rowKeyCounter = 0

/**
 * Returns a function that assigns every row object of a list a key that is unique in the whole application and stays
 * the same as long as the row object lives. List editors use it as row key and as part of the vee-validate field names,
 * so fields of different rows and of different lists never share a form value.
 */
export function createRowKeyGenerator (prefix: string): (item: object) => string {
  const keys = new WeakMap<object, string>()
  return (item: object) => {
    const raw = toRaw(item)
    let key = keys.get(raw)
    if (key === undefined) {
      rowKeyCounter++
      key = `${prefix}-${rowKeyCounter}`
      keys.set(raw, key)
    }
    return key
  }
}

/** Returns a copy of `list` without `item` (compared by identity, reactive proxies and raw objects are equal). */
export function removeRow<T extends object> (list: T[], item: T): T[] {
  const rawItem = toRaw(item)
  return list.filter(row => toRaw(row) !== rawItem)
}

/** Unique vee-validate field name of a service option (the id the backend uses plus the option type). */
export function serviceOptionFieldName (serviceOption: FieldNameServiceOption, suffix: string): string {
  const relation = serviceOption.relation ? `${serviceOption.relation}|` : ''
  return `${serviceOption.optionType}|${relation}${serviceOption.key}${suffix}`
}
