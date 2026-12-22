/**
 * Logic of the service offering version wizard that does not depend on a component instance: keeping service options
 * in sync with the deployment definition of Docker containers and the conversion of Docker Compose deployment
 * definitions between their API form and the form used by the wizard. Helpers of the list editors are in
 * `listEditors.ts`.
 */
import { parse as parseDotProperties } from 'dot-properties'
import { parse as parseYaml } from 'yaml'

/* eslint-disable @typescript-eslint/no-explicit-any */
type Item = Record<string, any>

export interface ServiceOption {
  relation: string
  key: string
  name: string
  description: string
  optionType: string
  defaultValue?: any
  valueType: string
  valueOptions?: string[]
  required: boolean
  editable: boolean
  [other: string]: any
}

export interface ServiceOptionCategory {
  id: number
  name: string
  serviceOptions: ServiceOption[]
}

// ---------------------------------------------------------------------------------------------------------------------
// Docker container
// ---------------------------------------------------------------------------------------------------------------------

interface DockerContainerEntryType {
  listName: 'environmentVariables' | 'labels' | 'volumes' | 'portMappings'
  optionType: string
  categoryName: string
  key: (entry: Item) => string
  toServiceOption: (entry: Item) => ServiceOption
}

const DOCKER_CONTAINER_ENTRY_TYPES: DockerContainerEntryType[] = [
  {
    listName: 'environmentVariables',
    optionType: 'ENVIRONMENT_VARIABLE',
    categoryName: 'Environment',
    key: entry => String(entry.key),
    toServiceOption: entry => ({
      key: entry.key, relation: '', name: entry.key, description: '', defaultValue: entry.value,
      optionType: 'ENVIRONMENT_VARIABLE', valueType: 'STRING', valueOptions: [], required: false, editable: false,
    }),
  },
  {
    listName: 'labels',
    optionType: 'LABEL',
    categoryName: 'Labels',
    key: entry => String(entry.name),
    toServiceOption: entry => ({
      key: entry.name, relation: '', name: entry.name, description: '', defaultValue: entry.value,
      optionType: 'LABEL', valueType: 'STRING', valueOptions: [], required: false, editable: false,
    }),
  },
  {
    listName: 'volumes',
    optionType: 'VOLUME',
    categoryName: 'Volumes',
    key: entry => String(entry.containerPath),
    toServiceOption: entry => ({
      key: entry.containerPath, relation: '', name: entry.name, description: '', defaultValue: entry.name,
      optionType: 'VOLUME', valueType: 'VOLUME', valueOptions: [], required: false, editable: false,
    }),
  },
  {
    listName: 'portMappings',
    optionType: 'PORT_MAPPING',
    categoryName: 'Port Mappings',
    key: entry => String(entry.containerPort),
    toServiceOption: entry => ({
      key: entry.containerPort, relation: '', name: entry.containerPort, description: '', defaultValue: entry.hostPort,
      optionType: 'PORT_MAPPING', valueType: 'PORT', valueOptions: [], required: false, editable: false,
    }),
  },
]

/** Snapshot of the entries of a Docker container deployment definition: per option type the default value by key. */
export type DockerContainerEntrySnapshot = Record<string, Map<string, unknown>>

export function snapshotDockerContainerEntries (deploymentDefinition: Item): DockerContainerEntrySnapshot {
  const snapshot: DockerContainerEntrySnapshot = {}
  for (const type of DOCKER_CONTAINER_ENTRY_TYPES) {
    snapshot[type.optionType] = new Map((deploymentDefinition[type.listName] ?? [])
      .map((entry: Item) => [type.key(entry), type.toServiceOption(entry).defaultValue]))
  }
  return snapshot
}

function nextCategoryId (categories: ServiceOptionCategory[]): number {
  return categories.reduce((max, category) => Math.max(max, Number(category.id) || 0), 0) + 1
}

function isMarkedAsServiceOption (entry: Item): boolean {
  return entry.isServiceOption === true
}

/** Values of entries and default values of options are compared as strings: a port may be a number or a string. */
function sameValue (a: unknown, b: unknown): boolean {
  return a === b || (a != null && b != null && String(a) === String(b))
}

