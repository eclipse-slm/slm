package org.eclipse.slm.ansible_service.service.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import feign.RetryableException;
import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobCreateRequest;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Creates jobs in the ansible_service for SLM services: the user's token as {@code Authorization} and the calling
 * service's own service-account token (bean {@code serviceAccountTokenSupplier}) as X-Slm-Service-Authorization.
 *
 * <p>Every failure is reported as {@link AnsibleJobRejectedException} without cause and with a fixed message, so no
 * token, request header or response body ends up in exceptions or logs.
 */
@Component
public class AnsibleJobSubmitter {

    private static final Logger LOG = LoggerFactory.getLogger(AnsibleJobSubmitter.class);
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String ERROR_CODE_PROPERTY = "errorCode";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final AnsibleServiceClientFactory clientFactory;
    private final Supplier<String> serviceAccountTokenSupplier;

    public AnsibleJobSubmitter(AnsibleServiceClientFactory clientFactory,
                               @Qualifier("serviceAccountTokenSupplier") Supplier<String> serviceAccountTokenSupplier) {
        this.clientFactory = clientFactory;
        this.serviceAccountTokenSupplier = serviceAccountTokenSupplier;
    }

    /**
     * Creates and starts a job.
     *
     * @param userBearerToken raw access token of the user (a leading "Bearer " is tolerated)
     * @param vars            playbook variables; {@code null} is sent as empty map
     * @param secretVars      secret playbook variables; {@code null} is sent as empty map
     * @return the created job (status PENDING)
     * @throws AnsibleJobRejectedException if the service rejected the job or could not be reached
     */
    public AnsibleJobDTO submit(String userBearerToken, AnsibleActionDTO action, UUID resourceId, String serviceName,
                                Map<String, Object> vars, Map<String, String> secretVars, JobCorrelation correlation) {
        var token = rawToken(userBearerToken);
        var request = new AnsibleJobCreateRequest(action, resourceId, serviceName,
                vars == null ? Map.of() : vars, secretVars == null ? Map.of() : secretVars, correlation);
        try {
            var client = this.clientFactory.create(token, this.serviceAccountTokenSupplier);
            var response = client.jobs().createJob(null, request);
            if (response == null || response.getBody() == null) {
                throw rejected(response == null ? 500 : response.getStatusCode().value(), AnsibleJobErrorCode.INTERNAL_ERROR);
            }
            return response.getBody();
        } catch (FeignResponseException e) {
            throw rejected(e.getStatusCode(), errorCode(e.getStatusCode(), e.getBody()));
        } catch (RetryableException e) {
            // I/O error (connection refused, timeout, ...)
            throw rejected(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        } catch (FeignException e) {
            // e.g. undecodable response
            var status = e.status() > 0 ? e.status() : 500;
            throw rejected(status, AnsibleJobErrorCode.INTERNAL_ERROR);
        } catch (IllegalStateException e) {
            // no ansible-service instance registered, or no service-account token available
            throw rejected(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        }
    }

    private static String rawToken(String userBearerToken) {
        if (userBearerToken == null || userBearerToken.isBlank()) {
            throw new IllegalArgumentException("User token is required to submit an ansible job");
        }
        var token = userBearerToken.trim();
        if (token.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            token = token.substring(BEARER_PREFIX.length()).trim();
        }
        return token;
    }

    private static AnsibleJobRejectedException rejected(int status, AnsibleJobErrorCode errorCode) {
        var e = new AnsibleJobRejectedException(status, errorCode);
        LOG.warn(e.getMessage());
        return e;
    }

    /** Error code from the problem detail body ({@code errorCode} property), else derived from the status. */
    static AnsibleJobErrorCode errorCode(int status, String body) {
        var fromBody = errorCodeFromBody(body);
        return fromBody != null ? fromBody : errorCodeFromStatus(status);
    }

    private static AnsibleJobErrorCode errorCodeFromBody(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            var node = OBJECT_MAPPER.readTree(body);
            var code = node == null ? null : node.get(ERROR_CODE_PROPERTY);
            if (code == null || !code.isTextual()) {
                return null;
            }
            return AnsibleJobErrorCode.valueOf(code.asText());
        } catch (Exception e) {
            // not JSON / unknown code: fall back to the status (exception deliberately not logged: may echo the body)
            return null;
        }
    }

    private static AnsibleJobErrorCode errorCodeFromStatus(int status) {
        return switch (status) {
            case 400 -> AnsibleJobErrorCode.INVALID_REQUEST;
            case 401, 403 -> AnsibleJobErrorCode.AUTHORIZATION_FAILED;
            case 404 -> AnsibleJobErrorCode.RESOURCE_NOT_FOUND;
            case 500 -> AnsibleJobErrorCode.INTERNAL_ERROR;
            case 502, 503, 504 -> AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE;
            default -> null;
        };
    }
}
