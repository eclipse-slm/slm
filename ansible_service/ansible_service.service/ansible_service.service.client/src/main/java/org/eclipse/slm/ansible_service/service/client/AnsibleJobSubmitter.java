package org.eclipse.slm.ansible_service.service.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import feign.RetryableException;
import feign.codec.EncodeException;
import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobCreateRequest;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Creates jobs in the ansible_service for SLM services: the user's token as {@code Authorization} and the calling
 * service's own service-account token of the same issuer (bean {@code serviceAccountTokenSuppliers}) as X-Slm-Service-Authorization.
 *
 * <p>Every failure is reported as {@link AnsibleJobRejectedException} without cause and with a fixed message, so no
 * token, request header or response body ends up in exceptions or logs.
 *
 * <p>A job is submitted exactly once: the client never retries {@code POST /jobs} (see {@link AnsibleServiceClient})
 * and callers must not either. If {@link AnsibleJobRejectedException#isOutcomeUnknown()} is {@code true}, the job
 * may exist although the call failed.
 */
@Component
public class AnsibleJobSubmitter {

    private static final Logger LOG = LoggerFactory.getLogger(AnsibleJobSubmitter.class);
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String ERROR_CODE_PROPERTY = "errorCode";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final AnsibleServiceClientFactory clientFactory;
    /** Service-account token supplier for the issuer (tenant) of the user token. */
    private final Function<String, Supplier<String>> serviceAccountTokenSupplierForIssuer;

    /**
     * @param serviceAccountTokenSuppliers service-account token supplier per issuer (bean
     *                                     {@code serviceAccountTokenSuppliers}): the service token sent with a job is
     *                                     the one of the issuer of the user token, so user and service token always
     *                                     belong to the same tenant. Must fail with an
     *                                     {@link IllegalStateException} for an unknown issuer (no fallback).
     */
    @Autowired
    public AnsibleJobSubmitter(AnsibleServiceClientFactory clientFactory,
                               @Qualifier("serviceAccountTokenSuppliers")
                               Function<String, Supplier<String>> serviceAccountTokenSuppliers) {
        this.clientFactory = clientFactory;
        this.serviceAccountTokenSupplierForIssuer = serviceAccountTokenSuppliers;
    }

    /** A single service-account token supplier for all issuers (single tenant, tests). */
    public AnsibleJobSubmitter(AnsibleServiceClientFactory clientFactory, Supplier<String> serviceAccountTokenSupplier) {
        this(clientFactory, issuer -> serviceAccountTokenSupplier);
    }

    /**
     * Creates and starts a job.
     *
     * @param userBearerToken raw access token of the user (a leading "Bearer " is tolerated)
     * @param vars            playbook variables; {@code null} is sent as empty map
     * @param secretVars      secret playbook variables; {@code null} is sent as empty map
     * @return the created job (status PENDING)
     * @throws AnsibleJobRejectedException if the service rejected the job or could not be reached. If
     *                                     {@link AnsibleJobRejectedException#isOutcomeUnknown()} is {@code true}
     *                                     (read timeout or I/O error after sending, undecodable 2xx response),
     *                                     callers must treat the job as <b>possibly existing</b>: never re-submit it
     *                                     automatically, reconcile via its correlation (e.g. list the jobs of the
     *                                     resource) or wait for its job events instead.
     */
    public AnsibleJobDTO submit(String userBearerToken, AnsibleActionDTO action, UUID resourceId, String serviceName,
                                Map<String, Object> vars, Map<String, String> secretVars, JobCorrelation correlation) {
        return submit(userBearerToken, action, resourceId, serviceName, vars, secretVars, correlation, null);
    }

    /**
     * Like {@link #submit(String, AnsibleActionDTO, UUID, String, Map, Map, JobCorrelation)} with a secret output
     * channel: secrets the playbook returns under the {@code set_stats} key {@code slm_secret_outputs} are written
     * to the Vault location {@code secretOutputPath} ({@code <engine>/<path>}) by the ansible_service and never
     * appear in the job's {@code artifactData}.
     *
     * @param resourceId       the single target resource; {@code null} for a job on localhost only
     * @param secretOutputPath Vault location for the playbook's secret outputs; {@code null} for none
     */
    public AnsibleJobDTO submit(String userBearerToken, AnsibleActionDTO action, UUID resourceId, String serviceName,
                                Map<String, Object> vars, Map<String, String> secretVars, JobCorrelation correlation,
                                String secretOutputPath) {
        return submitToTargets(userBearerToken, action, resourceId == null ? null : List.of(new AnsibleJobTargetDTO(resourceId, null)),
                serviceName, vars, secretVars, correlation, secretOutputPath);
    }

    /**
     * Like {@link #submit(String, AnsibleActionDTO, UUID, String, Map, Map, JobCorrelation, String)} for a job that
     * targets several resources (e.g. cluster members): the job is linked to all of them and the inventory contains
     * their hosts, each in the extra groups given with its target, see {@link AnsibleJobCreateRequest}.
     *
     * @param targets target resources with optional extra inventory groups; {@code null} or empty for none
     */
    public AnsibleJobDTO submitToTargets(String userBearerToken, AnsibleActionDTO action, List<AnsibleJobTargetDTO> targets,
                                String serviceName, Map<String, Object> vars, Map<String, String> secretVars,
                                JobCorrelation correlation, String secretOutputPath) {
        var token = rawToken(userBearerToken);
        var request = new AnsibleJobCreateRequest(action, targets == null || targets.isEmpty() ? null : targets, serviceName,
                vars == null ? Map.of() : vars, secretVars == null ? Map.of() : secretVars, correlation,
                secretOutputPath == null || secretOutputPath.isBlank() ? null : secretOutputPath);
        try {
            var serviceTokenSupplier = this.serviceAccountTokenSupplierForIssuer.apply(issuerOf(token));
            var client = this.clientFactory.create(token, serviceTokenSupplier);
            var response = client.jobs().createJob(null, request);
            if (response == null || response.getBody() == null) {
                // accepted, but the created job is unknown
                throw rejected(response == null ? 500 : response.getStatusCode().value(),
                        AnsibleJobErrorCode.INTERNAL_ERROR, true);
            }
            return response.getBody();
        } catch (FeignResponseException e) {
            throw rejected(e.getStatusCode(), errorCode(e.getStatusCode(), e.getBody()), false);
        } catch (RetryableException e) {
            // I/O error (connection refused, timeout, ...); never retried (POST /jobs is not idempotent)
            throw rejected(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, !isBeforeSending(e));
        } catch (EncodeException e) {
            // request could not be serialized: nothing was sent
            throw rejected(500, AnsibleJobErrorCode.INTERNAL_ERROR, false);
        } catch (FeignException e) {
            // e.g. undecodable response: a 2xx means the job was probably created
            var status = e.status() > 0 ? e.status() : 500;
            var unknown = e.status() <= 0 || (e.status() >= 200 && e.status() < 300);
            throw rejected(status, AnsibleJobErrorCode.INTERNAL_ERROR, unknown);
        } catch (IllegalStateException e) {
            // no ansible-service instance registered, or no service-account token available: nothing was sent
            throw rejected(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, false);
        }
    }

    /**
     * Whether an I/O error happened before the request was sent: connection refused, unknown host, no route or a
     * connect timeout. Read timeouts and connections closed after sending are not.
     */
    static boolean isBeforeSending(RetryableException e) {
        if (e.status() > 0) {
            return false; // a response was received
        }
        for (Throwable t = e.getCause(); t != null && t != t.getCause(); t = t.getCause()) {
            if (t instanceof ConnectException || t instanceof UnknownHostException
                    || t instanceof NoRouteToHostException) {
                return true;
            }
            if (t instanceof SocketTimeoutException) {
                var message = t.getMessage();
                return message != null && message.toLowerCase(Locale.ROOT).contains("connect");
            }
        }
        return false;
    }

    /**
     * The (unverified) {@code iss} claim of a JWT, or {@code null} if the token is not a JWT. Only used to select the
     * service account of the same tenant; the ansible_service verifies the token and its binding to the service token.
     */
    static String issuerOf(String token) {
        try {
            var parts = token.split("\\.");
            if (parts.length < 2) {
                return null;
            }
            var payload = OBJECT_MAPPER.readTree(java.util.Base64.getUrlDecoder().decode(parts[1]));
            var iss = payload == null ? null : payload.get("iss");
            return iss != null && iss.isTextual() ? iss.asText() : null;
        } catch (Exception e) {
            return null;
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

    private static AnsibleJobRejectedException rejected(int status, AnsibleJobErrorCode errorCode,
                                                        boolean outcomeUnknown) {
        var e = new AnsibleJobRejectedException(status, errorCode, outcomeUnknown);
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
