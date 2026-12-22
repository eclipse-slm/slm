package org.eclipse.slm.resource_management.common.target_runtime;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * An action cannot run on its targets: a target is not profiled yet or no image variant of the action fits (HTTP 409,
 * see {@link ImageSelection}).
 */
@ResponseStatus(value = HttpStatus.CONFLICT)
public class TargetRuntimeMismatchException extends RuntimeException {

    private final ImageSelection selection;

    public TargetRuntimeMismatchException(String subject, ImageSelection selection) {
        super(subject + ": " + selection.message());
        this.selection = selection;
    }

    public ImageSelection getSelection() {
        return selection;
    }
}
