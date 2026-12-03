import type { GetCapabilities200ResponseInner } from '@/api/resource-management/client'

export type CapabilityClass = 'DeploymentCapability' | 'BaseConfigurationCapability'
export type FormCapabilityType = 'SETUP' | 'DEPLOY'
export type FormActionType = 'INSTALL' | 'UNINSTALL' | 'DEPLOY' | 'UNDEPLOY'

export interface ActionFormData {
  repo: string
  ref: string
  playbook: string
  // Imported action fields the form does not edit (image, connectionTypes, timeoutMinutes, ...); sent unchanged
  extra?: Record<string, unknown>
}

export interface CapabilityFormData {
  name: string
  logo: string // '' = use fallback
  capabilityClass: CapabilityClass
  supportedDeploymentTypes: string[] // DeploymentType values
  types: FormCapabilityType[]
  actions: Partial<Record<FormActionType, ActionFormData>>
  // Playbook contract (MAJOR.MINOR) the Ansible actions were written for
  playbookContract: string
  // Set by an import: the fixed id of the imported capability, so that importing it again updates it
  id?: string
  // Imported actions the form cannot edit (e.g. UPDATE, SCALE_UP); sent unchanged
  extraActions?: Record<string, unknown>
  // Imported capability fields the form does not edit (e.g. clusterMemberTypes); sent unchanged
  extra?: Record<string, unknown>
}

export interface CapabilityForm {
  isFormValid: boolean
  formData: CapabilityFormData
}

export const DEFAULT_BRANCH = 'main'

// Playbook contract supported by this SLM version (see PlaybookContract of the ansible_service)
export const DEFAULT_PLAYBOOK_CONTRACT = '1.0'

export const PLAYBOOK_CONTRACT_PATTERN = /^\d+\.\d+$/

const DEFAULT_PLAYBOOKS: Record<FormActionType, string> = {
  INSTALL: 'install.yml',
  UNINSTALL: 'uninstall.yml',
  DEPLOY: 'deploy.yml',
  UNDEPLOY: 'undeploy.yml',
}

const TYPE_ORDER: FormCapabilityType[] = ['SETUP', 'DEPLOY']

export const ACTIONS_BY_TYPE: Record<FormCapabilityType, FormActionType[]> = {
  SETUP: ['INSTALL', 'UNINSTALL'],
  DEPLOY: ['DEPLOY', 'UNDEPLOY'],
}

export function newActionFormData(actionType?: FormActionType): ActionFormData {
  return { repo: '', ref: DEFAULT_BRANCH, playbook: actionType ? DEFAULT_PLAYBOOKS[actionType] : '' }
}

export function newCapabilityFormData(): CapabilityFormData {
  return {
    name: '',
    logo: '',
    capabilityClass: 'DeploymentCapability',
    supportedDeploymentTypes: [],
    types: [],
    actions: {},
    playbookContract: DEFAULT_PLAYBOOK_CONTRACT,
  }
}

export function allowedTypes(cls: CapabilityClass): FormCapabilityType[] {
  return cls === 'BaseConfigurationCapability' ? ['SETUP'] : ['SETUP', 'DEPLOY']
}

export function effectiveTypes(form: CapabilityFormData): FormCapabilityType[] {
  if (form.capabilityClass === 'BaseConfigurationCapability') {
    return ['SETUP']
  }
  const allowed = allowedTypes(form.capabilityClass)
  return TYPE_ORDER.filter(t => allowed.includes(t) && form.types.includes(t))
}

export function requiredActions(form: CapabilityFormData): FormActionType[] {
  return effectiveTypes(form).flatMap(t => ACTIONS_BY_TYPE[t])
}

export function hasActionErrors(
  actionType: FormActionType,
  errors: Record<string, string | undefined>,
): boolean {
  const prefix = `${actionType}.`
  return Object.entries(errors).some(([field, message]) => field.startsWith(prefix) && !!message)
}

export function getActionTabColorProps(
  actionType: FormActionType,
  errors: Record<string, string | undefined>,
): { color?: 'error'; baseColor?: 'error' } {
  return hasActionErrors(actionType, errors) ? { color: 'error', baseColor: 'error' } : {}
}

export function fallbackLogo(name: string): string {
  const first = name.trim().charAt(0).toLowerCase()
  if (/^[a-z]$/.test(first)) {
    return `mdi-alpha-${first}-box`
  }
  if (/^[0-9]$/.test(first)) {
    return `mdi-numeric-${first}-box`
  }
  return 'mdi-puzzle'
}

// ownId: id of the capability being edited (an imported capability that may already exist), not counted as a clash
export function isNameTaken(name: string, existing: { name: string; id?: string }[], ownId?: string): boolean {
  const wanted = name.trim().toLowerCase()
  return existing.some(c => c.name.trim().toLowerCase() === wanted && (ownId === undefined || c.id !== ownId))
}

function isUntouched(action: ActionFormData, actionType: FormActionType): boolean {
  return action.repo === '' && action.playbook === DEFAULT_PLAYBOOKS[actionType]
    && action.ref === DEFAULT_BRANCH
}

