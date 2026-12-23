package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanOutcome;
import org.eclipse.slm.resource_management.common.resources.ResourceAccessCheckRequest;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlan;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanRestApi;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.eclipse.slm.resource_management.service.client.ResourceChangePlanApiClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The plans of the resource management that need a change request, asked with the service account of the service
 * management. If it cannot be asked, the methods throw 503 without the cause: messages of client exceptions contain
 * the request with its token.
 */
@Component
class ResourceChangePlans {

    private static final int NOT_FOUND = 404;

    /** Type and id of a plan, from the {@code targetRef} of a change request. */
    record PlanRef(String type, String id) {

        static Optional<PlanRef> parse(String targetRef) {
            var separator = targetRef == null ? -1 : targetRef.indexOf(':');
            if (separator < 1 || separator == targetRef.length() - 1) {
                return Optional.empty();
            }
            return Optional.of(new PlanRef(targetRef.substring(0, separator), targetRef.substring(separator + 1)));
        }
    }

    private final ResourceManagementClientFactory resourceManagementClientFactory;
    private final Supplier<JwtAuthenticationToken> systemAuthentication;

    ResourceChangePlans(ResourceManagementClientFactory resourceManagementClientFactory,
                        @Qualifier("systemAuthenticationSupplier") Supplier<JwtAuthenticationToken> systemAuthentication) {
        this.resourceManagementClientFactory = resourceManagementClientFactory;
        this.systemAuthentication = systemAuthentication;
    }

    Optional<ResourceChangePlan> plan(PlanRef ref) {
        return this.ask(plans -> plans.getResourceChangePlan(ref.type(), ref.id()));
    }

    Optional<ResourceChangePlanStatus> status(PlanRef ref) {
        return this.ask(plans -> plans.getResourceChangePlanStatus(ref.type(), ref.id()));
    }

    /** @return false if the plan does not exist */
    boolean start(PlanRef ref, UUID changeRequestId) {
        return this.tell(plans -> plans.startResourceChangePlan(ref.type(), ref.id(),
                new ResourceChangePlanRestApi.Start(changeRequestId)));
    }

    /** @return false if the plan does not exist */
    boolean end(PlanRef ref, UUID changeRequestId, ResourceChangePlanOutcome outcome, String reason) {
        return this.tell(plans -> plans.endResourceChangePlan(ref.type(), ref.id(),
                new ResourceChangePlanRestApi.End(changeRequestId, outcome, reason)));
    }

    /** The resources the user may run jobs on. */
    Set<UUID> executableBy(String userId, Collection<UUID> resourceIds) {
        var result = new HashSet<UUID>();
        var ids = List.copyOf(new HashSet<>(resourceIds));
        try {
            var resources = this.resourceManagementClientFactory.createWithBearerTokenAuth(this.token()).resources();
            for (int i = 0; i < ids.size(); i += ResourceAccessCheckRequest.MAX_RESOURCE_IDS) {
                var chunk = new ArrayList<>(ids.subList(i,
                        Math.min(ids.size(), i + ResourceAccessCheckRequest.MAX_RESOURCE_IDS)));
                var executable = resources.checkResourceAccessOfUser(userId, new ResourceAccessCheckRequest(chunk))
                        .getBody();
                if (executable == null) {
                    throw new IllegalStateException("No answer");
                }
                result.addAll(executable);
            }
            return result;
        } catch (RuntimeException e) {
            throw unavailable(e);
        }
    }

    private <T> Optional<T> ask(Function<ResourceChangePlanApiClient, ResponseEntity<T>> request) {
        try {
            var body = request.apply(this.client()).getBody();
            if (body == null) {
                throw new IllegalStateException("No answer");
            }
            return Optional.of(body);
        } catch (FeignResponseException e) {
            if (e.getStatusCode() == NOT_FOUND) {
                return Optional.empty();
            }
            throw unavailable(e);
        } catch (RuntimeException e) {
            throw unavailable(e);
        }
    }

    private boolean tell(Function<ResourceChangePlanApiClient, ResponseEntity<Void>> request) {
        try {
            request.apply(this.client());
            return true;
        } catch (FeignResponseException e) {
            if (e.getStatusCode() == NOT_FOUND) {
                return false;
            }
            if (e.getStatusCode() == HttpStatus.CONFLICT.value()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "The resource management refused: the planned change is not open any more");
            }
            throw unavailable(e);
        } catch (RuntimeException e) {
            throw unavailable(e);
        }
    }

    private ResourceChangePlanApiClient client() {
        return this.resourceManagementClientFactory.createWithBearerTokenAuth(this.token()).changePlans();
    }

    private String token() {
        return this.systemAuthentication.get().getToken().getTokenValue();
    }

    private static ResponseStatusException unavailable(RuntimeException cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "The resource management could not be asked about the planned change ("
                        + cause.getClass().getSimpleName() + ")");
    }
}
