import { describe, expect, test } from 'vitest'
import { reactive } from 'vue'
import cloneDeep from 'lodash/cloneDeep'
import { createRowKeyGenerator, removeRow, serviceOptionFieldName } from './listEditors'
import {
  createDockerContainerServiceOptions,
  parseComposeFile,
  parseEnvFileContent,
  reconcileComposeServiceOptions,
  reconcileDockerContainerServiceOptions,
  snapshotDockerContainerEntries,
  toApiComposeDeploymentDefinition,
  toWizardComposeDeploymentDefinition,
  toWizardDockerContainerDeploymentDefinition,
  type ServiceOption,
  type ServiceOptionCategory,
  toApiVersion,
} from './serviceOfferingVersionWizard'

const option = (over: Partial<ServiceOption>): ServiceOption => ({
  relation: '', key: 'KEY', name: 'KEY', description: '', optionType: 'ENVIRONMENT_VARIABLE', defaultValue: 'v',
  valueType: 'STRING', valueOptions: [], required: false, editable: false, ...over,
})

describe('list editors', () => {
  test('row keys are stable per row and unique across rows and lists', () => {
    const portMappingKey = createRowKeyGenerator('port-mapping')
    const labelKey = createRowKeyGenerator('label')
    const rows = reactive([{ hostPort: 1 }, { hostPort: 2 }])
    const first = portMappingKey(rows[0])
    expect(portMappingKey(rows[0])).toBe(first)
    expect(portMappingKey(rows[1])).not.toBe(first)
    // reactive proxy and raw object get the same key
    const raw = { name: 'a' }
    expect(labelKey(reactive(raw))).toBe(labelKey(raw))
    // same object in another list editor gets another key, so field names never collide
    expect(labelKey(rows[0])).not.toBe(first)
  })

  test('removeRow removes the clicked row and keeps the values of the others', () => {
    const rows = reactive([
      { hostPort: 80, containerPort: 8080 },
      { hostPort: 81, containerPort: 8081 },
      { hostPort: 82, containerPort: 8082 },
    ])
    const remaining = removeRow(rows, rows[1])
    expect(remaining).toEqual([{ hostPort: 80, containerPort: 8080 }, { hostPort: 82, containerPort: 8082 }])
    expect(removeRow(rows, rows[2]).map(r => r.hostPort)).toEqual([80, 81])
    expect(rows).toHaveLength(3)
  })

  test('service option field names are unique per option type and relation', () => {
    const names = [
      option({ key: 'PORT' }),
      option({ key: 'PORT', optionType: 'LABEL' }),
      option({ key: 'PORT', relation: 'web' }),
      option({ key: 'PORT', relation: '.env' }),
    ].map(o => serviceOptionFieldName(o, '_Desc'))
    expect(new Set(names).size).toBe(4)
  })
})

describe('Docker container service options on creation', () => {
  test('only entries marked as service option get an option', () => {
    const categories = createDockerContainerServiceOptions({
      environmentVariables: [{ key: 'LOG_LEVEL', value: 'info', isServiceOption: false }, { key: 'DB', value: 'x', isServiceOption: true }],
      labels: [{ name: 'traefik.enable', value: 'true', isServiceOption: false }],
      volumes: [{ name: 'data', containerPath: '/data', isServiceOption: true }],
      portMappings: [{ hostPort: 8080, containerPort: 80, protocol: '', isServiceOption: true }],
    })
    expect(categories.map(c => [c.id, c.name, c.serviceOptions.map(o => [o.key, o.defaultValue])])).toEqual([
      [1, 'Environment', [['DB', 'x']]],
      [2, 'Volumes', [['/data', 'data']]],
      [3, 'Port Mappings', [[80, 8080]]],
    ])
    expect(categories[0].serviceOptions[0]).toEqual(option({ key: 'DB', name: 'DB', defaultValue: 'x' }))
  })

  test('no options without marked entries', () => {
    expect(createDockerContainerServiceOptions({
      environmentVariables: [{ key: 'A', value: '1' }], labels: [], volumes: [], portMappings: [],
    })).toEqual([])
  })
})

