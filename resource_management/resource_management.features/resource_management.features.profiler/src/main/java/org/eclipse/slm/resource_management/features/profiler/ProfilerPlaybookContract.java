package org.eclipse.slm.resource_management.features.profiler;

import org.eclipse.slm.ansible_service.api.PlaybookContract;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

/**
 * Checks the playbook contract a profiler declares against the contract this SLM version supports
 * ({@link PlaybookContract}), with the same rules as for capabilities: a profiler with an {@link AnsibleAction} must
 * declare a contract whose major equals and whose minor is not greater than the supported one. Used for every way a
 * profiler enters Resource Management (REST, git import, initializer).
 */
public final class ProfilerPlaybookContract {

    private ProfilerPlaybookContract() {
    }

    /**
     * @return the reason why the profiler is rejected, empty if it is accepted
     */
    public static Optional<String> check(String profilerName, String playbookContract, Action action) {
        if (!(action instanceof AnsibleAction)) {
            return Optional.empty();
        }
        var name = profilerName == null || profilerName.isBlank() ? "<unnamed>" : profilerName;
        var supported = "this SLM supports playbook contract " + PlaybookContract.MAJOR + ".x (up to "
                + PlaybookContract.VERSION + ")";
        if (playbookContract == null || playbookContract.isBlank()) {
            return Optional.of("Profiler '" + name + "' declares no playbookContract; " + supported);
        }
        var version = PlaybookContract.parse(playbookContract);
        if (version.isEmpty()) {
            var trimmed = playbookContract.strip();
            return Optional.of("Profiler '" + name + "' declares an invalid playbookContract '"
                    + (trimmed.length() > 20 ? trimmed.substring(0, 20) + "..." : trimmed)
                    + "' (expected MAJOR.MINOR, e.g. " + PlaybookContract.VERSION + "); " + supported);
        }
        if (!PlaybookContract.isSupported(playbookContract)) {
            return Optional.of("Profiler '" + name + "' requires playbook contract " + version.get() + ", but " + supported);
        }
        return Optional.empty();
    }

    /**
     * @throws ResponseStatusException (HTTP 422) if the profiler is rejected
     */
    public static void validate(String profilerName, String playbookContract, Action action) {
        check(profilerName, playbookContract, action).ifPresent(reason -> {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, reason);
        });
    }
}
