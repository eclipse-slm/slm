package org.eclipse.slm.resource_management.common.execution_targets;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(ExecutionTargetsRestApiConfig.BASE_PATH)
@Tag(name = ExecutionTargetsRestApiConfig.TAG)
public class ExecutionTargetsRestController implements ExecutionTargetsRestApi {

    private static final Logger LOG = LoggerFactory.getLogger(ExecutionTargetsRestController.class);

    private final ExecutionTargetsLookupsFactory lookupsFactory;
    private final ExecutionTargetsResolver resolver;

    public ExecutionTargetsRestController(ExecutionTargetsLookupsFactory lookupsFactory,
                                          ExecutionTargetsResolver resolver) {
        this.lookupsFactory = lookupsFactory;
        this.resolver = resolver;
    }

    @Override
    public ResponseEntity<ExecutionTargetsDTO> resolveExecutionTargets(ExecutionTargetsRequestDTO request) {
        // Lookups run with the caller's own JWT (Consul ACLs); other auth types (e.g. API key) carry none.
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwtAuthenticationToken)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        var jwt = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        try {
            return ResponseEntity.ok(this.resolver.resolve(request, this.lookupsFactory.create(jwt)));
        } catch (InvalidExecutionTargetsRequestException | ExecutionTargetNotFoundException
                 | ResourceWithoutAddressException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.error("Failed to resolve execution targets for {}", request, e);
            throw e;
        }
    }
}
