package org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.security.access.AccessDeniedException;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ServiceVendorDevelopersAccessTest {
    static ServiceVendorRepository repository = mock(ServiceVendorRepository.class);

    @Configuration @EnableMethodSecurity(proxyTargetClass = true)
    static class Config {
        @Bean ServiceVendorsRestController controller() { return new ServiceVendorsRestController(repository); }
    }

    @Test void onlyAdminsManageDevelopers() throws Exception {
        try (var ctx = new AnnotationConfigApplicationContext(Config.class)) {
            var user = UUID.randomUUID(); var vendor = UUID.randomUUID();
            var jwt = Jwt.withTokenValue("t").header("alg", "none").subject(user.toString())
                    .issuer("https://localhost/auth/realms/fabos").claim("groups", List.of("/users/" + user)).build();
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                    List.of(new SimpleGrantedAuthority("ROLE_slm-user"), new SimpleGrantedAuthority("slm-user"))));
            var controller = ctx.getBean(ServiceVendorsRestController.class);
            assertThrows(AccessDeniedException.class, () -> controller.deleteServiceVendor(vendor));
            assertThrows(AccessDeniedException.class, () -> controller.addDeveloperToServiceVendor(vendor, user));
            assertThrows(AccessDeniedException.class, () -> controller.removeDeveloperFromServiceVendor(vendor, user));
            verifyNoInteractions(repository);

            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                    List.of(new SimpleGrantedAuthority("ROLE_slm-admin"))));
            controller.addDeveloperToServiceVendor(vendor, user);
            verify(repository).addDeveloperToServiceVendor(eq(vendor), eq(user), anyString());
        } finally { SecurityContextHolder.clearContext(); }
    }
}
