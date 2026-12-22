import {
    EventNotification,
    EVENTCLASS,
    ResourceEventNotification,
    ResourceEventType,
    FirmwareUpdateJobEventNotification,
    CapabilityJobEventNotification,
    ServiceInstanceEventNotification, ServiceInstanceEventType,
    AasEventNotification, AasEventType, AasElementKind
} from "@/api/notification-service/client";
import {useCapabilitiesStore} from "@/stores/capabilitiesStore";
import {useDeviceNamesStore} from "@/stores/deviceNamesStore";

interface StoredNotification {
    subCategory?: string,
    eventType?: string,
    payload?: Record<string, unknown> | null,
}

class NotificationTextGenerator {

    static generateLocalizedText(eventNotification: EventNotification, _t) {
        // Stored notifications of the notification service (category / subCategory / eventType / payload)
        const notification = eventNotification as unknown as StoredNotification
        if (notification.subCategory === 'CLUSTER') {
            return NotificationTextGenerator.clusterText(notification)
        }
        if (notification.subCategory === 'PRODUCTION_WINDOW') {
            return NotificationTextGenerator.productionWindowText(notification)
        }
        if (notification.subCategory === 'AUTONOMY') {
            return NotificationTextGenerator.autonomyText(notification)
        }
        if (notification.subCategory === 'AGENT_ACTION' || notification.subCategory === 'APPROVAL') {
            return NotificationTextGenerator.agentText(notification)
        }

        switch (eventNotification.type) {

            case EVENTCLASS.ResourceEvent: {
                const resourceEvent = eventNotification as unknown as ResourceEventNotification

                switch (resourceEvent.eventType) {
                    case ResourceEventType.Created: {
                        return `Resource '${resourceEvent.resource.hostname}' created`
                    }
                    case ResourceEventType.Deleted: {
                        return `Resource '${resourceEvent.resource.hostname}' deleted`
                    }
                    case ResourceEventType.Updated: {
                        return `Resource '${resourceEvent.resource.hostname}' updated`
                    }
                }
            }

            case EVENTCLASS.CapabilityJobEvent: {
                const capabilityJobEventNotification = eventNotification  as unknown as CapabilityJobEventNotification;

                const capabilitiesStore = useCapabilitiesStore();
                const capability = capabilitiesStore.capabilityById(capabilityJobEventNotification.capabilityJob.capabilityId);

                const device = NotificationTextGenerator.deviceName(capabilityJobEventNotification.capabilityJob.resourceId);

                return `Capability '${capability?.name ?? capabilityJobEventNotification.capabilityJob.capabilityId}' ${capabilityJobEventNotification.capabilityJob.state?.toLowerCase()} on device '${device}'`
            }

            case EVENTCLASS.DiscoveryEvent: {
                return `Discovery job finished`
            }

            case EVENTCLASS.FirmwareUpdateJobEvent: {
                const firmwareUpdateJobEventNotification = eventNotification  as unknown as FirmwareUpdateJobEventNotification;
                const device = NotificationTextGenerator.deviceName(firmwareUpdateJobEventNotification.firmwareUpdateJob.resourceId);
                return `Firmware update job on device '${device}' turned into state '${firmwareUpdateJobEventNotification.firmwareUpdateJob.state}'`
            }

            case EVENTCLASS.ServiceInstanceEvent: {
                const serviceInstanceEventNotification = eventNotification  as unknown as ServiceInstanceEventNotification;
                switch (serviceInstanceEventNotification.eventType) {
                    case ServiceInstanceEventType.Created: {
                        return `Service '${serviceInstanceEventNotification.serviceInstance.id}' created`
                    }
                    case ServiceInstanceEventType.Deleted: {
                        return `Service '${serviceInstanceEventNotification.serviceInstance.id}' deleted`
                    }
                    case ServiceInstanceEventType.Updated: {
                        return `Service '${serviceInstanceEventNotification.serviceInstance.id}' updated`
                    }
                    case ServiceInstanceEventType.CheckNeedsAttention: {
                        return `Service '${serviceInstanceEventNotification.serviceInstance.id}': post-deployment check needs attention (not verified or rollback not started)`
                    }
                    case ServiceInstanceEventType.RolledBack: {
                        return `Service '${serviceInstanceEventNotification.serviceInstance.id}' rolled back`
                    }
                    default: {
                        return `Service '${serviceInstanceEventNotification.serviceInstance.id}': event '${serviceInstanceEventNotification.eventType}'`
                    }
                }
            }

            case EVENTCLASS.AasEvent: {
                const aasEventNotification = eventNotification as unknown as AasEventNotification;
                const resourceName = NotificationTextGenerator.deviceName(aasEventNotification.resourceId);
                const submodelName = aasEventNotification.submodelIdShort ?? aasEventNotification.submodelId;
                const action = aasEventNotification.eventType.toLowerCase();

                switch (aasEventNotification.elementKind) {
                    case AasElementKind.Shell: {
                        return `AAS of resource '${resourceName}' ${action}`
                    }
                    case AasElementKind.Submodel: {
                        return `Submodel '${submodelName}' of resource '${resourceName}' ${action}`
                    }
                    case AasElementKind.SubmodelReference: {
                        if (aasEventNotification.eventType === AasEventType.Created) {
                            return `Submodel '${submodelName}' added to resource '${resourceName}'`
                        }
                        return `Submodel '${submodelName}' removed from resource '${resourceName}'`
                    }
                }
                break;
            }

            default:
                return NotificationTextGenerator.generalText(notification)
        }

        return `Unhandled notification event of type '${eventNotification.type}`
    }

