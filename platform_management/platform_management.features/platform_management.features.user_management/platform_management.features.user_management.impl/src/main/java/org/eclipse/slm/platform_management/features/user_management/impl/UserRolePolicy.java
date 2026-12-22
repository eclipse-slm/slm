package org.eclipse.slm.platform_management.features.user_management.impl;

import org.eclipse.slm.common.restserver.access.SlmRoles;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Which realm roles administrators may assign to users, and which of them exclude each other. An allow list: roles of
 * the SLM itself (e.g. {@code slm-system}) and roles of Keycloak can never be assigned here. Installations add their own
 * roles, e.g. approver roles of risk classes, with {@code user-management.additional-assignable-roles}.
 */
@Component
public class UserRolePolicy {

    public static final String ROLE_APPROVER = "slm-approver";

    /** Every user created by Platform Management gets them; the realm's default role contains no SLM roles. */
    public static final List<String> BASE_ROLES = List.of("slm-user", "basyx-write");

    static final List<String> STANDARD_ROLES =
            List.of(SlmRoles.ADMIN, ROLE_APPROVER, SlmRoles.OPERATOR, SlmRoles.AGENT, SlmRoles.DEVICE);

    /** Managed by the SLM or Keycloak, never assignable, not even by configuration. */
    private static final Set<String> RESERVED_ROLES = Set.of("slm-user", "basyx-write", "slm-system",
            "slm-resource-reader", "offline_access", "uma_authorization");

    private final Set<String> assignableRoles;

    public UserRolePolicy(
            @Value("${user-management.additional-assignable-roles:}") List<String> additionalAssignableRoles) {
        var roles = new LinkedHashSet<>(STANDARD_ROLES);
        additionalAssignableRoles.stream().map(String::trim).filter(role -> !role.isEmpty()).forEach(role -> {
            if (RESERVED_ROLES.contains(role) || role.startsWith("default-roles-")) {
                throw new IllegalArgumentException("Role '" + role
                        + "' in user-management.additional-assignable-roles is reserved and cannot be assignable");
            }
            roles.add(role);
        });
        this.assignableRoles = roles;
    }

    public Set<String> assignableRoles() {
        return this.assignableRoles;
    }

    /** Agents and devices never approve or administrate, so these roles exclude each other. */
    public void validate(Collection<String> roles) {
        var notAssignable = new TreeSet<>(roles);
        notAssignable.removeAll(this.assignableRoles);
        if (!notAssignable.isEmpty()) {
            throw new InvalidUserRolesException("Roles " + notAssignable + " cannot be assigned, assignable are "
                    + this.assignableRoles);
        }
        for (var restricted : List.of(SlmRoles.AGENT, SlmRoles.DEVICE)) {
            for (var privileged : List.of(SlmRoles.ADMIN, ROLE_APPROVER)) {
                if (roles.contains(restricted) && roles.contains(privileged)) {
                    throw new InvalidUserRolesException(
                            "The roles '" + restricted + "' and '" + privileged + "' cannot be combined");
                }
            }
        }
    }
}
