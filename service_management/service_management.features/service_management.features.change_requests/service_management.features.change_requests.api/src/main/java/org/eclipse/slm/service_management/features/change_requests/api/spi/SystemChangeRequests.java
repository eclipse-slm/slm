package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.Trigger;

import java.util.List;
import java.util.UUID;

/**
 * For operations the SLM starts itself that need no approval, e.g. an automatic rollback after a failed post-deployment
 * check: they are recorded as change request (type SYSTEM, requester SYSTEM) so that the change history of the
 * instance shows who changed what and why, like for every other change. The change request is created already
 * EXECUTING; the operation carries its id and completes it when it ends, or the caller completes it with
 * {@link ChangeRequestCompletion} if the operation could not be started.
 */
public interface SystemChangeRequests {

    /**
     * @param action          what the SLM does (e.g. {@link ChangeRequestAction#ROLLBACK})
     * @param title           short title
     * @param reason          shown as description
     * @param approverRef     the rule that allows it without a person, e.g. {@code rule:post-deployment-check}
     * @param onBehalfOf      subject of the person whose rights were checked for the change this one follows, or null
     * @param trigger         what led to it (e.g. type POST_DEPLOYMENT_CHECK, ref the order id)
     * @param relatedChangeRequestId change request of the operation this one reacts to, or null
     * @param ownerGroups     groups that own the target and may see the change request
     */
    record SystemChange(ChangeRequestAction action, String title, String reason, String approverRef,
                        String actor, String onBehalfOf, Trigger trigger, UUID relatedChangeRequestId,
                        UUID resourceId, UUID serviceInstanceId, UUID serviceOfferingId, UUID fromVersionId,
                        UUID toVersionId, List<String> ownerGroups) {
    }

    /** Records the change as executing change request; no approval, no execution (the caller starts the operation). */
    ChangeRequest recordStarted(SystemChange change);
}
