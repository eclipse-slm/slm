package org.eclipse.slm.ansible_service.service.app.launcher;

import com.github.dockerjava.api.exception.DockerException;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.exception.UnauthorizedException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.concurrent.TimeoutException;

/**
 * Derives a short, human readable reason from a failed image pull. Docker and registry messages are only inspected for
 * keywords and never passed on (they can contain registry responses, URLs or credentials).
 */
public final class PullErrors {

    private PullErrors() {
    }

    /** @return a fixed reason such as "Registry denied access", or {@code null} if the failure is not recognised */
    public static String reason(Throwable error) {
        for (var t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            var reason = reasonOf(t);
            if (reason != null) {
                return reason;
            }
        }
        return null;
    }

    /** @return the reason, or {@code Pull failed (<ExceptionSimpleName>)} if the failure is not recognised */
    public static String describe(Throwable error) {
        var reason = reason(error);
        return reason != null ? reason : "Pull failed (" + error.getClass().getSimpleName() + ")";
    }

    private static String reasonOf(Throwable t) {
        if (t instanceof NotFoundException) {
            return "Image not found in registry";
        }
        if (t instanceof UnauthorizedException) {
            return "Registry denied access (authentication required)";
        }
        if (t instanceof TimeoutException || t instanceof SocketTimeoutException) {
            return "Timed out";
        }
        if (t instanceof UnknownHostException || t instanceof ConnectException) {
            return "Registry unreachable";
        }
        if (t instanceof DockerException de && (de.getHttpStatus() == 401 || de.getHttpStatus() == 403)) {
            return "Registry denied access (authentication required)";
        }
        var message = t.getMessage() == null ? "" : t.getMessage().toLowerCase(Locale.ROOT);
        if (message.contains("denied") || message.contains("unauthorized") || message.contains("authentication required")
                || message.contains("no basic auth credentials")) {
            return "Registry denied access (authentication required)";
        }
        if (message.contains("not found") || message.contains("manifest unknown") || message.contains("no such image")
                || message.contains("repository does not exist")) {
            return "Image not found in registry";
        }
        if (message.contains("no such host") || message.contains("connection refused")
                || message.contains("unreachable") || message.contains("dial tcp")
                || message.contains("server misbehaving")) {
            return "Registry unreachable";
        }
        if (message.contains("timed out") || message.contains("timeout") || message.contains("deadline exceeded")) {
            return "Timed out";
        }
        return null;
    }
}
