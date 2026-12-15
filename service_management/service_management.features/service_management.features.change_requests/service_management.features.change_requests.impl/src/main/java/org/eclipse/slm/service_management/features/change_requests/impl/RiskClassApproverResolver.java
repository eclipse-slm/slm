package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApproverResolver;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Approver rule of the risk classes: never an agent; with roles or groups configured on the class, the caller needs one
 * of them (a group also matches its subgroups); without, every person may approve. Access to the target of a change
 * request is checked separately.
 */
@Component
public class RiskClassApproverResolver implements ApproverResolver {

    private final RiskClassService riskClassService;

    public RiskClassApproverResolver(RiskClassService riskClassService) {
        this.riskClassService = riskClassService;
    }

    @Override
    public boolean canApprove(int riskClass, Authentication authentication) {
        var caller = Caller.of(authentication);
        return this.riskClassService.find(riskClass).map(rc -> matches(rc, caller)).orElse(false);
    }

    @Override
    public boolean canApproveAny(Authentication authentication) {
        var caller = Caller.of(authentication);
        return this.riskClassService.getAll().stream().anyMatch(rc -> matches(rc, caller));
    }

    static boolean matches(RiskClass riskClass, Caller caller) {
        if (caller.isAgent()) {
            return false;
        }
        var roles = riskClass.approverRoles();
        var groups = riskClass.approverGroups();
        if ((roles == null || roles.isEmpty()) && (groups == null || groups.isEmpty())) {
            // closed by default: without approver roles / groups only administrators approve
            return caller.isAdmin();
        }
        if (roles != null && roles.stream().anyMatch(caller.roles()::contains)) {
            return true;
        }
        return groups != null && groups.stream().anyMatch(group -> caller.groups().stream()
                .anyMatch(own -> own.equals(group) || own.startsWith(group.endsWith("/") ? group : group + "/")));
    }
}
