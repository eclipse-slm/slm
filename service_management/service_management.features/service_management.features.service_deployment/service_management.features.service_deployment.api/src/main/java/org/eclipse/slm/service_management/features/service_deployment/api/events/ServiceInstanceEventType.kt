package org.eclipse.slm.service_management.features.service_deployment.api.events

import org.eclipse.slm.common.messaging.MessageEventType

enum class ServiceInstanceEventType : MessageEventType {

    CREATED,
    UPDATED,
    /** After an update or rollback to an earlier version, additionally to UPDATED. */
    ROLLED_BACK,
    /** The post-deployment check could not be evaluated or the automatic rollback could not be started. */
    CHECK_NEEDS_ATTENTION,
    DELETED

}