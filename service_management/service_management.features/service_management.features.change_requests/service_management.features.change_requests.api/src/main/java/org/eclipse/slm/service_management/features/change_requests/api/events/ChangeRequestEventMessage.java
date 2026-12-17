package org.eclipse.slm.service_management.features.change_requests.api.events;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.eclipse.slm.common.messaging.AbstractEventMessage;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * RabbitMQ message (exchange {@value #EXCHANGE_NAME}) on every change of a change request, for the notification
 * service. Carries what is needed to find the recipients: the owner groups of the target resource (who may see the
 * request) and the approver roles / groups of its risk class (empty: everyone who may see it).
 */
public class ChangeRequestEventMessage extends AbstractEventMessage<ChangeRequestEventType> {

    public static final String EXCHANGE_NAME = "change-requests";

    public static final String ROUTING_KEY_PREFIX = "request";

    private final UUID changeRequestId;
    private final String title;
    private final ChangeRequestAction action;
    private final ChangeRequestState state;
    private final int riskClass;
    private final String requesterSubject;
    private final String requesterName;
    private final RequesterType requesterType;
    private final UUID targetResourceId;
    private final UUID targetServiceInstanceId;
    private final Set<String> resourceOwnerGroups;
    private final Set<String> approverRoles;
    private final Set<String> approverGroups;
    private final List<String> reasons;

    @JsonCreator
    public ChangeRequestEventMessage(@JsonProperty("eventType") ChangeRequestEventType eventType,
                                     @JsonProperty("changeRequestId") UUID changeRequestId,
                                     @JsonProperty("title") String title,
                                     @JsonProperty("action") ChangeRequestAction action,
                                     @JsonProperty("state") ChangeRequestState state,
                                     @JsonProperty("riskClass") int riskClass,
                                     @JsonProperty("requesterSubject") String requesterSubject,
                                     @JsonProperty("requesterName") String requesterName,
                                     @JsonProperty("requesterType") RequesterType requesterType,
                                     @JsonProperty("targetResourceId") UUID targetResourceId,
                                     @JsonProperty("targetServiceInstanceId") UUID targetServiceInstanceId,
                                     @JsonProperty("resourceOwnerGroups") Set<String> resourceOwnerGroups,
                                     @JsonProperty("approverRoles") Set<String> approverRoles,
                                     @JsonProperty("approverGroups") Set<String> approverGroups,
                                     @JsonProperty("reasons") List<String> reasons) {
        super(EXCHANGE_NAME, ROUTING_KEY_PREFIX, eventType);
        this.changeRequestId = changeRequestId;
        this.title = title;
        this.action = action;
        this.state = state;
        this.riskClass = riskClass;
        this.requesterSubject = requesterSubject;
        this.requesterName = requesterName;
        this.requesterType = requesterType;
        this.targetResourceId = targetResourceId;
        this.targetServiceInstanceId = targetServiceInstanceId;
        this.resourceOwnerGroups = resourceOwnerGroups == null ? Set.of() : Set.copyOf(resourceOwnerGroups);
        this.approverRoles = approverRoles == null ? Set.of() : Set.copyOf(approverRoles);
        this.approverGroups = approverGroups == null ? Set.of() : Set.copyOf(approverGroups);
        this.reasons = reasons == null ? List.of() : List.copyOf(reasons);
    }

    public UUID getChangeRequestId() { return changeRequestId; }
    public String getTitle() { return title; }
    public ChangeRequestAction getAction() { return action; }
    public ChangeRequestState getState() { return state; }
    public int getRiskClass() { return riskClass; }
    public String getRequesterSubject() { return requesterSubject; }
    public String getRequesterName() { return requesterName; }
    public RequesterType getRequesterType() { return requesterType; }
    public UUID getTargetResourceId() { return targetResourceId; }
    public UUID getTargetServiceInstanceId() { return targetServiceInstanceId; }
    public Set<String> getResourceOwnerGroups() { return resourceOwnerGroups; }
    public Set<String> getApproverRoles() { return approverRoles; }
    public Set<String> getApproverGroups() { return approverGroups; }
    public List<String> getReasons() { return reasons; }

    /** Whether persons have to decide now (the approvers are notified), otherwise it is an information. */
    public boolean isDecisionPending() {
        return state == ChangeRequestState.SUBMITTED;
    }
}
