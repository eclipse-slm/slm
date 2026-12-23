import {describe, expect, it} from 'vitest'
import {filterServices, groupServices, portLinks, type ServiceRow, versionChanges} from './serviceInstances'

const offering = {
  name: 'Grafana', description: '', shortDescription: '', serviceCategoryId: 1, serviceVendorId: 'v',
  versions: [
    {id: 'v1', version: '1.0', created: '2026-01-01T00:00:00Z'},
    {id: 'v3', version: '3.0', created: '2026-03-01T00:00:00Z'},
    {id: 'v2', version: '2.0', created: '2026-02-01T00:00:00Z'},
  ],
}
const row = (id: string, more: Partial<ServiceRow> = {}, groupIds: string[] = []): ServiceRow => ({
  rowId: id, instance: {id, groupIds, serviceOfferingVersionId: 'v1', tags: ['line-1']},
  name: 'Grafana', version: '1.0', target: 'edge-1', updateAvailable: false, ...more,
})

describe('versionChanges', () => {
  it('lists the other versions, newest first, with their direction', () => {
    expect(versionChanges(offering, 'v2').map(c => [c.version, c.newer])).toEqual([['3.0', true], ['1.0', false]])
  })

  it('is empty for an unknown version or offering', () => {
    expect(versionChanges(offering, 'gone')).toEqual([])
    expect(versionChanges(undefined, 'v1')).toEqual([])
  })
})

describe('portLinks', () => {
  it('needs ports and an address', () => {
    expect(portLinks({metaData: {ports: '[80,443]'}}, '10.0.0.1'))
      .toEqual([{text: '80', link: 'http://10.0.0.1:80'}, {text: '443', link: 'http://10.0.0.1:443'}])
    expect(portLinks({metaData: {ports: '[80]'}}, undefined)).toEqual([])
    expect(portLinks({}, '10.0.0.1')).toEqual([])
    expect(portLinks({metaData: {ports: 'broken'}}, '10.0.0.1')).toEqual([])
  })
})

describe('filterServices', () => {
  const rows = [row('a'), row('b', {target: 'edge-2', updateAvailable: true})]

  it('searches name, device, id and tags', () => {
    expect(filterServices(rows, {text: 'EDGE-2'}).map(r => r.rowId)).toEqual(['b'])
    expect(filterServices(rows, {text: 'line-1'})).toHaveLength(2)
    expect(filterServices(rows, {text: null})).toHaveLength(2)
  })

  it('combines the filters', () => {
    expect(filterServices(rows, {updateAvailable: true}).map(r => r.rowId)).toEqual(['b'])
    expect(filterServices(rows, {versionId: 'v2'})).toEqual([])
    expect(filterServices(rows, {updateAvailable: true, text: 'edge-1'})).toEqual([])
  })
})

describe('groupServices', () => {
  it('repeats a service for each of its groups with an own row id', () => {
    const rows = groupServices([row('a', {}, ['g1', 'g2']), row('b')], id => id === 'g1' ? 'Group 1' : undefined, 'none')
    expect(rows.map(r => [r.rowId, r.groupName])).toEqual([['a_g1', 'Group 1'], ['a_g2', 'g2'], ['b', 'none']])
  })
})
