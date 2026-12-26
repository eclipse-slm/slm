package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.withSettings;

class ServiceInstanceOrdersAccessTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void ordersOfAnInstanceWithoutAccessAreNotFound() throws Exception {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString())
                .claim("groups", List.of("/users/other")).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.NO_AUTHORITIES));
        var constructor = ServiceInstancesHandler.class.getConstructors()[0];
        var dependencies = Arrays.stream(constructor.getParameterTypes())
                .map(type -> (Object) mock(type, withSettings().defaultAnswer(call ->
                        call.getMethod().getReturnType() == Optional.class ? Optional.empty() : null)))
                .toArray();
        var controller = new ServiceInstancesRestController((ServiceInstancesHandler) constructor.newInstance(dependencies), null, null);

        assertThrows(ServiceInstanceNotFoundException.class, () -> controller.getOrdersOfServiceInstance(UUID.randomUUID()));

        for (var dependency : dependencies) {
            if (dependency.getClass().getSimpleName().contains("ServiceOrderJpaRepository")) {
                verifyNoInteractions(dependency);
            }
        }
    }
}
