package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.springframework.security.core.Authentication;

/** Whether a caller may approve change requests of a risk class (rule of the class; never agents). */
public interface ApproverResolver {

    boolean canApprove(int riskClass, Authentication authentication);

    boolean canApproveAny(Authentication authentication);
}