describe('Docker container service options in edit mode', () => {
  // As created by the wizard: LOG_LEVEL, the label, the volume and the port mapping are fixed configuration, DB_PASSWORD
  // and the port mapping 443 were marked as service option and are therefore only stored as option
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const loadedDeploymentDefinition = (): Record<string, any> => ({
    deploymentType: 'DOCKER_CONTAINER',
    environmentVariables: [{ key: 'LOG_LEVEL', value: 'info' }],
    labels: [{ name: 'traefik.enable', value: 'true' }],
    volumes: [{ name: 'data', containerPath: '/data' }],
    portMappings: [{ hostPort: 8080, containerPort: 80, protocol: '' }],
  })
  const loadedCategories = (): ServiceOptionCategory[] => [
    {
      id: 1, name: 'Environment', serviceOptions: [
        option({ key: 'DB_PASSWORD', name: 'DB password', valueType: 'PASSWORD', defaultValue: null, required: true, editable: true }),
      ],
    },
    { id: 2, name: 'Port Mappings', serviceOptions: [option({ key: '443', name: '443', optionType: 'PORT_MAPPING', valueType: 'PORT', defaultValue: 8443, editable: true })] },
  ]
  const load = () => {
    const deploymentDefinition = toWizardDockerContainerDeploymentDefinition(loadedDeploymentDefinition(), loadedCategories())
    return { deploymentDefinition, initial: snapshotDockerContainerEntries(deploymentDefinition) }
  }

  test('entries are loaded as not marked when they have no option', () => {
    const { deploymentDefinition } = load()
    expect(deploymentDefinition.environmentVariables).toEqual([{ key: 'LOG_LEVEL', value: 'info', isServiceOption: false }])
    expect(deploymentDefinition.portMappings[0].isServiceOption).toBe(false)
  })

  test('keeps all service options when nothing was changed', () => {
    const { deploymentDefinition, initial } = load()
    const categories = loadedCategories()
    const result = reconcileDockerContainerServiceOptions(deploymentDefinition, categories, initial)
    expect(result).toEqual(loadedCategories())
    expect(categories).toEqual(loadedCategories())
  })

  test('adds options only for marked entries, removes options of removed and unmarked entries', () => {
    const { deploymentDefinition, initial } = load()
    deploymentDefinition.environmentVariables.push({ key: 'NEW', value: 'x', isServiceOption: true }, { key: 'FIXED', value: 'y', isServiceOption: false })
    deploymentDefinition.labels[0].isServiceOption = true
    deploymentDefinition.volumes = []
    // fixed port mapping with the key of an existing option: the option is removed, else the port is mapped twice
    deploymentDefinition.portMappings.push({ hostPort: 9443, containerPort: 443, protocol: 'TCP', isServiceOption: false })

    const result = reconcileDockerContainerServiceOptions(deploymentDefinition, loadedCategories(), initial)

    expect(result.map(c => c.name)).toEqual(['Environment', 'Labels'])
    expect(result[0].serviceOptions.map(o => o.key)).toEqual(['DB_PASSWORD', 'NEW'])
    // option without entry in the deployment definition is untouched
    expect(result[0].serviceOptions[0]).toEqual(loadedCategories()[0].serviceOptions[0])
    expect(result[0].serviceOptions[1]).toMatchObject({ key: 'NEW', defaultValue: 'x', optionType: 'ENVIRONMENT_VARIABLE', valueType: 'STRING' })
    expect(result[1].serviceOptions).toEqual([option({ key: 'traefik.enable', name: 'traefik.enable', optionType: 'LABEL', defaultValue: 'true' })])
  })

  test('unmarking an entry removes its option, marking it again adds it', () => {
    const { deploymentDefinition, initial } = load()
    deploymentDefinition.environmentVariables[0].isServiceOption = true
    const marked = reconcileDockerContainerServiceOptions(deploymentDefinition, loadedCategories(), initial)
    expect(marked[0].serviceOptions.map(o => o.key)).toEqual(['DB_PASSWORD', 'LOG_LEVEL'])

    deploymentDefinition.environmentVariables[0].isServiceOption = false
    expect(reconcileDockerContainerServiceOptions(deploymentDefinition, marked, initial)).toEqual(loadedCategories())
  })

  // Version with entries stored both as fixed configuration and as option (created before only marked entries became
  // options)
  describe('entry with option', () => {
    const categoriesWithOption = (defaultValue: unknown): ServiceOptionCategory[] => [{
      id: 1, name: 'Environment', serviceOptions: [
        option({ key: 'LOG_LEVEL', name: 'Log level', description: 'Log level', defaultValue, editable: true }),
      ],
    }]
    const loadWithOption = (defaultValue: unknown) => {
      const deploymentDefinition = toWizardDockerContainerDeploymentDefinition(loadedDeploymentDefinition(), categoriesWithOption(defaultValue))
      return { deploymentDefinition, initial: snapshotDockerContainerEntries(deploymentDefinition) }
    }

    test('is loaded as marked', () => {
      expect(loadWithOption('info').deploymentDefinition.environmentVariables[0].isServiceOption).toBe(true)
    })

    test('changed value updates the default value if it was the old value', () => {
      const { deploymentDefinition, initial } = loadWithOption('info')
      deploymentDefinition.environmentVariables[0].value = 'debug'
      const result = reconcileDockerContainerServiceOptions(deploymentDefinition, categoriesWithOption('info'), initial)
      expect(result[0].serviceOptions[0]).toMatchObject({ name: 'Log level', description: 'Log level', defaultValue: 'debug', editable: true })
    })

    test('changed value keeps a default value set in the service options step', () => {
      const { deploymentDefinition, initial } = loadWithOption('info')
      // default value changed in step 3, then back to step 2
      deploymentDefinition.environmentVariables[0].value = 'debug'
      const result = reconcileDockerContainerServiceOptions(deploymentDefinition, categoriesWithOption('warn'), initial)
      expect(result).toEqual(categoriesWithOption('warn'))
    })

    test('port values are compared as strings', () => {
      const deploymentDefinition = toWizardDockerContainerDeploymentDefinition(loadedDeploymentDefinition(), [
        { id: 1, name: 'Port Mappings', serviceOptions: [option({ key: '80', optionType: 'PORT_MAPPING', valueType: 'PORT', defaultValue: '8080' })] },
      ])
      const initial = snapshotDockerContainerEntries(deploymentDefinition)
      deploymentDefinition.portMappings[0].hostPort = '9090'
      const result = reconcileDockerContainerServiceOptions(deploymentDefinition, [
        { id: 1, name: 'Port Mappings', serviceOptions: [option({ key: '80', optionType: 'PORT_MAPPING', valueType: 'PORT', defaultValue: '8080' })] },
      ], initial)
      expect(result[0].serviceOptions[0].defaultValue).toBe('9090')
    })
  })

  test('creates the category of a new marked entry if it does not exist', () => {
    const deploymentDefinition = { environmentVariables: [{ key: 'A', value: '1', isServiceOption: true }], labels: [], volumes: [], portMappings: [] }
    const initial = snapshotDockerContainerEntries({ environmentVariables: [], labels: [], volumes: [], portMappings: [] })
    const categories: ServiceOptionCategory[] = [{ id: 7, name: 'Custom', serviceOptions: [option({ key: 'X', optionType: 'STRING_REPLACE' })] }]
    const result = reconcileDockerContainerServiceOptions(deploymentDefinition, categories, initial)
    expect(result.map(c => [c.id, c.name])).toEqual([[7, 'Custom'], [8, 'Environment']])
  })
})

