package org.eclipse.slm.notification_service.service.app.messaging.changerequests;

import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.notification_service.communication.websocket.NotificationWsService;
import org.eclipse.slm.notification_service.persistence.api.NotificationRepository;
import org.eclipse.slm.notification_service.service.app.messaging.UserUtils;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.events.ChangeRequestEventMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChangeRequestEventMessageListenerTest {

    private UserUtils userUtils;
    private KeycloakAdminClient keycloakAdminClient;
    private ChangeRequestEventMessageListener listener;

    @BeforeEach
    void setUp() {
        userUtils = mock(UserUtils.class);
        keycloakAdminClient = mock(KeycloakAdminClient.class);
        when(userUtils.getUserIdsFromGroups(Set.of("/users/owner", "/line-1"))).thenReturn(List.of("owner", "lead", "worker", "agent"));
        when(userUtils.getUserIdsFromGroups(Set.of("/shift-leads"))).thenReturn(List.of("lead", "elsewhere"));
        when(keycloakAdminClient.getUserIdsAssignedToRole("maintenance")).thenReturn(List.of("worker"));
        listener = new ChangeRequestEventMessageListener(mock(ConnectionFactory.class), mock(RabbitTemplate.class),
                userUtils, keycloakAdminClient, mock(NotificationRepository.class), mock(NotificationWsService.class));
    }

    private static ChangeRequestEventMessage message(ChangeRequestEventType type, ChangeRequestState state,
                                                     Set<String> roles, Set<String> groups) {
        return new ChangeRequestEventMessage(type, UUID.randomUUID(), "Timeout", ChangeRequestAction.UPDATE, state, 1,
                "agent", "engineering-agent", RequesterType.AGENT, UUID.randomUUID(), null,
                Set.of("/users/owner", "/line-1"), roles, groups, List.of());
    }

    @Test
    void pendingDecisionGoesToApproversWithAccessWithoutRequester() {
        var recipients = listener.recipients(message(ChangeRequestEventType.SUBMITTED, ChangeRequestState.SUBMITTED,
                Set.of("maintenance"), Set.of("/shift-leads")));
        assertThat(recipients).containsExactlyInAnyOrder("lead", "worker");
    }

    @Test
    void pendingDecisionWithoutRestrictionGoesToEveryoneWithAccess() {
        var recipients = listener.recipients(message(ChangeRequestEventType.SUBMITTED, ChangeRequestState.SUBMITTED,
                Set.of(), Set.of()));
        assertThat(recipients).containsExactlyInAnyOrder("owner", "lead", "worker");
    }

    @Test
    void outcomeGoesToRequesterAndEveryoneWithAccess() {
        var recipients = listener.recipients(message(ChangeRequestEventType.SUCCEEDED, ChangeRequestState.SUCCEEDED,
                Set.of("maintenance"), Set.of()));
        assertThat(recipients).containsExactlyInAnyOrder("owner", "lead", "worker", "agent");
    }

    @Test
    void overdueEmergencyReviewRemindsTheAdministrators() {
        when(keycloakAdminClient.getUserIdsAssignedToRole("slm-admin")).thenReturn(List.of("admin"));
        var recipients = listener.recipients(message(ChangeRequestEventType.REVIEW_OVERDUE,
                ChangeRequestState.SUCCEEDED, Set.of(), Set.of()));
        assertThat(recipients).contains("admin", "owner");
    }

    @Test
    void declaresItsDurableTopicExchange() {
        var admin = mock(RabbitAdmin.class);
        listener.declareExchange(admin);
        var exchange = ArgumentCaptor.forClass(TopicExchange.class);
        verify(admin).declareExchange(exchange.capture());
        assertThat(exchange.getValue().getName()).isEqualTo(ChangeRequestEventMessage.EXCHANGE_NAME);
        assertThat(exchange.getValue().isDurable()).isTrue();
        assertThat(exchange.getValue().isAutoDelete()).isFalse();
    }
}
