package org.eclipse.slm.service_management.features.change_requests.api;

import java.util.Set;

/**
 * Configurable risk class with its approval rule.
 *
 * <ul>
 *   <li>{@code requiredApprovals}: number of approvals by different persons (never the requester, never an agent),
 *   e.g. 1, or 2 for four eyes. 0 together with {@code autoApprove} approves without a person.</li>
 *   <li>{@code approverRoles} / {@code approverGroups}: realm roles or groups (full path, e.g. {@code /shift-leads})
 *   of which an approver needs at least one; both empty: everyone with access to the target.</li>
 *   <li>{@code agentsMayPropose}: false = agents may not create change requests of this class (e.g. safety).</li>
 *   <li>{@code autoApprove}: approved on submission if all evidence passed.</li>
 * </ul>
 */
public record RiskClass(int level, String name, String description, int requiredApprovals,
                        Set<String> approverRoles, Set<String> approverGroups,
                        boolean agentsMayPropose, boolean autoApprove) {
}
