package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyInvalidException;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.AllowedChange.KEY_FIRMWARE;

/** Semantic checks of a policy spec beyond the JSON schema. */
public final class PolicySpecValidator {

    private PolicySpecValidator() {
    }

    public static void validate(AutonomyPolicySpec spec) {
        var errors = new ArrayList<String>();
        if (spec == null) {
            throw new AutonomyPolicyInvalidException("Policy spec is missing");
        }
        if (spec.name() == null || spec.name().isBlank()) {
            errors.add("name is required");
        }
        if (spec.scope() == null || spec.scope().listsNothing()) {
            errors.add("scope must contain at least one resource, service instance or service offering");
        }
        if (spec.envelope() == null) {
            errors.add("envelope is required");
        } else {
            validateEnvelope("envelope", spec.envelope(), errors);
            validateFirmware(spec, errors);
        }
        if (spec.review() != null && spec.review().window() != null) {
            validateDuration("review.window", spec.review().window(), errors);
        }
        if (!errors.isEmpty()) {
            throw new AutonomyPolicyInvalidException("Invalid autonomy policy: " + String.join("; ", errors));
        }
    }

    /** Actions of a change request a policy may approve. */
    static final java.util.Set<String> ALLOWED_ACTIONS = java.util.Set.of("DEPLOY", "UPDATE", "UNDEPLOY", "ROLLOUT",
            AutonomyPolicySpec.ACTION_FIRMWARE_UPDATE);

    /** Firmware is approved only for listed devices and only up to a stated version jump. */
    private static void validateFirmware(AutonomyPolicySpec spec, List<String> errors) {
        if (!spec.envelope().effectiveAllowedActions().contains(AutonomyPolicySpec.ACTION_FIRMWARE_UPDATE)) {
            return;
        }
        if (spec.scope() == null || spec.scope().resourceIds().isEmpty()) {
            errors.add("scope.resourceIds must list the devices for the action "
                    + AutonomyPolicySpec.ACTION_FIRMWARE_UPDATE);
        }
        if (spec.envelope().allowedChanges().stream().noneMatch(a -> KEY_FIRMWARE.equals(a.key()))) {
            errors.add("envelope.allowedChanges needs the key '" + KEY_FIRMWARE + "' with maxVersionJump for the action "
                    + AutonomyPolicySpec.ACTION_FIRMWARE_UPDATE);
        }
    }

    private static void validateEnvelope(String path, AutonomyPolicySpec.Envelope envelope, List<String> errors) {
        if (envelope.maxRiskClass() == null || envelope.maxRiskClass() < 0) {
            errors.add(path + ".maxRiskClass must be >= 0");
        }
        if (envelope.allowedActions() != null) {
            for (var action : envelope.allowedActions()) {
                if (action == null || !ALLOWED_ACTIONS.contains(action)) {
                    errors.add(path + ".allowedActions: '" + action + "' is not one of " + ALLOWED_ACTIONS
                            + " (rollbacks follow their own rule and are never approved by a policy)");
                }
            }
        }
        var keys = new HashSet<String>();
        for (var allowed : envelope.allowedChanges()) {
            if (allowed.key() == null || allowed.key().isBlank()) {
                errors.add(path + ".allowedChanges: key is required");
                continue;
            }
            if (!keys.add(allowed.key())) {
                errors.add(path + ".allowedChanges: duplicate key '" + allowed.key() + "'");
            }
            if (allowed.min() != null && allowed.max() != null && allowed.min() > allowed.max()) {
                errors.add(path + ".allowedChanges['" + allowed.key() + "']: min > max");
            }
            if (KEY_FIRMWARE.equals(allowed.key())) {
                if (allowed.maxVersionJump() == null) {
                    errors.add(path + ".allowedChanges['" + KEY_FIRMWARE + "']: maxVersionJump is required");
                }
                if (allowed.min() != null || allowed.max() != null || allowed.maxStep() != null) {
                    errors.add(path + ".allowedChanges['" + KEY_FIRMWARE + "']: min, max and maxStep do not apply to"
                            + " versions");
                }
                continue;
            }
            if (allowed.maxVersionJump() != null) {
                errors.add(path + ".allowedChanges['" + allowed.key() + "']: maxVersionJump applies only to the key '"
                        + KEY_FIRMWARE + "'");
            }
            if (allowed.min() == null && allowed.max() == null && allowed.maxStep() == null
                    && (allowed.allowedValues() == null || allowed.allowedValues().isEmpty())) {
                errors.add(path + ".allowedChanges['" + allowed.key() + "']: needs min, max, maxStep or allowedValues"
                        + " (a key without restriction would allow any value)");
            }
            if (allowed.maxStep() != null && allowed.maxStep() < 0) {
                errors.add(path + ".allowedChanges['" + allowed.key() + "']: maxStep < 0");
            }
        }
        if (envelope.maxTargets() != null && envelope.maxTargets() < 1) {
            errors.add(path + ".maxTargets must be >= 1");
        }
        if (envelope.rateLimit() != null) {
            if (envelope.rateLimit().maxChanges() < 0) {
                errors.add(path + ".rateLimit.maxChanges must be >= 0");
            }
            validateDuration(path + ".rateLimit.window", envelope.rateLimit().window(), errors);
        }
        for (var evidence : envelope.requiredEvidence()) {
            if (evidence.type() == null || evidence.type().isBlank() || evidence.status() == null || evidence.status().isBlank()) {
                errors.add(path + ".requiredEvidence: type and status are required");
            }
        }
    }

    private static void validateDuration(String path, String value, List<String> errors) {
        try {
            if (value == null || Duration.parse(value).isNegative() || Duration.parse(value).isZero()) {
                errors.add(path + " must be a positive ISO-8601 duration");
            }
        } catch (DateTimeParseException e) {
            errors.add(path + " must be a positive ISO-8601 duration (e.g. PT8H), got '" + value + "'");
        }
    }
}
