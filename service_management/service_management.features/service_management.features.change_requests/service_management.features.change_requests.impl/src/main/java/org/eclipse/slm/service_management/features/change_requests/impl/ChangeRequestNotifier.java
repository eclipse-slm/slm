package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.events.ChangeRequestEvent;
import org.eclipse.slm.service_management.features.change_requests.api.events.ChangeRequestEventMessage;
import org.eclipse.slm.common.messaging.GenericMessageSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

/**
 * Forwards change request events to RabbitMQ for the notification service, with the owner groups of the target and
 * the approver roles / groups of the risk class as recipients. Drafts and intermediate steps are not forwarded.
 */
@Component
public class ChangeRequestNotifier extends GenericMessageSender<ChangeRequestEventMessage> {

    private static final Logger LOG = LoggerFactory.getLogger(ChangeRequestNotifier.class);

    static final Set<ChangeRequestEventType> FORWARDED = Set.of(ChangeRequestEventType.SUBMITTED,
            ChangeRequestEventType.ESCALATED, ChangeRequestEventType.APPROVAL_GIVEN, ChangeRequestEventType.APPROVED,
            ChangeRequestEventType.AUTO_APPROVED, ChangeRequestEventType.REJECTED, ChangeRequestEventType.WITHDRAWN,
            ChangeRequestEventType.SUCCEEDED, ChangeRequestEventType.FAILED, ChangeRequestEventType.EMERGENCY_EXECUTED,
            ChangeRequestEventType.REVIEW_CONFIRMED, ChangeRequestEventType.REVIEW_REVERTED,
            ChangeRequestEventType.REVIEW_OVERDUE);

    private final ChangeRequestJpaRepository repository;

    private final RiskClassService riskClassService;

    public ChangeRequestNotifier(RabbitTemplate rabbitTemplate, ChangeRequestJpaRepository repository,
                                 RiskClassService riskClassService) throws Exception {
        super(rabbitTemplate);
        this.repository = repository;
        this.riskClassService = riskClassService;
    }

    @EventListener
    public void onChangeRequestEvent(ChangeRequestEvent event) {
        if (!FORWARDED.contains(event.type())) {
            return;
        }
        try {
            var entity = this.repository.findById(event.changeRequestId()).orElse(null);
            if (entity == null) {
                return;
            }
            var riskClass = this.riskClassService.find(entity.riskClass).orElse(null);
            this.sendMessage(new ChangeRequestEventMessage(event.type(), entity.id, entity.title, entity.action,
                    entity.state, entity.riskClass, entity.requesterSubject, entity.requesterName, entity.requesterType,
                    entity.targetResourceId, entity.targetServiceInstanceId, new HashSet<>(entity.resourceOwnerGroups),
                    riskClass == null ? Set.of() : riskClass.approverRoles(),
                    riskClass == null ? Set.of() : riskClass.approverGroups(),
                    entity.escalationReasons));
        } catch (RuntimeException e) {
            LOG.warn("Change request event {} [id='{}'] not sent to the notification service ({})", event.type(),
                    event.changeRequestId(), e.getClass().getSimpleName());
        }
    }
}
