package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.Requester;
import org.springframework.security.core.Authentication;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Handler of changes that another service has planned and carries out itself; {@code targetRef} names the plan. There
 * is at most one open change request per plan: proposing it again returns the open one. The owner of the plan keeps its
 * progress, so {@link #executionStatus} is reliable: the execution has no timeout and ends as soon as the status says
 * so. The methods throw if the owner of the plan cannot be asked.
 */
public interface PlannedChangeActionHandler extends ChangeRequestActionHandler {

    /** What the plan changes, as stated by its owner. */
    List<Change> plannedChanges(ChangeRequestCreateRequest request);

    /**
     * The person the change is proposed for, if the owner of the plan proposes it (e.g. for a rule this person
     * created); {@link #resolve} has checked their rights. They cannot approve it. Empty: the caller is the requester.
     */
    Optional<Requester> proposedFor(ChangeRequestCreateRequest request, Authentication caller);

    /** When the plan starts at the earliest: the validity of the approval counts from then on. */
    Optional<Instant> plannedStart(ChangeRequest changeRequest);

    /** Why the plan is not carried out any more (e.g. canceled), empty if it still waits for the approval. */
    Optional<String> closedReason(ChangeRequest changeRequest);

    /** The change request was rejected, withdrawn or failed: nothing of the plan may start any more. */
    void ended(ChangeRequest changeRequest, String reason);
}
