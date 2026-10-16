package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetHost;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargets;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsRequest;
import org.eclipse.slm.common.credentials.model.Credential;
import org.eclipse.slm.common.credentials.model.CredentialDataKeyPair;
import org.eclipse.slm.common.credentials.model.CredentialDataUsernamePassword;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JobContextResolverTest {

    private final UUID resourceId = UUID.randomUUID();
    private final UUID csId = UUID.randomUUID();
    private final UUID keyCred = UUID.randomUUID();
    private final UUID pwCred = UUID.randomUUID();

    private final VaultSecretReader vault = new VaultSecretReader() {
        @Override
        public Credential credential(UUID id) {
            if (id.equals(keyCred)) return new Credential(id, "k", List.of(), new CredentialDataKeyPair("PRIVATE", "PUBLIC"));
            if (id.equals(pwCred)) return new Credential(id, "p", List.of(), new CredentialDataUsernamePassword("admin", "winpw"));
            throw new RuntimeException("permission denied");
        }

        @Override
        public Optional<Map<String, String>> kv(String engine, String path) {
            if (engine.equals("capabilities") && path.equals(csId.toString())) return Optional.of(Map.of("api_key", "k-1"));
            if (engine.equals("registries") && path.equals("xyz")) return Optional.of(Map.of("token", "t-2"));
            if (engine.equals("git") && path.equals("repo")) return Optional.of(Map.of("username", "gu", "password", "gp"));
            return Optional.empty();
        }
    };

    private ExecutionTargets targets(UUID credentialId) {
        return new ExecutionTargets(resourceId, csId, Map.of("v", "1"), new VaultSecretRef("capabilities", csId.toString()),
                List.of(new ExecutionTargetHost("10.0.0.5", resourceId, List.of("ssh"), "ssh", 22, "ubuntu", credentialId, false)));
    }

    private AnsibleJobCreateRequest request(List<NamedSecretRef> refs, VaultSecretRef repoCred) {
        return request(refs, repoCred, "docker-1");
    }

    private AnsibleJobCreateRequest request(List<NamedSecretRef> refs, VaultSecretRef repoCred, String serviceName) {
        var action = new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null, Set.of("ssh"), refs, repoCred,
                false, null, null);
        return new AnsibleJobCreateRequest(action, resourceId, serviceName, Map.of("a", 1), Map.of("pw", "p-3"), null);
    }

    @Test
    void resolvesHostsCredentialsAndSecrets() {
        var ctx = new JobContextResolver().resolve(
                request(List.of(new NamedSecretRef("demo", "registries", "xyz")), new VaultSecretRef("git", "repo")),
                req -> targets(keyCred), vault);

        assertThat(ctx.hosts()).singleElement().satisfies(h -> {
            assertThat(h.username()).isEqualTo("ubuntu");
            assertThat(h.privateKey()).isEqualTo("PRIVATE");
            assertThat(h.password()).isNull();
        });
        assertThat(ctx.capabilitySecrets()).containsEntry("api_key", "k-1");
        assertThat(ctx.secretRefs()).containsEntry("demo", Map.of("token", "t-2"));
        assertThat(ctx.secretVars()).containsEntry("pw", "p-3");
        assertThat(ctx.repoUsername()).isEqualTo("gu");
        assertThat(ctx.repoPassword()).isEqualTo("gp");
        assertThat(ctx.serviceMeta()).containsEntry("v", "1");
        assertThat(ctx.allSecretValues()).contains("PRIVATE", "k-1", "t-2", "p-3", "gp");
    }

    @Test
    void passesResourceServiceAndConnectionTypesToLookup() {
        var captured = new AtomicReference<ExecutionTargetsRequest>();
        new JobContextResolver().resolve(request(List.of(), null), req -> {
            captured.set(req);
            return targets(keyCred);
        }, vault);

        assertThat(captured.get()).isEqualTo(new ExecutionTargetsRequest(resourceId, "docker-1", Set.of("ssh")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankServiceNameIsSentAsNull(String serviceName) {
        var captured = new AtomicReference<ExecutionTargetsRequest>();
        var ctx = new JobContextResolver().resolve(request(List.of(), null, serviceName), req -> {
            captured.set(req);
            return targets(keyCred);
        }, vault);

        assertThat(captured.get().serviceName()).isNull();
        assertThat(ctx.serviceName()).isNull();
    }

    @Test
    void usernamePasswordCredentialOverridesUsername() {
        var ctx = new JobContextResolver().resolve(request(List.of(), null), req -> targets(pwCred), vault);

        assertThat(ctx.hosts().get(0).username()).isEqualTo("admin");
        assertThat(ctx.hosts().get(0).password()).isEqualTo("winpw");
    }

    @Test
    void missingSecretRefFailsWithSecretAccessDenied() {
        assertThatThrownBy(() -> new JobContextResolver().resolve(
                request(List.of(new NamedSecretRef("x", "registries", "missing")), null), req -> targets(keyCred), vault))
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED));
    }

    @Test
    void missingRepoCredentialFailsWithSecretAccessDenied() {
        assertThatThrownBy(() -> new JobContextResolver().resolve(
                request(List.of(), new VaultSecretRef("git", "missing")), req -> targets(keyCred), vault))
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED));
    }

    @Test
    void credentialErrorFailsWithSecretAccessDenied() {
        assertThatThrownBy(() -> new JobContextResolver().resolve(request(List.of(), null), req -> targets(UUID.randomUUID()), vault))
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED));
    }

    @Test
    void targetLookupErrorFailsWithResourceNotFound() {
        assertThatThrownBy(() -> new JobContextResolver().resolve(request(List.of(), null),
                req -> { throw new RuntimeException("404"); }, vault))
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.RESOURCE_NOT_FOUND));
    }

    private static FeignResponseException feignError(int status) {
        var e = mock(FeignResponseException.class);
        when(e.getStatusCode()).thenReturn(status);
        return e;
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 422})
    void targetLookupBadRequestFailsWithInvalidRequest(int status) {
        var error = feignError(status);
        assertThatThrownBy(() -> new JobContextResolver().resolve(request(List.of(), null),
                req -> { throw error; }, vault))
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST));
    }

    @Test
    void wrappedFeignBadRequestFailsWithInvalidRequest() {
        var error = new IllegalStateException("wrapped", feignError(422));
        assertThatThrownBy(() -> new JobContextResolver().resolve(request(List.of(), null),
                req -> { throw error; }, vault))
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST));
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 404, 500})
    void targetLookupOtherFeignStatusFailsWithResourceNotFound(int status) {
        var error = feignError(status);
        assertThatThrownBy(() -> new JobContextResolver().resolve(request(List.of(), null),
                req -> { throw error; }, vault))
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    void errorMessagesDoNotContainSecrets() {
        var vaultLeakingErrors = new VaultSecretReader() {
            @Override
            public Credential credential(UUID id) {
                throw new RuntimeException("token=SECRET-TOKEN");
            }

            @Override
            public Optional<Map<String, String>> kv(String engine, String path) {
                return Optional.empty();
            }
        };
        assertThatThrownBy(() -> new JobContextResolver().resolve(request(List.of(), null), req -> targets(keyCred),
                vaultLeakingErrors))
                .isInstanceOf(JobPreparationException.class)
                .message().doesNotContain("SECRET-TOKEN");
    }

    @Test
    void jobWithoutResourceHasNoHosts() {
        var action = new AnsibleActionDTO("https://git/r.git", "main", "x.yml", null, Set.of(), List.of(), null, false, null, null);
        var ctx = new JobContextResolver().resolve(new AnsibleJobCreateRequest(action, null, null, null, null, null),
                req -> { throw new AssertionError("must not be called"); }, vault);

        assertThat(ctx.hosts()).isEmpty();
        assertThat(ctx.vars()).isEmpty();
    }
}
