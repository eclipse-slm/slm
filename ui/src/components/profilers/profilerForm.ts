import type { AnsibleAction, Profiler, ProfilerDTOApi } from '@/api/resource-management/client'

export interface ProfilerFormData {
  name: string
  repo: string
  ref: string
  playbook: string
}

export interface ProfilerForm {
  isFormValid: boolean
  formData: ProfilerFormData
}

export const DEFAULT_BRANCH = 'main'
export const DEFAULT_PLAYBOOK = 'run.yml'
/** Playbook contract of profilers created in the form (Resource Management rejects profilers without one). */
export const DEFAULT_PLAYBOOK_CONTRACT = '1.0'
export const DEFAULT_CONNECTION_TYPES = ['ssh']

export function newProfilerFormData(): ProfilerFormData {
  return { name: '', repo: '', ref: DEFAULT_BRANCH, playbook: DEFAULT_PLAYBOOK }
}

export function profilerToFormData(profiler: Profiler): ProfilerFormData {
  return {
    name: profiler.name,
    repo: profiler.action?.repo ?? '',
    ref: profiler.action?.ref ?? DEFAULT_BRANCH,
    playbook: profiler.action?.playbook ?? DEFAULT_PLAYBOOK,
  }
}

/**
 * Builds the request of the form. Fields the form does not show (image, connection types, playbook contract, ...) are
 * kept from the original profiler; a new profiler gets the defaults above.
 */
export function buildProfilerRequest(form: ProfilerFormData, id: string, original?: Profiler): ProfilerDTOApi {
  const action: Record<string, unknown> = {
    connectionTypes: DEFAULT_CONNECTION_TYPES,
    ...original?.action,
    actionClass: 'AnsibleAction',
    actionType: 'RUN',
    repo: form.repo.trim(),
    ref: form.ref.trim(),
    playbook: form.playbook.trim(),
  }
  const playbookContract = (original as { playbookContract?: string } | undefined)?.playbookContract
    ?? DEFAULT_PLAYBOOK_CONTRACT
  return {
    id,
    name: form.name.trim(),
    playbookContract,
    action: action as unknown as AnsibleAction,
  } as ProfilerDTOApi
}

export function isNameTaken(name: string, profilers: Profiler[], ownId?: string): boolean {
  const wanted = name.trim().toLowerCase()
  return profilers.some(p => p.id !== ownId && p.name.trim().toLowerCase() === wanted)
}
