package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlan;

import java.util.UUID;

/**
 * Proposes the change request for a plan that no user triggered directly, e.g. one of an update rule. It counts as a
 * request of the plan's requester: their current rights are checked, and they cannot approve it. Plans of a user are
 * proposed by the user.
 */
public interface ResourceChangeProposals {

    /**
     * May be repeated: as long as a change request for the plan is open, its id is returned again.
     *
     * @param reason shown to the approvers
     * @return id of the change request
     * @throws ProposalRefusedException if the requester lacks the rights or the plan is closed: do not try again
     * @throws RuntimeException         if the service management cannot answer: try again later
     */
    UUID propose(ResourceChangePlan plan, String reason);

    class ProposalRefusedException extends RuntimeException {

        public ProposalRefusedException(String message) {
            super(message);
        }
    }
}
