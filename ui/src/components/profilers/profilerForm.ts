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

export function buildProfilerRequest(form: ProfilerFormData, id: string, original?: Profiler): ProfilerDTOApi {
  const action: Record<string, unknown> = {
    ...original?.action,
    actionClass: 'AnsibleAction',
    actionType: 'RUN',
    repo: form.repo.trim(),
    ref: form.ref.trim(),
    playbook: form.playbook.trim(),
  }
  return { id, name: form.name.trim(), action: action as unknown as AnsibleAction }
}

export function isNameTaken(name: string, profilers: Profiler[], ownId?: string): boolean {
  const wanted = name.trim().toLowerCase()
  return profilers.some(p => p.id !== ownId && p.name.trim().toLowerCase() === wanted)
}