/**
 * Creates the service options of a new Docker container version (create mode): only entries marked as service option
 * (`isServiceOption`) get an option, in a category per type (`Environment`, `Labels`, `Volumes`, `Port Mappings`).
 * Entries that are not marked stay fixed configuration of the deployment definition. Marked entries are removed from
 * the deployment definition when the version is saved, so every entry ends up either as fixed configuration or as
 * service option, never as both.
 */
export function createDockerContainerServiceOptions (deploymentDefinition: Item): ServiceOptionCategory[] {
  const categories: ServiceOptionCategory[] = []
  for (const type of DOCKER_CONTAINER_ENTRY_TYPES) {
    const serviceOptions = (deploymentDefinition[type.listName] ?? [])
      .filter(isMarkedAsServiceOption)
      .map((entry: Item) => type.toServiceOption(entry))
    if (serviceOptions.length > 0) {
      categories.push({ id: categories.length + 1, name: type.categoryName, serviceOptions })
    }
  }
  return categories
}

/**
 * Converts the deployment definition of a loaded Docker container version into the form used by the wizard: entries
 * that have a service option of their type and key are marked as service option (`isServiceOption`). Versions created
 * by the wizard store marked entries only as service option, so this only applies to versions with an entry stored
 * both ways; saving them again removes the entry from the deployment definition and keeps the option. Returns a new
 * deployment definition.
 */
export function toWizardDockerContainerDeploymentDefinition (
  deploymentDefinition: Item,
  serviceOptionCategories: ServiceOptionCategory[],
): Item {
  const result: Item = { ...deploymentDefinition }
  for (const type of DOCKER_CONTAINER_ENTRY_TYPES) {
    const optionKeys = new Set((serviceOptionCategories ?? [])
      .flatMap(category => category.serviceOptions ?? [])
      .filter(serviceOption => serviceOption.optionType === type.optionType)
      .map(serviceOption => String(serviceOption.key)))
    result[type.listName] = (deploymentDefinition[type.listName] ?? []).map((entry: Item) => ({
      ...entry,
      isServiceOption: isMarkedAsServiceOption(entry) || optionKeys.has(type.key(entry)),
    }))
  }
  return result
}

/**
 * Updates the service options of an existing Docker container version (edit mode) to the entries of its deployment
 * definition, keeping everything that was not changed in the wizard. Only entries marked as service option
 * (`isServiceOption`) are options, entries that are not marked are fixed configuration:
 *
 * - a marked entry without a service option of its type and key gets one (in the category of its type, as on creation),
 * - the service option of a marked entry whose value was changed in the wizard gets the new value as default value,
 *   but only if its default value still was the old value of the entry; a default value set in the service options
 *   step is kept,
 * - the service option of an entry that is not marked is deleted (the entry is fixed configuration, an option of the
 *   same key would add it a second time on deployment),
 * - the service option of an entry that existed when the version was loaded (`initialEntries`) and was removed is
 *   deleted,
 * - all other service options stay as they are. In particular options without an entry in the deployment definition
 *   (marked entries are removed from the deployment definition when the version is saved) and options edited in the
 *   service options step.
 *
 * Returns new categories, the passed ones are not modified.
 */
