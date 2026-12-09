package org.eclipse.slm.notification_service.service.app.messaging.resources

import io.swagger.v3.oas.annotations.media.Schema
import org.eclipse.slm.notification_service.service.app.messaging.EventNotification
import org.eclipse.slm.notification_service.model.EventType
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.CapabilityJobDTO
import java.util.*

class CapabilityJobEventNotification(

    userId: String,

    timestamp: Date,

    override val eventType: CapabilityJobEventType,

    val capabilityJob: CapabilityJobDTO,

    ) : EventNotification(userId, timestamp) {
}

@Schema
enum class CapabilityJobEventType : EventType {
    CHANGED
}
