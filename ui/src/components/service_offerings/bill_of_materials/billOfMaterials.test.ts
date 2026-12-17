import { describe, expect, test } from 'vitest'
import { isValidVersionRange, summarizeBom } from './billOfMaterials'

const bom = {
  bomFormat: 'CycloneDX',
  specVersion: '1.6',
  metadata: { component: { type: 'application', name: 'example-agent', version: '2.1.0' } },
  components: [
    {
      type: 'container', name: 'example-agent', version: '2.1.0',
      licenses: [{ license: { id: 'Apache-2.0' } }],
      components: [{ type: 'library', name: 'requests', version: '2.32.3', licenses: [{ expression: 'Apache-2.0 OR MIT' }] }],
    },
    {
      type: 'machine-learning-model', name: 'small-llm', version: '1.0',
      properties: [{ name: 'example:quantization', value: 'Q4_K_M' }],
      modelCard: { modelParameters: { task: 'text-generation', architectureFamily: 'llama', datasets: [{ ref: 'd1' }, { name: 'corpus' }] } },
    },
  ],
}

describe('bill of materials', () => {
  test('lists components including nested ones', () => {
    const summary = summarizeBom(bom)
    expect(summary.specVersion).toBe('1.6')
    expect(summary.subjectName).toBe('example-agent')
    expect(summary.components.map(c => c.name)).toEqual(['example-agent', 'requests', 'small-llm'])
    expect(summary.components[0].licenses).toEqual(['Apache-2.0'])
    expect(summary.components[1].licenses).toEqual(['Apache-2.0 OR MIT'])
    expect(summary.components[0].modelCard).toBeUndefined()
  })

  test('reads the model card of machine learning models', () => {
    const model = summarizeBom(JSON.stringify(bom)).components[2]
    expect(model.modelCard).toEqual({
      task: 'text-generation', architectureFamily: 'llama', quantization: 'Q4_K_M', datasets: ['d1', 'corpus'],
    })
  })

  test('validates version ranges like the backend', () => {
    for (const valid of ['', '*', '>=1.2.0 <2.0.0', '>= 1.2', '1.0.0', '<1.0 || >=3.0']) {
      expect(isValidVersionRange(valid)).toBe(true)
    }
    for (const invalid of ['>=', '>=1.0 ||', '=>1.0', '~1.0']) {
      expect(isValidVersionRange(invalid)).toBe(false)
    }
  })
})
