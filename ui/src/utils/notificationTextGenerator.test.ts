import { describe, expect, it, vi } from 'vitest'

vi.mock('@/stores/capabilitiesStore', () => ({ useCapabilitiesStore: () => ({}) }))
vi.mock('@/stores/deviceNamesStore', () => ({
  useDeviceNamesStore: () => ({ nameOf: (id: string) => (id === 'd-1' ? 'edge-01' : undefined) }),
}))

import { EVENTCLASS } from '@/api/notification-service/client'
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

function autonomy (payload: Record<string, unknown> | null) {
  return { category: 'SERVICES', subCategory: 'AUTONOMY', eventType: 'UPDATED', payload } as never
}

describe('autonomy notifications', () => {
  it('shows the message of the payload', () => {
    const payload = {
      policyId: 'p-1', policyVersion: 2, policyName: 'Line limits', kind: 'AUTO_APPROVED',
      changeRequestId: 'cr-1', message: "Change request 'cr-1' approved automatically by policy 'Line limits' v2",
    }
    expect(NotificationTextGenerator.generateLocalizedText(autonomy(payload), null))
      .toBe("Change request 'cr-1' approved automatically by policy 'Line limits' v2")
  })

  it('falls back to policy name and kind without message', () => {
    expect(NotificationTextGenerator.generateLocalizedText(autonomy({ policyName: 'Line limits', kind: 'REVIEW_OVERDUE' }), null))
      .toBe("Autonomy policy 'Line limits': REVIEW_OVERDUE")
    expect(NotificationTextGenerator.generateLocalizedText(autonomy(null), null)).toBe("Autonomy policy 'unknown': UPDATED")
  })
})

describe('agent notifications', () => {
  function agent (subCategory: string, payload: Record<string, unknown>) {
    return { category: 'AGENTS', subCategory, eventType: 'CREATED', payload } as never
  }

  it('describes executed agent actions', () => {
    const text = NotificationTextGenerator.generateLocalizedText(
      agent('AGENT_ACTION', { agent: 'assistant-1', summary: 'Installed capability docker', tool: 'install_item' }), null)
    expect(text).toBe('assistant-1: Installed capability docker')
  })

  it('describes approval requests and decisions', () => {
    const payload = { agent: 'monitor', tool: 'delete_item' }
    expect(NotificationTextGenerator.generateLocalizedText(agent('APPROVAL', { ...payload, status: 'PENDING' }), null))
      .toBe("monitor requests approval for 'delete_item'")
    expect(NotificationTextGenerator.generateLocalizedText(agent('APPROVAL', { ...payload, status: 'REJECTED' }), null))
      .toBe("Rejected: 'delete_item' of monitor")
  })
})

describe('production window notifications', () => {
  function gated (payload: Record<string, unknown>) {
    return { category: 'SERVICES', subCategory: 'PRODUCTION_WINDOW', eventType: 'FAILED', payload } as never
  }

  it('describes start, timeout and cancel of waiting jobs', () => {
    expect(NotificationTextGenerator.generateLocalizedText(gated({ event: 'GATE_OPENED', jobType: 'DEPLOY' }), null))
      .toBe('Production window open, waiting deploy started')
    expect(NotificationTextGenerator.generateLocalizedText(
      gated({ event: 'GATE_TIMEOUT', jobType: 'UPDATE', detail: 'Production window did not open' }), null))
      .toBe('Waiting update timed out: Production window did not open')
    expect(NotificationTextGenerator.generateLocalizedText(
      gated({ event: 'GATE_CANCELLED', jobType: 'UPDATE', detail: 'Replaced by UNDEPLOY of the instance' }), null))
      .toBe('Waiting update cancelled: Replaced by UNDEPLOY of the instance')
  })
})

describe('device and other notifications', () => {
  function firmware (resourceId: string) {
    return { type: EVENTCLASS.FirmwareUpdateJobEvent, firmwareUpdateJob: { resourceId, state: 'ACTIVATED' } } as never
  }

  it('names the device, or its id as long as the name is unknown', () => {
    expect(NotificationTextGenerator.generateLocalizedText(firmware('d-1'), null)).toContain("device 'edge-01'")
    expect(NotificationTextGenerator.generateLocalizedText(firmware('d-2'), null)).toContain("device 'd-2'")
  })

  it('describes notifications without a text of their own', () => {
    expect(NotificationTextGenerator.generateLocalizedText({ subCategory: 'JOB', eventType: 'FAILED' } as never, null)).toBe('Job failed')
  })
})