export function reconcileDockerContainerServiceOptions (
  deploymentDefinition: Item,
  serviceOptionCategories: ServiceOptionCategory[],
  initialEntries: DockerContainerEntrySnapshot,
): ServiceOptionCategory[] {
  const categories: ServiceOptionCategory[] = (serviceOptionCategories ?? []).map(category => ({
    ...category,
    serviceOptions: [...(category.serviceOptions ?? [])],
  }))
  const categoriesWithRemovals = new Set<ServiceOptionCategory>()

  for (const type of DOCKER_CONTAINER_ENTRY_TYPES) {
    const entries: Item[] = deploymentDefinition[type.listName] ?? []
    const markedEntries = new Map(entries.filter(isMarkedAsServiceOption).map(entry => [type.key(entry), entry]))
    const fixedKeys = new Set(entries.filter(entry => !isMarkedAsServiceOption(entry)).map(entry => type.key(entry)))
    const initial = initialEntries[type.optionType] ?? new Map<string, unknown>()
    const existingKeys = new Set<string>()

    for (const category of categories) {
      category.serviceOptions = category.serviceOptions.flatMap(serviceOption => {
        if (serviceOption.optionType !== type.optionType) {
          return [serviceOption]
        }
        const key = String(serviceOption.key)
        const entry = markedEntries.get(key)
        if (entry === undefined) {
          if (fixedKeys.has(key) || initial.has(key)) {
            // Entry is fixed configuration or was removed in the wizard
            categoriesWithRemovals.add(category)
            return []
          }
          return [serviceOption]
        }
        existingKeys.add(key)
        const value = type.toServiceOption(entry).defaultValue
        if (initial.has(key) && !sameValue(initial.get(key), value)
          && sameValue(serviceOption.defaultValue, initial.get(key))) {
          // Value of the entry was changed in the wizard and the default value of the option was the old value
          return [{ ...serviceOption, defaultValue: value }]
        }
        return [serviceOption]
      })
    }

    for (const [key, entry] of markedEntries) {
      if (existingKeys.has(key)) {
        continue
      }
      let category = categories.find(c => c.name === type.categoryName)
      if (category === undefined) {
        category = { id: nextCategoryId(categories), name: type.categoryName, serviceOptions: [] }
        categories.push(category)
      }
      category.serviceOptions.push(type.toServiceOption(entry))
      existingKeys.add(key)
    }
  }

  // Categories emptied here are removed (as on creation, where only categories with options are created)
  return categories.filter(category => !(categoriesWithRemovals.has(category) && category.serviceOptions.length === 0))
}

// ---------------------------------------------------------------------------------------------------------------------
// Docker Compose
// ---------------------------------------------------------------------------------------------------------------------

export const DOT_ENV_FILE_RELATION = '.env'

export interface ComposeEnvironmentVariable {
  key: string
  value: any
  serviceName?: string
  isServiceOption?: boolean
}

export interface ComposeEnvFile {
  fileName?: string
  content: string
  environmentVariables: ComposeEnvironmentVariable[]
}

/** Parses the content of an env file (`.env`, `env_file` of a service) into its variables. */
export function parseEnvFileContent (content: string | null | undefined): ComposeEnvironmentVariable[] {
  if (!content) {
    return []
  }
  const parsedVariables = parseDotProperties(content) as Record<string, string>
  return Object.entries(parsedVariables).map(([key, value]) => ({ key, value }))
}

/** Converts an env file as the API returns it (content string) into the form used by the wizard. */
export function toWizardEnvFile (envFile: unknown, fileName?: string): ComposeEnvFile {
  let wizardEnvFile: ComposeEnvFile
  if (envFile != null && typeof envFile === 'object') {
    const file = envFile as Partial<ComposeEnvFile>
    wizardEnvFile = {
      content: file.content ?? '',
      environmentVariables: file.environmentVariables ?? parseEnvFileContent(file.content),
    }
  } else {
    const content = typeof envFile === 'string' ? envFile : ''
    wizardEnvFile = { content, environmentVariables: parseEnvFileContent(content) }
  }
  return fileName === undefined ? wizardEnvFile : { fileName, ...wizardEnvFile }
}

/** Content string of an env file in API or wizard form. */
export function envFileContent (envFile: unknown): string {
  if (envFile != null && typeof envFile === 'object') {
    return (envFile as ComposeEnvFile).content ?? ''
  }
  return typeof envFile === 'string' ? envFile : ''
}

/**
 * Parses the environment variables and env file names defined by the services of a compose file.
 */
