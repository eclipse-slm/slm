package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class GatedCapabilityJobHandlerTest {

    private final CapabilityJobService service = mock(CapabilityJobService.class);
    private final UUID resourceId = UUID.randomUUID();
    private final UUID capabilityId = UUID.randomUUID();

    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    /** Only the payload is read: neither windows nor the database are needed. */
    private final ResourceJobGate gate = new ResourceJobGate(null, null, json, null, null, null);
    private final DelayedJobToken token = DelayedJobToken.of(new JwtAuthenticationToken(Jwt.withTokenValue("sa")
            .header("alg", "none").subject("resource-management").build(), List.of(), "sa"), "user-1");

    private GatedResourceJob job(ResourceJobKind kind, Object request, UUID... resourceIds) {
        var job = new GatedResourceJob(UUID.randomUUID());
        job.setKind(kind);
        job.setResourceIds(List.of(resourceIds));
        job.setPayload(json.writeValueAsString(request));
        return job;
    }

    @Test
    void startsTheStoredRequests() throws Exception {
        var handler = new GatedCapabilityJobHandler(service, gate);

        handler.start(job(ResourceJobKind.CAPABILITY_INSTALL, new GatedCapabilityJobHandler.Request(capabilityId, true,
                "/users/user-1", Map.of("port", "1")), resourceId), token);
        handler.start(job(ResourceJobKind.CAPABILITY_UNINSTALL,
                GatedCapabilityJobHandler.Request.uninstall(capabilityId), resourceId), token);

        verify(service).initCapabilityJob(token, resourceId, capabilityId, false, Map.of("port", "1"), true,
                "/users/user-1");
        verify(service).uninstallCapability(token, resourceId, capabilityId);
    }
}
