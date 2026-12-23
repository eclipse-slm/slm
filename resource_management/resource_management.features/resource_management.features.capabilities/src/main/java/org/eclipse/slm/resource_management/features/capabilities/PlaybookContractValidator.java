package org.eclipse.slm.resource_management.features.capabilities;

import org.eclipse.slm.ansible_service.api.PlaybookContract;
import org.eclipse.slm.resource_management.features.capabilities.exceptions.InvalidPlaybookContractException;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.Action;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;

import java.util.Collection;
import java.util.Objects;
import java.util.Optional;

/**
 * Checks the playbook contract a capability declares against the contract this SLM version supports
 * ({@link PlaybookContract}). Capabilities with at least one {@link AnsibleAction} must declare a compatible contract;
 * capabilities without Ansible actions need none. Used for every way a capability enters Resource Management (REST,
 * git import, initializer).
 */
public final class PlaybookContractValidator {

    private PlaybookContractValidator() {
    }

    /**
     * @param capabilityName   name used in messages
     * @param playbookContract contract declared by the capability, may be null
     * @param actions          actions of the capability, may be null
     * @return the reason why the capability is rejected, empty if it is accepted
     */
    public static Optional<String> check(String capabilityName, String playbookContract,
                                         Collection<? extends Action> actions) {
        var hasAnsibleAction = actions != null && actions.stream().filter(Objects::nonNull)
                .anyMatch(AnsibleAction.class::isInstance);
        if (!hasAnsibleAction) {
            return Optional.empty();
        }
        var name = capabilityName == null || capabilityName.isBlank() ? "<unnamed>" : capabilityName;
        var supported = "this SLM supports playbook contract " + PlaybookContract.MAJOR + ".x (up to "
                + PlaybookContract.VERSION + ")";
        if (playbookContract == null || playbookContract.isBlank()) {
            return Optional.of("Capability '" + name + "' declares no playbookContract; " + supported);
        }
        var version = PlaybookContract.parse(playbookContract);
        if (version.isEmpty()) {
            return Optional.of("Capability '" + name + "' declares an invalid playbookContract '"
                    + abbreviate(playbookContract) + "' (expected MAJOR.MINOR, e.g. " + PlaybookContract.VERSION
                    + "); " + supported);
        }
        if (!PlaybookContract.isSupported(playbookContract)) {
            return Optional.of("Capability '" + name + "' requires playbook contract " + version.get()
                    + ", but " + supported);
        }
        return Optional.empty();
    }

    /**
     * @throws InvalidPlaybookContractException (HTTP 422) if the capability is rejected
     */
    public static void validate(String capabilityName, String playbookContract, Collection<? extends Action> actions) {
        check(capabilityName, playbookContract, actions).ifPresent(reason -> {
            throw new InvalidPlaybookContractException(reason);
        });
    }

    private static String abbreviate(String value) {
        var trimmed = value.strip();
        return trimmed.length() > 20 ? trimmed.substring(0, 20) + "..." : trimmed;
    }
}