    /** The id as long as the name is not known. */
    static deviceName(id?: string): string {
        return useDeviceNamesStore().nameOf(id) ?? id ?? 'unknown'
    }

    /** Notifications without a text of their own: "Resource created". */
    static generalText({subCategory, eventType}: StoredNotification): string {
        const text = [subCategory, eventType].filter(Boolean).join(' ').replaceAll('_', ' ').toLowerCase()
        return text ? text.charAt(0).toUpperCase() + text.slice(1) : 'Notification'
    }

    /** The payload carries agent, summary and tool (an agent acting on behalf of a user). */
    static agentText(notification: StoredNotification): string {
        const payload = notification.payload ?? {}
        const agent = (payload['agent'] ?? 'An agent') as string
        if (notification.subCategory === 'AGENT_ACTION') {
            return `${agent}: ${(payload['summary'] ?? payload['tool'] ?? 'action executed') as string}`
        }
        const tool = (payload['tool'] ?? 'an action') as string
        switch (payload['status']) {
            case 'PENDING':
                return `${agent} requests approval for '${tool}'`
            case 'EXECUTED':
                return `Approved and executed: '${tool}' of ${agent}`
            case 'REJECTED':
                return `Rejected: '${tool}' of ${agent}`
            case 'FAILED':
                return `Approved but failed: '${tool}' of ${agent}`
            default:
                return `Approval for '${tool}' of ${agent}: ${(payload['status'] ?? notification.eventType) as string}`
        }
    }

    /** The payload carries clusterId, clusterName and clusterType (resource management). */
    /** Gated service jobs (production window): started, timed out, failed or cancelled by someone else. */
    static productionWindowText(notification: StoredNotification): string {
        const payload = notification.payload ?? {}
        const jobType = String(payload['jobType'] ?? 'job').toLowerCase().replaceAll('_', ' ')
        const detail = payload['detail'] ? `: ${payload['detail']}` : ''
        switch (payload['event']) {
            case 'GATE_OPENED':
                return `Production window open, waiting ${jobType} started`
            case 'GATE_TIMEOUT':
                return `Waiting ${jobType} timed out${detail}`
            case 'GATE_FAILED':
                return `Waiting ${jobType} failed${detail}`
            case 'GATE_CANCELLED':
                return `Waiting ${jobType} cancelled${detail}`
            default:
                return `Waiting ${jobType}: ${notification.eventType}${detail}`
        }
    }

    static clusterText(notification: StoredNotification): string {
        const payload = notification.payload ?? {}
        const name = (payload['clusterName'] ?? payload['clusterId'] ?? 'unknown') as string
        switch (notification.eventType) {
            case 'CREATED':
                return `Cluster '${name}' created`
            case 'DELETED':
                return `Cluster '${name}' deleted`
            case 'MODIFIED':
                return `Cluster '${name}' scaled`
            case 'FAILED':
                return `Operation on cluster '${name}' failed`
            default:
                return `Cluster '${name}': ${notification.eventType}`
        }
    }

    /**
     * The payload carries policyId, policyVersion, policyName, kind, changeRequestId and a ready-made message
     * (service management, autonomy policies).
     */
    static autonomyText(notification: StoredNotification): string {
        const payload = notification.payload ?? {}
        const message = payload['message']
        if (typeof message === 'string' && message.trim() !== '') {
            return message
        }
        const name = (payload['policyName'] ?? payload['policyId'] ?? 'unknown') as string
        const kind = (payload['kind'] ?? notification.eventType ?? 'event') as string
        return `Autonomy policy '${name}': ${kind}`
    }
}

export default NotificationTextGenerator;