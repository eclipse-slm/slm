package org.eclipse.slm.resource_management.common.actions;

import org.eclipse.slm.resource_management.common.exceptions.InvalidActionDefinitionException;

import java.util.Collection;
import java.util.List;

/**
 * Format and length checks for Ansible action definitions (repository, ref, playbook, connection types, timeout) when capabilities or
 * profilers are registered. The ansible_service checks the repository itself (allowed hosts, schemes) when a job is
 * created; this only rejects definitions that can never work.
 *
 * <p>Messages name the offending field but never echo its value (repository URLs may contain credentials).
 */
public final class AnsibleActionValidator {

    public static final int MAX_REPO_LENGTH = 1000;
    public static final int MAX_REF_LENGTH = 255;
    public static final int MAX_PLAYBOOK_LENGTH = 255;
    public static final int MIN_TIMEOUT_MINUTES = 1;
    /** Mirrors ansible-service.jobs.max-timeout-minutes of the ansible_service (default 240). */
    public static final int MAX_TIMEOUT_MINUTES = 240;

    private AnsibleActionValidator() {
    }

    /**
     * @param actionName name of the action used in messages, e.g. "INSTALL action"
     * @throws InvalidActionDefinitionException if a field is invalid
     */
    public static void validate(String actionName, String repo, String ref, String playbook,
                                Collection<?> connectionTypes, Integer timeoutMinutes) {
        requireText(actionName, "repo", repo, MAX_REPO_LENGTH);
        requireText(actionName, "ref", ref, MAX_REF_LENGTH);
        requireText(actionName, "playbook", playbook, MAX_PLAYBOOK_LENGTH);
        if (connectionTypes == null || connectionTypes.isEmpty()) {
            throw invalid(actionName, "connectionTypes must not be empty");
        }
        if (containsWhitespaceOrControl(repo)) {
            throw invalid(actionName, "repo must not contain whitespace or control characters");
        }
        if (containsWhitespaceOrControl(ref) || ref.startsWith("-")) {
            throw invalid(actionName, "ref must not start with '-' or contain whitespace or control characters");
        }
        if (playbook.contains("..") || playbook.startsWith("/") || playbook.startsWith("-")
                || playbook.contains("\\") || containsControl(playbook)) {
            throw invalid(actionName, "playbook must be a relative path inside the repository "
                    + "(no '..', no backslash, not starting with '/' or '-')");
        }
        if (timeoutMinutes != null
                && (timeoutMinutes < MIN_TIMEOUT_MINUTES || timeoutMinutes > MAX_TIMEOUT_MINUTES)) {
            throw invalid(actionName, "timeoutMinutes must be between " + MIN_TIMEOUT_MINUTES + " and "
                    + MAX_TIMEOUT_MINUTES);
        }
    }

    /**
     * Checks the image variants of an action ({@code images}, see
     * {@link org.eclipse.slm.resource_management.common.target_runtime.ImageSelector}).
     *
     * @throws InvalidActionDefinitionException if an entry has no image, an unknown requirement or an invalid one
     */
    public static void validateImages(String actionName,
                                      List<org.eclipse.slm.resource_management.common.target_runtime.ImageVariant> images) {
        try {
            org.eclipse.slm.resource_management.common.target_runtime.ImageSelector.validate(images);
        } catch (IllegalArgumentException e) {
            throw invalid(actionName, "images: " + e.getMessage());
        }
    }

    private static void requireText(String actionName, String field, String value, int maxLength) {
        if (value == null || value.isBlank()) {
            throw invalid(actionName, field + " must not be blank");
        }
        if (value.length() > maxLength) {
            throw invalid(actionName, field + " must not be longer than " + maxLength + " characters");
        }
    }

    private static boolean containsWhitespaceOrControl(String value) {
        return value.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c));
    }

    private static boolean containsControl(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }

    private static InvalidActionDefinitionException invalid(String actionName, String reason) {
        return new InvalidActionDefinitionException("Invalid " + actionName + ": " + reason);
    }
}
