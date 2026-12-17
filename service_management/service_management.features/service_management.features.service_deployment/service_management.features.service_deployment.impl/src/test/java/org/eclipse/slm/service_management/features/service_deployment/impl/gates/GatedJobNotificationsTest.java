package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventType;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class GatedJobNotificationsTest {

    private static final String REQUESTER = "8d5c1e0a-0000-0000-0000-000000000001";

    private static GatedServiceJob job(GatedJobState state) {
        var job = new GatedServiceJob();
        job.setId(UUID.randomUUID());
        job.setType(GatedJobType.UPDATE);
        job.setState(state);
        job.setResourceId(UUID.randomUUID());
        job.setServiceInstanceId(UUID.randomUUID());
        job.setRequestedBy(REQUESTER);
        return job;
    }

    @Test
    void timeoutAndFailureNotifyTheRequesterAsFailed() {
        for (var type : new JobGateEventType[]{JobGateEventType.GATE_TIMEOUT, JobGateEventType.GATE_FAILED}) {
            var job = job(GatedJobState.TIMED_OUT);
            var message = GatedJobNotifications.of(job, type, "Production window did not open").orElseThrow();
            assertThat(message.getUserId()).isEqualTo(REQUESTER);
            assertThat(message.getCategory()).isEqualTo(NotificationCategory.SERVICES);
            assertThat(message.getSubCategory()).isEqualTo(NotificationSubCategory.PRODUCTION_WINDOW);
            assertThat(message.getNotificationEventType()).isEqualTo(NotificationEventType.FAILED);
            @SuppressWarnings("unchecked")
            var payload = (Map<String, Object>) message.getPayload();
            assertThat(payload).containsEntry("jobType", "UPDATE").containsEntry("state", "TIMED_OUT")
                    .containsEntry("event", type.name()).containsEntry("detail", "Production window did not open")
                    .containsEntry("serviceInstanceId", job.getServiceInstanceId().toString())
                    .containsEntry("resourceId", job.getResourceId().toString());
        }
    }

    @Test
    void startNotifiesTheRequester() {
        var job = job(GatedJobState.STARTED);
        job.setServiceOrderId(UUID.randomUUID());
        var message = GatedJobNotifications.of(job, JobGateEventType.GATE_OPENED, "open").orElseThrow();
        assertThat(message.getNotificationEventType()).isEqualTo(NotificationEventType.UPDATED);
        @SuppressWarnings("unchecked")
        var payload = (Map<String, Object>) message.getPayload();
        assertThat(payload).containsEntry("serviceOrderId", job.getServiceOrderId().toString());
    }

    @Test
    void cancelNotifiesOnlyWhenSomeoneElseCancelled() {
        var own = job(GatedJobState.CANCELLED);
        own.setCancelledBy(REQUESTER);
        assertThat(GatedJobNotifications.of(own, JobGateEventType.GATE_CANCELLED, "x")).isEmpty();

        var replaced = job(GatedJobState.CANCELLED);
        replaced.setCancelledBy("replaced by UNDEPLOY");
        assertThat(GatedJobNotifications.of(replaced, JobGateEventType.GATE_CANCELLED, "x").orElseThrow()
                .getNotificationEventType()).isEqualTo(NotificationEventType.DELETED);
    }

    @Test
    void waitingBypassAndSystemRequesterAreNotNotified() {
        assertThat(GatedJobNotifications.of(job(GatedJobState.WAITING), JobGateEventType.GATE_WAITING, "x")).isEmpty();
        assertThat(GatedJobNotifications.of(job(GatedJobState.STARTED), JobGateEventType.GATE_BYPASSED, "x")).isEmpty();
        var system = job(GatedJobState.TIMED_OUT);
        system.setRequestedBy("system");
        assertThat(GatedJobNotifications.of(system, JobGateEventType.GATE_TIMEOUT, "x")).isEmpty();
    }
}
