package org.eclipse.slm.resource_management.common.execution_targets;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;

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
        // Lookups run with the caller's own JWT (access-controlled lookups); other auth types (e.g. API key) carry none.
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwtAuthenticationToken)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        try {
            return ResponseEntity.ok(this.resolver.resolve(request, this.lookupsFactory.create(jwtAuthenticationToken)));
        } catch (InvalidExecutionTargetsRequestException | ExecutionTargetNotFoundException
                 | ResourceWithoutAddressException e) {
            throw e;
        } catch (RuntimeException e) {
            // never log the exception or its message: Feign/Consul exceptions can carry the request headers
            // (Authorization) and response bodies
            LOG.error("Failed to resolve execution targets for resources {} ({}{})",
                    request == null || request.targets() == null ? List.of()
                            : request.targets().stream().filter(java.util.Objects::nonNull)
                            .map(ExecutionTargetResourceDTO::resourceId).toList(),
                    e.getClass().getSimpleName(), httpStatus(e));
            throw e;
        }
    }

    /** ", HTTP <status>" of the first Feign response exception (resource management or Vault client) in the cause chain, otherwise empty. */
    private static String httpStatus(Throwable e) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (var t = e; t != null && seen.add(t); t = t.getCause()) {
            if (t instanceof FeignResponseException feign) {
                return ", HTTP " + feign.getStatusCode();
            }
            // The Vault client library brings its own copy of FeignResponseException
            if (t instanceof org.eclipse.slm.vault.client.feign.FeignResponseException feign) {
                return ", HTTP " + feign.getStatusCode();
            }
        }
        return "";
    }
}