describe('Docker Compose', () => {
  const composeFile = [
    'services:',
    '  web:',
    '    image: nginx',
    '    env_file:',
    '      - web.env',
    '    environment:',
    '      - MODE=prod',
    '  db:',
    '    image: postgres',
    '    environment:',
    '      POSTGRES_PASSWORD: secret',
    '',
  ].join('\n')

  // As the API returns a compose version: .env file and env files as content strings
  const apiDeploymentDefinition = () => ({
    deploymentType: 'DOCKER_COMPOSE',
    composeFile,
    dotEnvFile: 'TAG=1.0\nPORT=8080\n',
    envFiles: { 'web.env': 'WEB_TITLE=Hello\n' },
  })
  const apiCategories = (): ServiceOptionCategory[] => [
    { id: 1, name: 'Common', serviceOptions: [option({ relation: 'db', key: 'POSTGRES_PASSWORD', name: 'Password', defaultValue: 'secret', editable: true })] },
    { id: 2, name: '.env', serviceOptions: [option({ relation: '.env', key: 'PORT', defaultValue: '8080' })] },
    { id: 3, name: 'web.env', serviceOptions: [option({ relation: 'web.env', key: 'WEB_TITLE', defaultValue: 'Hello' })] },
  ]

  test('parseEnvFileContent parses key value pairs', () => {
    expect(parseEnvFileContent('A=1\n# comment\nB = two\n')).toEqual([{ key: 'A', value: '1' }, { key: 'B', value: 'two' }])
    expect(parseEnvFileContent('')).toEqual([])
    expect(parseEnvFileContent(undefined)).toEqual([])
  })

  test('parseComposeFile returns variables and env file names of all services', () => {
    expect(parseComposeFile(composeFile)).toEqual({
      environmentVariables: [
        { key: 'MODE', value: 'prod', serviceName: 'web' },
        { key: 'POSTGRES_PASSWORD', value: 'secret', serviceName: 'db' },
      ],
      envFileNames: ['web.env'],
    })
    expect(parseComposeFile('services:\n  a:\n    env_file: a.env\n').envFileNames).toEqual(['a.env'])
  })

  test('loaded version is converted to the wizard form and marks variables with service options', () => {
    const definition = toWizardComposeDeploymentDefinition(apiDeploymentDefinition(), apiCategories())
    expect(definition.dotEnvFile).toEqual({
      content: 'TAG=1.0\nPORT=8080\n',
      environmentVariables: [
        { key: 'TAG', value: '1.0', isServiceOption: false },
        { key: 'PORT', value: '8080', isServiceOption: true },
      ],
    })
    expect(definition.envFiles['web.env']).toEqual({
      fileName: 'web.env',
      content: 'WEB_TITLE=Hello\n',
      environmentVariables: [{ key: 'WEB_TITLE', value: 'Hello', isServiceOption: true }],
    })
    expect(definition.environmentVariables).toEqual([
      { key: 'MODE', value: 'prod', serviceName: 'web', isServiceOption: false },
      { key: 'POSTGRES_PASSWORD', value: 'secret', serviceName: 'db', isServiceOption: true },
    ])
  })

  test('saving a loaded version without changes sends the same deployment definition and service options', () => {
    const definition = toWizardComposeDeploymentDefinition(apiDeploymentDefinition(), apiCategories())
    const categories = reconcileComposeServiceOptions(definition, apiCategories())
    expect(categories).toEqual(apiCategories())
    const apiDefinition = toApiComposeDeploymentDefinition(cloneDeep(definition))
    expect(apiDefinition).toMatchObject(apiDeploymentDefinition())
  })

  test('creates service options for marked variables with upper case value type and default value', () => {
    const definition = toWizardComposeDeploymentDefinition(apiDeploymentDefinition(), [])
    definition.dotEnvFile.environmentVariables[0].isServiceOption = true
    definition.environmentVariables[0].isServiceOption = true
    const categories = reconcileComposeServiceOptions(definition, [])
    expect(categories).toEqual([
      { id: 1, name: 'Common', serviceOptions: [option({ relation: 'web', key: 'MODE', name: 'MODE', defaultValue: 'prod' })] },
      { id: 2, name: '.env', serviceOptions: [option({ relation: '.env', key: 'TAG', name: 'TAG', defaultValue: '1.0' })] },
    ])
  })

  test('removes options of unmarked variables and keeps options of other types and relations', () => {
    const definition = toWizardComposeDeploymentDefinition(apiDeploymentDefinition(), apiCategories())
    definition.dotEnvFile.environmentVariables[1].isServiceOption = false
    const other = option({ relation: 'web', key: '/data', optionType: 'VOLUME' })
    const foreign = option({ relation: 'unknown', key: 'X' })
    const categories = apiCategories()
    categories[0].serviceOptions.push(other, foreign)
    const result = reconcileComposeServiceOptions(definition, categories)
    expect(result[0].serviceOptions).toEqual([apiCategories()[0].serviceOptions[0], other, foreign])
    expect(result[1].serviceOptions).toEqual([])
    expect(result[2]).toEqual(apiCategories()[2])
  })

  test('wizard form of a new version is converted to the API form', () => {
    expect(toApiComposeDeploymentDefinition({
      composeFile: 'x',
      dotEnvFile: { content: 'A=1', environmentVariables: [{ key: 'A', value: '1' }] },
      envFiles: { 'a.env': { fileName: 'a.env', content: 'B=2', environmentVariables: [] } },
    })).toEqual({ composeFile: 'x', dotEnvFile: 'A=1', envFiles: { 'a.env': 'B=2' } })
  })
})

