package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionResult;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ResolvedTarget;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Local changes of devices ({@link ChangeRequestAction#LOCAL_CHANGE}): the SLM does not carry them out, the device does.
 * An approved change request stays EXECUTING until the device reports the result ({@link DeviceChangeRequestRecorder})
 * or the execution timeout fails it.
 */
@Component
class LocalChangeActionHandler implements ChangeRequestActionHandler {

    @Override
    public boolean supports(ChangeRequestAction action) {
        return action == ChangeRequestAction.LOCAL_CHANGE;
    }

    /** Only the SLM records these change requests, from the audit events of a device. */
    @Override
    public ResolvedTarget resolve(ChangeRequestCreateRequest request, Authentication requester) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "LOCAL_CHANGE cannot be requested, it is recorded from the audit events of a device");
    }

    @Override
    public String contentHash(ChangeRequest changeRequest) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            add(digest, String.valueOf(changeRequest.id()));
            add(digest, String.valueOf(changeRequest.targetServiceInstanceId()));
            changeRequest.changes().stream().sorted(Comparator.comparing(c -> String.valueOf(c.key())))
                    .forEach(change -> {
                        add(digest, change.key());
                        add(digest, change.newValue());
                    });
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** With its length, so that no two different contents give the same input; null differs from an empty text. */
    private static void add(MessageDigest digest, String text) {
        var bytes = text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8);
        digest.update(((text == null ? -1 : bytes.length) + ":").getBytes(StandardCharsets.UTF_8));
        digest.update(bytes);
    }

    @Override
    public ExecutionResult execute(ChangeRequest changeRequest, Authentication executor) {
        return new ExecutionResult(changeRequest.targetServiceInstanceId(), null, true);
    }

    /** The device has not reported yet: the execution timeout of the change requests applies. */
    @Override
    public Optional<ExecutionStatus> executionStatus(ChangeRequest changeRequest, Authentication executor) {
        return Optional.of(ExecutionStatus.running(null));
    }
}