export function parseComposeFile (composeFileContent: string | null | undefined): {
  environmentVariables: ComposeEnvironmentVariable[]
  envFileNames: string[]
} {
  const environmentVariables: ComposeEnvironmentVariable[] = []
  const envFileNames: string[] = []
  const parsedComposeFile = composeFileContent ? parseYaml(composeFileContent) : null
  const services = parsedComposeFile?.services ?? {}
  for (const serviceName in services) {
    const service = services[serviceName] ?? {}
    if ('env_file' in service) {
      const envFiles = Array.isArray(service.env_file) ? service.env_file : [service.env_file]
      for (const envFile of envFiles) {
        const envFileName = typeof envFile === 'string' ? envFile : envFile?.path
        if (envFileName && !envFileNames.includes(envFileName)) {
          envFileNames.push(envFileName)
        }
      }
    }
    if ('environment' in service) {
      for (const envVar in service.environment) {
        if (Array.isArray(service.environment)) {
          const [key, value] = String(service.environment[envVar]).split('=')
          environmentVariables.push({ key, value, serviceName })
        } else {
          environmentVariables.push({ key: envVar, value: service.environment[envVar], serviceName })
        }
      }
    }
  }
  return { environmentVariables, envFileNames }
}

function hasEnvVarServiceOption (categories: ServiceOptionCategory[], relation: string, key: string): boolean {
  return categories.some(category => (category.serviceOptions ?? []).some(serviceOption =>
    serviceOption.optionType === 'ENVIRONMENT_VARIABLE' && serviceOption.relation === relation && serviceOption.key === key))
}

/**
 * Converts the deployment definition of a loaded Docker Compose version into the form used by the wizard: the
 * variables of the compose file, the `.env` file and the env files are parsed and variables with an environment
 * variable service option are marked as service option (`isServiceOption`). Returns a new deployment definition.
 */
export function toWizardComposeDeploymentDefinition (
  deploymentDefinition: Item,
  serviceOptionCategories: ServiceOptionCategory[],
): Item {
  const categories = serviceOptionCategories ?? []
  const { environmentVariables, envFileNames } = parseComposeFile(deploymentDefinition.composeFile)
  const markServiceOptions = (variables: ComposeEnvironmentVariable[], relation: (v: ComposeEnvironmentVariable) => string) =>
    variables.map(variable => ({
      ...variable,
      isServiceOption: hasEnvVarServiceOption(categories, relation(variable), variable.key),
    }))

  const dotEnvFile = toWizardEnvFile(deploymentDefinition.dotEnvFile)
  dotEnvFile.environmentVariables = markServiceOptions(dotEnvFile.environmentVariables, () => DOT_ENV_FILE_RELATION)

  const envFiles: Record<string, ComposeEnvFile> = {}
  const loadedEnvFiles = deploymentDefinition.envFiles ?? {}
  for (const fileName of [...envFileNames, ...Object.keys(loadedEnvFiles)]) {
    if (fileName in envFiles) {
      continue
    }
    const envFile = toWizardEnvFile(loadedEnvFiles[fileName], fileName)
    envFile.environmentVariables = markServiceOptions(envFile.environmentVariables, () => fileName)
    envFiles[fileName] = envFile
  }

  return {
    ...deploymentDefinition,
    environmentVariables: markServiceOptions(environmentVariables, variable => String(variable.serviceName)),
    dotEnvFile,
    envFiles,
  }
}

/** Converts the deployment definition of the wizard into the form the API expects (env files as content strings). */
export function toApiComposeDeploymentDefinition (deploymentDefinition: Item): Item {
  const envFiles: Record<string, string> = {}
  for (const [fileName, envFile] of Object.entries(deploymentDefinition.envFiles ?? {})) {
    envFiles[fileName] = envFileContent(envFile)
  }
  return {
    ...deploymentDefinition,
    dotEnvFile: envFileContent(deploymentDefinition.dotEnvFile),
    envFiles,
  }
}

function composeEnvVarServiceOption (relation: string, variable: ComposeEnvironmentVariable): ServiceOption {
  return {
    relation,
    key: variable.key,
    name: variable.key,
    description: '',
    optionType: 'ENVIRONMENT_VARIABLE',
    defaultValue: variable.value,
    valueType: 'STRING',
    valueOptions: [],
    required: false,
    editable: false,
  }
}

