import { describe, expect, test } from 'vitest'
import type { AnsibleAction, Profiler } from '@/api/resource-management/client'
import {
  buildProfilerRequest,
  isNameTaken,
  newProfilerFormData,
  profilerToFormData,
} from './profilerForm'

const profiler: Profiler = {
  id: 'p1',
  name: 'Prof',
  // shape as received from the backend (JSON): connectionTypes is an array, not the generated Set type
  action: {
    actionClass: 'AnsibleAction',
    actionType: 'RUN',
    repo: 'https://r',
    ref: 'dev',
    playbook: 'profile.yml',
    connectionTypes: ['ssh'],
    skipable: true,
    configParameters: [{ name: 'x' }],
    parameter: [{ name: 'survey' }],
  } as unknown as AnsibleAction,
}

describe('profilerForm', () => {
  test('newProfilerFormData defaults', () => {
    const f = newProfilerFormData()
    expect(f.ref).toBe('main')
    expect(f.playbook).toBe('run.yml')
    expect(f.name).toBe('')
  })

  test('profilerToFormData maps the action', () => {
    expect(profilerToFormData(profiler)).toMatchObject({ name: 'Prof', repo: 'https://r', ref: 'dev', playbook: 'profile.yml' })
  })

  test('buildProfilerRequest sets action class and type', () => {
    const body = buildProfilerRequest({ ...newProfilerFormData(), name: 'Prof' }, 'id-1')
    expect(body.id).toBe('id-1')
    expect(body.action).toMatchObject({ actionClass: 'AnsibleAction', actionType: 'RUN' })
  })

  test('buildProfilerRequest keeps fields the form does not show', () => {
    const form = { ...profilerToFormData(profiler), repo: 'https://new' }
    const action = buildProfilerRequest(form, 'p1', profiler).action!
    expect(action.parameter).toEqual([{ name: 'survey' }])
    expect(action.connectionTypes).toEqual(['ssh'])
    expect(action.configParameters).toEqual([{ name: 'x' }])
    expect(action.skipable).toBe(true)
    expect(action.repo).toBe('https://new')
  })

  test('buildProfilerRequest keeps the playbook contract of an existing profiler', () => {
    const body = buildProfilerRequest(profilerToFormData(profiler), 'p1', { ...profiler, playbookContract: '1.0' })
    expect(body.playbookContract).toBe('1.0')
  })

  test('buildProfilerRequest gives a new profiler the default contract and connection types', () => {
    const body = buildProfilerRequest({ ...newProfilerFormData(), name: 'Prof' }, 'id-1')
    expect(body.playbookContract).toBe('1.0')
    expect(body.action!.connectionTypes).toEqual(['ssh'])
  })

  test('isNameTaken trims, ignores case and skips own id', () => {
    const existing = [{ id: 'p1', name: 'Prof Docker' }] as Profiler[]
    expect(isNameTaken(' prof docker ', existing)).toBe(true)
    expect(isNameTaken('Other', existing)).toBe(false)
    expect(isNameTaken('Prof Docker', existing, 'p1')).toBe(false)
  })
})
