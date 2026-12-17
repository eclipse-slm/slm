/**
 * Reads the parts of a CycloneDX bill of materials (JSON) the UI shows. Generic: ML-BOMs (components of type
 * `machine-learning-model` with a `modelCard`, CycloneDX 1.5+) are ordinary CycloneDX documents.
 */

export interface BomModelCard {
  task?: string
  architectureFamily?: string
  quantization?: string
  datasets: string[]
}

export interface BomComponent {
  name?: string
  version?: string
  type?: string
  group?: string
  purl?: string
  licenses: string[]
  modelCard?: BomModelCard
}

export interface BomSummary {
  specVersion?: string
  subjectName?: string
  subjectVersion?: string
  components: BomComponent[]
}

type Json = Record<string, unknown>

const asObject = (value: unknown): Json | undefined =>
  value != null && typeof value === 'object' && !Array.isArray(value) ? value as Json : undefined

const asArray = (value: unknown): unknown[] => Array.isArray(value) ? value : []

const asText = (value: unknown): string | undefined =>
  typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean' ? String(value) : undefined

function licensesOf (component: Json): string[] {
  const licenses: string[] = []
  for (const entry of asArray(component.licenses)) {
    const e = asObject(entry)
    if (!e) continue
    const expression = asText(e.expression)
    if (expression) {
      licenses.push(expression)
      continue
    }
    const license = asObject(e.license)
    const name = asText(license?.id) ?? asText(license?.name)
    if (name) licenses.push(name)
  }
  return licenses
}

function quantizationOf (properties: unknown): string | undefined {
  for (const property of asArray(properties)) {
    const p = asObject(property)
    if (p && asText(p.name)?.toLowerCase().includes('quantization')) {
      return asText(p.value)
    }
  }
  return undefined
}

function modelCardOf (component: Json): BomModelCard | undefined {
  const modelCard = asObject(component.modelCard)
  if (!modelCard) return undefined
  const parameters = asObject(modelCard.modelParameters) ?? {}
  const datasets = asArray(parameters.datasets)
    .map(d => asObject(d))
    .map(d => asText(d?.name) ?? asText(d?.ref))
    .filter((d): d is string => d != null)
  return {
    task: asText(parameters.task),
    architectureFamily: asText(parameters.architectureFamily),
    quantization: quantizationOf(modelCard.properties) ?? quantizationOf(component.properties),
    datasets,
  }
}

function collectComponents (components: unknown, result: BomComponent[]) {
  for (const entry of asArray(components)) {
    const component = asObject(entry)
    if (!component) continue
    result.push({
      name: asText(component.name),
      version: asText(component.version),
      type: asText(component.type),
      group: asText(component.group),
      purl: asText(component.purl),
      licenses: licensesOf(component),
      modelCard: modelCardOf(component),
    })
    collectComponents(component.components, result)
  }
}

/** The BOM as returned by the API: axios parses the JSON, a string is parsed here. */
export function summarizeBom (bom: unknown): BomSummary {
  const document = asObject(typeof bom === 'string' ? JSON.parse(bom) : bom) ?? {}
  const subject = asObject(asObject(document.metadata)?.component)
  const components: BomComponent[] = []
  collectComponents(document.components, components)
  return {
    specVersion: asText(document.specVersion),
    subjectName: asText(subject?.name),
    subjectVersion: asText(subject?.version),
    components,
  }
}

/** Same syntax as the backend (VersionRange): comparators (>=, >, <=, <, = or none) separated by spaces, || for alternatives, empty or * for any version. */
export function isValidVersionRange (range: string | null | undefined): boolean {
  const trimmed = (range ?? '').trim()
  if (trimmed === '' || trimmed === '*') return true
  return trimmed.split('||').every(alternative => {
    const text = alternative.trim()
    if (text === '') return false
    return /^((>=|<=|>|<|=)?\s*[A-Za-z0-9][^\s<>=|]*\s*)+$/.test(text)
  })
}