/**
 * Updates the environment variable service options of a Docker Compose version to the variables marked as service
 * option in the wizard. The relation of an option is the compose service name for variables of the compose file,
 * `.env` for the `.env` file and the file name for env files (the backend matches options by relation and key).
 *
 * Existing options of marked variables are kept unchanged (also when edited in the service options step), options of
 * variables that are no longer marked are removed, new options are added to the category of their source (`Common`,
 * `.env` or the env file name). Options of other types or with other relations are not touched. Returns new categories.
 */
export function reconcileComposeServiceOptions (
  deploymentDefinition: Item,
  serviceOptionCategories: ServiceOptionCategory[],
): ServiceOptionCategory[] {
  const sources: { relation: (v: ComposeEnvironmentVariable) => string, categoryName: string, variables: ComposeEnvironmentVariable[] }[] = [
    {
      relation: variable => String(variable.serviceName),
      categoryName: 'Common',
      variables: deploymentDefinition.environmentVariables ?? [],
    },
    {
      relation: () => DOT_ENV_FILE_RELATION,
      categoryName: DOT_ENV_FILE_RELATION,
      variables: toWizardEnvFile(deploymentDefinition.dotEnvFile).environmentVariables,
    },
    ...Object.entries(deploymentDefinition.envFiles ?? {}).map(([fileName, envFile]) => ({
      relation: () => fileName,
      categoryName: fileName,
      variables: toWizardEnvFile(envFile).environmentVariables,
    })),
  ]

  const id = (relation: string, key: string) => `${relation}|${key}`
  const knownRelations = new Set<string>()
  const marked = new Map<string, { categoryName: string, serviceOption: ServiceOption }>()
  for (const source of sources) {
    for (const variable of source.variables) {
      const relation = source.relation(variable)
      knownRelations.add(relation)
      if (variable.isServiceOption === true) {
        marked.set(id(relation, variable.key), {
          categoryName: source.categoryName,
          serviceOption: composeEnvVarServiceOption(relation, variable),
        })
      }
    }
  }

  const existing = new Set<string>()
  const categories: ServiceOptionCategory[] = (serviceOptionCategories ?? []).map(category => ({
    ...category,
    serviceOptions: (category.serviceOptions ?? []).filter(serviceOption => {
      if (serviceOption.optionType !== 'ENVIRONMENT_VARIABLE' || !knownRelations.has(serviceOption.relation)) {
        return true
      }
      const optionId = id(serviceOption.relation, serviceOption.key)
      if (marked.has(optionId)) {
        existing.add(optionId)
        return true
      }
      return false
    }),
  }))

  for (const [optionId, { categoryName, serviceOption }] of marked) {
    if (existing.has(optionId)) {
      continue
    }
    let category = categories.find(c => c.name === categoryName)
    if (category === undefined) {
      category = { id: nextCategoryId(categories), name: categoryName, serviceOptions: [] }
      categories.push(category)
    }
    category.serviceOptions.push(serviceOption)
  }

  return categories
}

// ---------------------------------------------------------------------------------------------------------------------
// Saving
// ---------------------------------------------------------------------------------------------------------------------

/** The version as the API expects it. Returns a new version. */
export function toApiVersion (wizardVersion: Item): Item {
  const version: Item = JSON.parse(JSON.stringify(wizardVersion))
  // Rows of the dependency editor without service offering are incomplete
  version.dependencies = (version.dependencies ?? []).filter((dependency: Item) => dependency.serviceOfferingId)
  if (version.deploymentDefinition.deploymentType === 'DOCKER_CONTAINER') {
    // Entries that are a service option are no fixed configuration
    for (const { listName } of DOCKER_CONTAINER_ENTRY_TYPES) {
      version.deploymentDefinition[listName] = (version.deploymentDefinition[listName] ?? [])
        .filter((entry: Item) => !entry.isServiceOption)
    }
  } else if (version.deploymentDefinition.deploymentType === 'DOCKER_COMPOSE') {
    // The wizard keeps the .env file and the env files parsed, the API expects their content strings
    version.deploymentDefinition = toApiComposeDeploymentDefinition(version.deploymentDefinition)
  }
  return version
}
