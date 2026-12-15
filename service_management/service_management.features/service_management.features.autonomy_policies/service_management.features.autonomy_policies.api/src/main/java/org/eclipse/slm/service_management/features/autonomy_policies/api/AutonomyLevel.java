package org.eclipse.slm.service_management.features.autonomy_policies.api;

/**
 * Autonomy level of the targets covered by an autonomy policy. Can be switched at runtime; lowering it to
 * {@link #PROPOSE_ONLY} is the kill switch.
 */
public enum AutonomyLevel {

    /** Agents may only propose changes, every change request needs a human approval. */
    PROPOSE_ONLY(0),

    /** Change requests within the envelope of the policy are approved automatically. */
    ENVELOPE(1),

    /** Like {@link #ENVELOPE}, but with the extended envelope of the policy (if it defines one). */
    EXTENDED_ENVELOPE(2);

    private final int value;

    AutonomyLevel(int value) {
        this.value = value;
    }

    public int getValue() {
        return value;
    }

    public static AutonomyLevel ofValue(int value) {
        for (var level : values()) {
            if (level.value == value) {
                return level;
            }
        }
        throw new IllegalArgumentException("Unknown autonomy level: " + value);
    }
}
