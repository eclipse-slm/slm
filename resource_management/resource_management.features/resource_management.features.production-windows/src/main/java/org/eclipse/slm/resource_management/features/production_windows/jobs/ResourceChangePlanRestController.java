package org.eclipse.slm.resource_management.features.production_windows.jobs;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlan;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanProvider;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanRestApi;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** The plans of all {@link ResourceChangePlanProvider}s, only for service accounts of the SLM (not for admins). */
@RestController
@RequestMapping("/resources")
@Tag(name = ResourceChangePlanRestApi.TAG)
public class ResourceChangePlanRestController implements ResourceChangePlanRestApi {

    private final List<ResourceChangePlanProvider> providers;

    public ResourceChangePlanRestController(List<ResourceChangePlanProvider> providers) {
        this.providers = providers;
    }

    @Override
    @AuthorizedAsSlmUser
    public ResponseEntity<ResourceChangePlan> getResourceChangePlan(String type, String id) {
        return ResponseEntity.ok(this.provider(type, id).plan(id).orElseThrow(() -> notFound(type, id)));
    }

    @Override
    @AuthorizedAsSlmUser
    public ResponseEntity<ResourceChangePlanStatus> getResourceChangePlanStatus(String type, String id) {
        return ResponseEntity.ok(this.provider(type, id).status(id));
    }

    @Override
    @AuthorizedAsSlmUser
    public ResponseEntity<Void> startResourceChangePlan(String type, String id, Start start) {
        var provider = this.provider(type, id);
        if (start.changeRequestId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "changeRequestId is missing");
        }
        provider.start(id, start.changeRequestId());
        return ResponseEntity.noContent().build();
    }

    @Override
    @AuthorizedAsSlmUser
    public ResponseEntity<Void> endResourceChangePlan(String type, String id, End end) {
        var provider = this.provider(type, id);
        if (end.changeRequestId() == null || end.outcome() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "changeRequestId or outcome is missing");
        }
        provider.end(id, end.changeRequestId(), end.outcome(), end.reason());
        return ResponseEntity.noContent().build();
    }

    private ResourceChangePlanProvider provider(String type, String id) {
        var caller = UserContext.fromJwt(
                (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication());
        if (!caller.isSystem()) {
            throw new AccessDeniedException("Change plans are only for the services of the SLM");
        }
        return this.providers.stream().filter(provider -> provider.type().equals(type)).findFirst()
                .orElseThrow(() -> notFound(type, id));
    }

    private static ResponseStatusException notFound(String type, String id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Change plan '"
                + ResourceChangePlan.targetRefOf(type, id) + "' not found");
    }
}
