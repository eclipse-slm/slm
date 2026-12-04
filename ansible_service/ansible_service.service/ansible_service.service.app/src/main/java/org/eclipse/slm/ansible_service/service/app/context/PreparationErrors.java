package org.eclipse.slm.ansible_service.service.app.context;

import feign.FeignException;
import feign.RetryableException;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;

import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.OptionalInt;
import java.util.function.Predicate;

/**
 * Classifies failures of resource management and Vault calls and describes them without leaking secrets:
 * only the HTTP status and exception class names are used, never exception messages (which contain request
 * headers or Vault tokens).
 *
 * <p>Vault: the common Vault client wraps HTTP errors in {@code VaultRuntimeException} /
 * {@code VaultPermissionDeniedException} with the {@code FeignResponseException} of the Vault client (carrying the status) as cause,
 * and connection failures surface as {@link RetryableException} (cause {@link IOException}); both are detected by
 * walking the cause chain.
 */
final class PreparationErrors {

    static final String AUTHORIZATION_FAILED_MESSAGE =
            "Authorization for the job was rejected by a dependency (resource management or vault)";

    private PreparationErrors() {
    }

    /** First HTTP status found in the cause chain. */
    static OptionalInt httpStatus(Throwable error) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (var t = error; t != null && seen.add(t); t = t.getCause()) {
            if (t instanceof FeignResponseException feign) {
                return OptionalInt.of(feign.getStatusCode());
            }
            // The Vault client library brings its own copy of FeignResponseException
            if (t instanceof org.eclipse.slm.vault.client.feign.FeignResponseException feign) {
                return OptionalInt.of(feign.getStatusCode());
            }
            if (t instanceof FeignException feign && !(t instanceof RetryableException) && feign.status() > 0) {
                return OptionalInt.of(feign.status());
            }
        }
        return OptionalInt.empty();
    }

    /** Connection refused, timeouts, unknown host and other I/O problems anywhere in the cause chain. */
    static boolean isConnectionFailure(Throwable error) {
        return anyInChain(error, t -> t instanceof RetryableException || t instanceof IOException
                || t instanceof java.io.UncheckedIOException);
    }

    static AnsibleJobErrorCode classifyTargetsLookup(Throwable error) {
        var status = httpStatus(error);
        if (status.isPresent()) {
            return switch (status.getAsInt()) {
                case 404 -> AnsibleJobErrorCode.RESOURCE_NOT_FOUND;
                case 400, 422 -> AnsibleJobErrorCode.INVALID_REQUEST;
                case 401, 403 -> AnsibleJobErrorCode.AUTHORIZATION_FAILED;
                default -> AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE;
            };
        }
        // Connection failures, "no service instance" (IllegalStateException) and anything unexpected.
        return AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE;
    }

    /**
     * Vault 5xx (e.g. sealed, standby) and connection failures are DEPENDENCY_UNAVAILABLE; everything else
     * (403 permission denied, 404/not found, 400 invalid JWT on login, unparsable credential) is SECRET_ACCESS_DENIED.
     */
    static AnsibleJobErrorCode classifySecretAccess(Throwable error) {
        var status = httpStatus(error);
        if (status.isPresent() && status.getAsInt() >= 500) {
            return AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE;
        }
        if (status.isEmpty() && isConnectionFailure(error)) {
            return AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE;
        }
        return AnsibleJobErrorCode.SECRET_ACCESS_DENIED;
    }

    /** Safe description, e.g. "VaultRuntimeException, HTTP 503". Never includes exception messages. */
    static String describe(Throwable error) {
        var status = httpStatus(error);
        var name = error.getClass().getSimpleName();
        if (name.isEmpty()) {
            name = error.getClass().getSuperclass().getSimpleName();
        }
        return status.isPresent() ? name + ", HTTP " + status.getAsInt() : name;
    }

    private static boolean anyInChain(Throwable error, Predicate<Throwable> predicate) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (var t = error; t != null && seen.add(t); t = t.getCause()) {
            if (predicate.test(t)) {
                return true;
            }
        }
        return false;
    }
}