describe('toApiVersion', () => {
  test('removes service options from the fixed configuration and incomplete dependencies', () => {
    const wizardVersion = {
      dependencies: [{ serviceOfferingId: 'a' }, { serviceOfferingId: null }],
      deploymentDefinition: {
        deploymentType: 'DOCKER_CONTAINER',
        portMappings: [{ hostPort: 1, isServiceOption: true }, { hostPort: 2, isServiceOption: false }],
        volumes: [], labels: [], environmentVariables: [{ key: 'A', isServiceOption: true }],
      },
    }
    const version = toApiVersion(wizardVersion)
    expect(version.dependencies).toEqual([{ serviceOfferingId: 'a' }])
    expect(version.deploymentDefinition.portMappings).toEqual([{ hostPort: 2, isServiceOption: false }])
    expect(version.deploymentDefinition.environmentVariables).toEqual([])
    expect(wizardVersion.deploymentDefinition.portMappings).toHaveLength(2)
  })

  test('sends env files of compose versions as text', () => {
    const version = toApiVersion({
      deploymentDefinition: {
        deploymentType: 'DOCKER_COMPOSE',
        dotEnvFile: { content: 'A=1', environmentVariables: [] },
        envFiles: { 'env.list': { content: 'B=2', environmentVariables: [] } },
      },
    })
    expect(version.deploymentDefinition).toMatchObject({ dotEnvFile: 'A=1', envFiles: { 'env.list': 'B=2' } })
    expect(version.dependencies).toEqual([])
  })
})