// Plain-object copy; structuredClone throws on Vue reactive proxies
export function cloneActions(
  actions: Partial<Record<FormActionType, ActionFormData>>,
): Partial<Record<FormActionType, ActionFormData>> {
  const result: Partial<Record<FormActionType, ActionFormData>> = {}
  for (const [key, value] of Object.entries(actions) as [FormActionType, ActionFormData][]) {
    result[key] = { ...value, ...(value.extra ? { extra: { ...value.extra } } : {}) }
  }
  return result
}

export function prefillUntouchedActions(
  actions: Partial<Record<FormActionType, ActionFormData>>,
  source: FormActionType,
): Partial<Record<FormActionType, ActionFormData>> {
  const src = actions[source]
  const result: Partial<Record<FormActionType, ActionFormData>> = {}
  for (const [key, value] of Object.entries(actions) as [FormActionType, ActionFormData][]) {
    result[key] = src && key !== source && isUntouched(value, key)
      ? { ...value, repo: src.repo, ref: src.ref }
      : { ...value }
  }
  return result
}

// Capability definition as returned by the git import endpoint
export interface ImportedCapability {
  id?: string
  capabilityClass?: string
  name?: string
  logo?: string
  type?: string[]
  supportedDeploymentTypes?: string[]
  playbookContract?: string
  actions?: Record<string, ({ repo?: string; ref?: string; playbook?: string } & Record<string, unknown>) | undefined>
  [field: string]: unknown
}

// Capability fields the form edits itself; every other imported field is passed through in `extra`
const FORM_CAPABILITY_FIELDS = new Set(['id', 'capabilityClass', 'name', 'logo', 'type', 'supportedDeploymentTypes',
  'playbookContract', 'actions'])
// Action fields the form edits or sets itself
const FORM_ACTION_FIELDS = new Set(['repo', 'ref', 'playbook', 'actionClass', 'actionType'])

const FORM_ACTION_TYPES: FormActionType[] = ['INSTALL', 'UNINSTALL', 'DEPLOY', 'UNDEPLOY']

export function capabilityToFormData(c: ImportedCapability): CapabilityFormData {
  const capabilityClass: CapabilityClass = c.capabilityClass === 'BaseConfigurationCapability'
    ? 'BaseConfigurationCapability'
    : 'DeploymentCapability'
  const actions: Partial<Record<FormActionType, ActionFormData>> = {}
  const extraActions: Record<string, unknown> = {}
  for (const [t, a] of Object.entries(c.actions ?? {})) {
    if (!a) continue
    if (!(FORM_ACTION_TYPES as string[]).includes(t)) {
      extraActions[t] = a
      continue
    }
    const extra = Object.fromEntries(Object.entries(a).filter(([k]) => !FORM_ACTION_FIELDS.has(k)))
    actions[t as FormActionType] = {
      repo: a.repo ?? '', ref: a.ref ?? DEFAULT_BRANCH, playbook: a.playbook ?? '',
      ...(Object.keys(extra).length ? { extra } : {}),
    }
  }
  const extra = Object.fromEntries(Object.entries(c).filter(([k]) => !FORM_CAPABILITY_FIELDS.has(k)))
  return {
    name: c.name ?? '',
    logo: c.logo ?? '',
    capabilityClass,
    supportedDeploymentTypes: capabilityClass === 'DeploymentCapability' ? [...(c.supportedDeploymentTypes ?? [])] : [],
    types: TYPE_ORDER.filter(t => (c.type ?? []).includes(t)),
    actions,
    playbookContract: c.playbookContract ?? '',
    ...(c.id ? { id: c.id } : {}),
    ...(Object.keys(extraActions).length ? { extraActions } : {}),
    ...(Object.keys(extra).length ? { extra } : {}),
  }
}

export function importErrorMessage(e: unknown): string {
  const message = (e as { response?: { data?: { message?: unknown } } })?.response?.data?.message
  return typeof message === 'string' && message ? message : 'Failed to import capability'
}

// id: used when the form has no id of its own (i.e. the capability was not imported)
export function buildCapabilityRequest(form: CapabilityFormData, id?: string): GetCapabilities200ResponseInner {
  const name = form.name.trim()
  const actions: Record<string, unknown> = { ...(form.extraActions ?? {}) }
  for (const actionType of requiredActions(form)) {
    const a = form.actions[actionType] ?? newActionFormData()
    actions[actionType] = {
      connectionTypes: ['ssh'],
      skipable: false,
      configParameters: [],
      ...(a.extra ?? {}),
      actionClass: 'AnsibleAction',
      actionType,
      repo: a.repo.trim(),
      ref: a.ref.trim(),
      playbook: a.playbook.trim(),
    }
  }
  const effectiveId = form.id ?? id
  const body: Record<string, unknown> = {
    ...(form.extra ?? {}),
    ...(effectiveId !== undefined ? { id: effectiveId } : {}),
    capabilityClass: form.capabilityClass,
    name,
    logo: form.logo.trim() || fallbackLogo(name),
    type: effectiveTypes(form),
    playbookContract: form.playbookContract.trim(),
    actions,
  }
  if (form.capabilityClass === 'DeploymentCapability') {
    body.supportedDeploymentTypes = form.supportedDeploymentTypes
  }
  return body as unknown as GetCapabilities200ResponseInner
}
