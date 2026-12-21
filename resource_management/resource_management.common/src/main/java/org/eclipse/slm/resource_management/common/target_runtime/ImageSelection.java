package org.eclipse.slm.resource_management.common.target_runtime;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Result of {@link ImageSelector#select}: the runner image for an action on one or more targets, or why there is none.
 *
 * @param status  outcome
 * @param image   the image to use; for {@link Status#UNCONSTRAINED} the action's own image (may be null: default image
 *                of the ansible_service); null for {@link Status#NOT_PROFILED} and {@link Status#INCOMPATIBLE}
 * @param message reason for the user if no image was selected, null otherwise
 */
public record ImageSelection(Status status, String image, String message) {

    @Schema(name = "ImageSelectionStatus")
    public enum Status {
        /** The action has no image variants: its own image is used, whatever the target offers. */
        UNCONSTRAINED,
        /** An image variant fits all targets. */
        SELECTED,
        /** At least one target has no target runtime yet: the probe has to run first. */
        NOT_PROFILED,
        /** The targets are profiled, but no image variant fits all of them. */
        INCOMPATIBLE
    }

    /** True if the action can run (an image was selected or none was needed). */
    public boolean isRunnable() {
        return status == Status.UNCONSTRAINED || status == Status.SELECTED;
    }

    static ImageSelection unconstrained(String image) {
        return new ImageSelection(Status.UNCONSTRAINED, image, null);
    }

    static ImageSelection selected(String image) {
        return new ImageSelection(Status.SELECTED, image, null);
    }

    static ImageSelection notProfiled(String message) {
        return new ImageSelection(Status.NOT_PROFILED, null, message);
    }

    static ImageSelection incompatible(String message) {
        return new ImageSelection(Status.INCOMPATIBLE, null, message);
    }
}
