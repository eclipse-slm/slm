import { describe, expect, it, vi } from 'vitest'

vi.mock('@/stores/capabilitiesStore', () => ({ useCapabilitiesStore: () => ({}) }))
vi.mock('@/stores/resourceDevicesStore', () => ({ useResourceDevicesStore: () => ({}) }))

import NotificationTextGenerator from '@/utils/notificationTextGenerator'

function cluster (eventType: string, payload: Record<string, unknown> | null) {
  return { category: 'RESOURCES', subCategory: 'CLUSTER', eventType, payload } as never
}

describe('cluster notifications', () => {
  it('names the cluster from the payload', () => {
    const payload = { clusterId: 'c-1', clusterName: 'edge-k3s', clusterType: 'K3s' }
    expect(NotificationTextGenerator.generateLocalizedText(cluster('CREATED', payload), null)).toBe("Cluster 'edge-k3s' created")
    expect(NotificationTextGenerator.generateLocalizedText(cluster('DELETED', payload), null)).toBe("Cluster 'edge-k3s' deleted")
    expect(NotificationTextGenerator.generateLocalizedText(cluster('MODIFIED', payload), null)).toBe("Cluster 'edge-k3s' scaled")
    expect(NotificationTextGenerator.generateLocalizedText(cluster('FAILED', payload), null)).toBe("Operation on cluster 'edge-k3s' failed")
  })

  it('falls back to the id, and to unknown without payload', () => {
    expect(NotificationTextGenerator.generateLocalizedText(cluster('FAILED', { clusterId: 'c-1' }), null))
      .toBe("Operation on cluster 'c-1' failed")
    expect(NotificationTextGenerator.generateLocalizedText(cluster('CREATED', null), null)).toBe("Cluster 'unknown' created")
  })
})

describe('agent notifications', () => {
  function agent (subCategory: string, payload: Record<string, unknown>) {
    return { category: 'AGENTS', subCategory, eventType: 'CREATED', payload } as never
  }

  it('describes executed agent actions', () => {
    const text = NotificationTextGenerator.generateLocalizedText(
      agent('AGENT_ACTION', { agent: 'claude (slm-mcp)', summary: 'Installed capability docker', tool: 'slm_install_capability' }), null)
    expect(text).toBe('claude (slm-mcp): Installed capability docker')
  })

  it('describes approval requests and decisions', () => {
    const payload = { agent: 'monitor', tool: 'slm_delete_resource' }
    expect(NotificationTextGenerator.generateLocalizedText(agent('APPROVAL', { ...payload, status: 'PENDING' }), null))
      .toBe("monitor requests approval for 'slm_delete_resource'")
    expect(NotificationTextGenerator.generateLocalizedText(agent('APPROVAL', { ...payload, status: 'REJECTED' }), null))
      .toBe("Rejected: 'slm_delete_resource' of monitor")
  })
})
