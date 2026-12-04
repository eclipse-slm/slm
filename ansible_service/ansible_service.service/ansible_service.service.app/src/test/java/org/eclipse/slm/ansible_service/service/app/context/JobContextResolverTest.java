package org.eclipse.slm.ansible_service.service.app.context;

import feign.RetryableException;
import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetHost;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargets;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsRequest;
import org.eclipse.slm.common.credentials.exceptions.CredentialNotFoundException;
import org.eclipse.slm.common.credentials.model.Credential;
import org.eclipse.slm.common.credentials.model.CredentialDataKeyPair;
import org.eclipse.slm.common.credentials.model.CredentialDataUsernamePassword;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.eclipse.slm.vault.client.exceptions.VaultPermissionDeniedException;
import org.eclipse.slm.vault.client.exceptions.VaultRuntimeException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JobContextResolverTest {

    private static final String LEAKY_HTTP = "POST http://rm/execution-targets HTTP/1.1\nAuthorization: Bearer secret-token\n";
    private static final String LEAKY_VAULT = "X-Vault-Token: hvs.secret";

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
        return new ExecutionTargets(csId, Map.of("v", "1"), new VaultSecretRef("capabilities", csId.toString()),
                List.of(new ExecutionTargetHost("10.0.0.5", resourceId, List.of("ssh"), "ssh", 22, "ubuntu", credentialId, false)));
    }

    private AnsibleJobCreateRequest request(List<NamedSecretRef> refs, VaultSecretRef repoCred) {
        return request(refs, repoCred, "docker-1");
    }

    private AnsibleJobCreateRequest request(List<NamedSecretRef> refs, VaultSecretRef repoCred, String serviceName) {
        var action = new AnsibleActionDTO("https://git/r.git", "main", "install.yml", null, Set.of("ssh"), refs, repoCred,
                false, null, null);
        return new AnsibleJobCreateRequest(action, List.of(AnsibleJobTargetDTO.of(resourceId)), serviceName, Map.of("a", 1), Map.of("pw", "p-3"), null);
    }

    private static VaultSecretReader failingCredentials(Supplier<RuntimeException> error) {
        return new VaultSecretReader() {
            @Override
            public Credential credential(UUID id) {
                throw error.get();
            }

            @Override
            public Optional<Map<String, String>> kv(String engine, String path) {
                return Optional.empty();
            }
        };
    }

    private JobPreparationException failTargets(RuntimeException error) {
        return failWith(request(List.of(), null), req -> { throw error; }, vault);
    }

    private static JobPreparationException failWith(AnsibleJobCreateRequest request,
                                                    Function<ExecutionTargetsRequest, ExecutionTargets> lookup,
                                                    VaultSecretReader reader) {
        var thrown = new AtomicReference<Throwable>();
        assertThatThrownBy(() -> new JobContextResolver().resolve(request, lookup, reader))
                .isInstanceOf(JobPreparationException.class)
                .satisfies(thrown::set);
        return (JobPreparationException) thrown.get();
    }

    private static FeignResponseException feignError(int status) {
        var e = mock(FeignResponseException.class);
        when(e.getStatusCode()).thenReturn(status);
        when(e.getMessage()).thenReturn("Error in method resolve: Status " + status + ", Request: " + LEAKY_HTTP);
        return e;
    }

    /** The Vault client library has its own FeignResponseException, which is the cause of its exceptions. */
    private static org.eclipse.slm.vault.client.feign.FeignResponseException vaultFeignError(int status) {
        var e = mock(org.eclipse.slm.vault.client.feign.FeignResponseException.class);
        when(e.getStatusCode()).thenReturn(status);
        when(e.getMessage()).thenReturn("Error in method resolve: Status " + status + ", Request: " + LEAKY_HTTP);
        return e;
    }

    private static RetryableException connectionError() {
        var e = mock(RetryableException.class);
        when(e.status()).thenReturn(-1);
        when(e.getMessage()).thenReturn("Connection refused executing " + LEAKY_HTTP);
        return e;
    }

    // ---------------------------------------------------------------- happy path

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

        assertThat(captured.get()).isEqualTo(new ExecutionTargetsRequest(List.of(AnsibleJobTargetDTO.of(resourceId)), "docker-1", Set.of("ssh")));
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

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void usernamePasswordCredentialWithBlankUsernameFallsBackToResourceManagementUsername(String username) {
        var reader = new VaultSecretReader() {
            @Override
            public Credential credential(UUID id) {
                return new Credential(id, "p", List.of(), new CredentialDataUsernamePassword(username, "winpw"));
            }

            @Override
            public Optional<Map<String, String>> kv(String engine, String path) {
                return Optional.empty();
            }
        };
        var ctx = new JobContextResolver().resolve(request(List.of(), null), req -> targets(pwCred), reader);

        assertThat(ctx.hosts().get(0).username()).isEqualTo("ubuntu");
        assertThat(ctx.hosts().get(0).password()).isEqualTo("winpw");
    }

    @Test
    void usernamePasswordCredentialWithNullUsernameFallsBackToResourceManagementUsername() {
        // Kotlin declares username non-null, but Vault/Jackson can still deliver null at runtime.
        var data = mock(CredentialDataUsernamePassword.class);
        when(data.getUsername()).thenReturn(null);
        when(data.getPassword()).thenReturn("winpw");
        var credential = mock(Credential.class);
        when(credential.getData()).thenReturn(data);
        var reader = new VaultSecretReader() {
            @Override
            public Credential credential(UUID id) {
                return credential;
            }

            @Override
            public Optional<Map<String, String>> kv(String engine, String path) {
                return Optional.empty();
            }
        };

        var ctx = new JobContextResolver().resolve(request(List.of(), null), req -> targets(pwCred), reader);

        assertThat(ctx.hosts().get(0).username()).isEqualTo("ubuntu");
        assertThat(ctx.hosts().get(0).password()).isEqualTo("winpw");
    }

    @Test
    void jobWithoutResourceHasNoHosts() {
        var action = new AnsibleActionDTO("https://git/r.git", "main", "x.yml", null, Set.of(), List.of(), null, false, null, null);
        var ctx = new JobContextResolver().resolve(new AnsibleJobCreateRequest(action, null, null, null, null, null),
                req -> { throw new AssertionError("must not be called"); }, vault);

        assertThat(ctx.hosts()).isEmpty();
        assertThat(ctx.vars()).isEmpty();
    }

    // ---------------------------------------------------------------- vault errors

    @Test
    void missingSecretRefFailsWithSecretAccessDenied() {
        var e = failWith(request(List.of(new NamedSecretRef("x", "registries", "missing")), null), req -> targets(keyCred), vault);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED);
    }

    @Test
    void missingRepoCredentialFailsWithSecretAccessDenied() {
        var e = failWith(request(List.of(), new VaultSecretRef("git", "missing")), req -> targets(keyCred), vault);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED);
    }

    @Test
    void credentialErrorFailsWithSecretAccessDenied() {
        var e = failWith(request(List.of(), null), req -> targets(UUID.randomUUID()), vault);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED);
    }

    static Stream<Arguments> vaultErrors() {
        return Stream.of(
                Arguments.of("credential not found", (Supplier<RuntimeException>) () -> new CredentialNotFoundException(UUID.randomUUID()),
                        AnsibleJobErrorCode.SECRET_ACCESS_DENIED),
                Arguments.of("403 permission denied", (Supplier<RuntimeException>) () ->
                        new VaultPermissionDeniedException("Permission denied calling Vault: " + LEAKY_VAULT, vaultFeignError(403)),
                        AnsibleJobErrorCode.SECRET_ACCESS_DENIED),
                Arguments.of("400 from vault", (Supplier<RuntimeException>) () ->
                        new VaultRuntimeException("Error " + LEAKY_VAULT, vaultFeignError(400)),
                        AnsibleJobErrorCode.SECRET_ACCESS_DENIED),
                Arguments.of("503 sealed", (Supplier<RuntimeException>) () ->
                        new VaultRuntimeException("Error " + LEAKY_VAULT, vaultFeignError(503)),
                        AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE),
                Arguments.of("500 directly", (Supplier<RuntimeException>) () -> feignError(500),
                        AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE),
                Arguments.of("connection refused", (Supplier<RuntimeException>) JobContextResolverTest::connectionError,
                        AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE),
                Arguments.of("io error", (Supplier<RuntimeException>) () ->
                        new UncheckedIOException(new ConnectException("Connection refused")),
                        AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("vaultErrors")
    void vaultCredentialErrorsAreClassified(String name, Supplier<RuntimeException> error, AnsibleJobErrorCode expected) {
        var e = failWith(request(List.of(), null), req -> targets(keyCred), failingCredentials(error));
        assertThat(e.getErrorCode()).isEqualTo(expected);
    }

    @Test
    void vaultKvConnectionFailureFailsWithDependencyUnavailable() {
        var reader = new VaultSecretReader() {
            @Override
            public Credential credential(UUID id) {
                return vault.credential(id);
            }

            @Override
            public Optional<Map<String, String>> kv(String engine, String path) {
                throw new VaultRuntimeException("Error " + LEAKY_VAULT, vaultFeignError(502));
            }
        };
        var e = failWith(request(List.of(), null), req -> targets(keyCred), reader);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
    }

    // ---------------------------------------------------------------- targets lookup errors

    @Test
    void targetLookup404FailsWithResourceNotFound() {
        assertThat(failTargets(feignError(404)).getErrorCode()).isEqualTo(AnsibleJobErrorCode.RESOURCE_NOT_FOUND);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 422})
    void targetLookupBadRequestFailsWithInvalidRequest(int status) {
        assertThat(failTargets(feignError(status)).getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
    }

    @Test
    void wrappedFeignBadRequestFailsWithInvalidRequest() {
        var e = failTargets(new IllegalStateException("wrapped", feignError(422)));
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void targetLookupUnauthorizedFailsWithAuthorizationFailed(int status) {
        var e = failTargets(feignError(status));
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.AUTHORIZATION_FAILED);
        assertThat(e.getMessage()).startsWith(
                "Authorization for the job was rejected by a dependency (resource management or vault)");
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 409})
    void targetLookupServerErrorFailsWithDependencyUnavailable(int status) {
        var e = failTargets(feignError(status));
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        assertThat(e.getMessage()).contains("HTTP " + status);
    }

    @Test
    void targetLookupConnectionFailureFailsWithDependencyUnavailable() {
        var e = failTargets(connectionError());
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
    }

    @Test
    void targetLookupIoFailureFailsWithDependencyUnavailable() {
        var e = failTargets(new UncheckedIOException(new ConnectException("Connection refused")));
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        assertThat(e.getMessage()).contains("UncheckedIOException");
    }

    @Test
    void targetLookupWithoutServiceInstanceFailsWithDependencyUnavailable() {
        var e = failTargets(new IllegalStateException("No service instance 'resource-management' found"));
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        assertThat(e.getMessage()).contains("IllegalStateException");
    }

    @Test
    void targetLookupUnexpectedErrorFailsWithDependencyUnavailable() {
        var e = failTargets(new RuntimeException("boom"));
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
    }

    // ---------------------------------------------------------------- confused deputy guard

    static Stream<Arguments> blockedSecretRefs() {
        return Stream.of(
                Arguments.of("credentials", "some-id"),
                Arguments.of(" credentials/ ", "some-id"),
                Arguments.of("/Credentials", "some-id"),
                Arguments.of("git", "../credentials/data/some-id"),
                Arguments.of("git/../credentials", "some-id"));
    }

    @ParameterizedTest
    @MethodSource("blockedSecretRefs")
    void secretRefToBlockedEngineFailsWithInvalidRequest(String engine, String path) {
        var vaultTouched = new AtomicBoolean();
        var e = failWith(request(List.of(new NamedSecretRef("x", engine, path)), null),
                req -> { throw new AssertionError("targets must not be resolved"); }, touching(vaultTouched));

        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
        assertThat(vaultTouched).isFalse();
    }

    @ParameterizedTest
    @MethodSource("blockedSecretRefs")
    void repoCredentialRefToBlockedEngineFailsWithInvalidRequest(String engine, String path) {
        var vaultTouched = new AtomicBoolean();
        var e = failWith(request(List.of(), new VaultSecretRef(engine, path)),
                req -> { throw new AssertionError("targets must not be resolved"); }, touching(vaultTouched));

        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
        assertThat(vaultTouched).isFalse();
    }

    @Test
    void blockedEnginesContainCredentialsEngine() {
        assertThat(JobContextResolver.BLOCKED_SECRET_ENGINES).contains("credentials");
    }

    // ---------------------------------------------------------------- system jobs: engine allowlist (fail closed)

    private JobPreparationException failSystemJob(JobContextResolver resolver, AnsibleJobCreateRequest request) {
        var vaultTouched = new AtomicBoolean();
        var thrown = new AtomicReference<Throwable>();
        assertThatThrownBy(() -> resolver.resolve(request,
                req -> { throw new AssertionError("targets must not be resolved"); }, touching(vaultTouched), true))
                .isInstanceOf(JobPreparationException.class)
                .satisfies(thrown::set);
        assertThat(vaultTouched).isFalse();
        return (JobPreparationException) thrown.get();
    }

    @Test
    void systemJobSecretRefIsRejectedWhenNoEngineIsAllowed() {
        var e = failSystemJob(new JobContextResolver(List.of()),
                request(List.of(new NamedSecretRef("demo", "registries", "xyz")), null));
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
        assertThat(e.getMessage()).contains("registries").contains("system jobs");
    }

    @Test
    void systemJobRepoCredentialRefIsRejectedWhenNoEngineIsAllowed() {
        var e = failSystemJob(new JobContextResolver(List.of()), request(List.of(), new VaultSecretRef("git", "repo")));
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
    }

    @Test
    void systemJobRefToEngineOutsideAllowlistIsRejected() {
        var e = failSystemJob(new JobContextResolver(List.of("git")),
                request(List.of(new NamedSecretRef("demo", "registries", "xyz")), new VaultSecretRef("git", "repo")));
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
    }

    @Test
    void systemJobRefsAreAllowedWhenEnginesAreListed() {
        var resolver = new JobContextResolver(List.of(" Registries ", "/git/"));
        var ctx = resolver.resolve(
                request(List.of(new NamedSecretRef("demo", "registries", "xyz")), new VaultSecretRef("git", "repo")),
                req -> targets(keyCred), vault, true);

        assertThat(ctx.secretRefs()).containsEntry("demo", Map.of("token", "t-2"));
        assertThat(ctx.repoPassword()).isEqualTo("gp");
    }

    @Test
    void credentialsEngineStaysBlockedForSystemJobsEvenIfListed() {
        var e = failSystemJob(new JobContextResolver(List.of("credentials")),
                request(List.of(new NamedSecretRef("x", "credentials", "id")), null));
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
    }

    @Test
    void systemJobWithoutRefsNeedsNoAllowedEngine() {
        var ctx = new JobContextResolver(List.of()).resolve(request(List.of(), null), req -> targets(keyCred), vault, true);
        assertThat(ctx.hosts()).hasSize(1);
    }

    @Test
    void userJobRefsAreNotRestrictedByTheSystemJobAllowlist() {
        var ctx = new JobContextResolver(List.of()).resolve(
                request(List.of(new NamedSecretRef("demo", "registries", "xyz")), new VaultSecretRef("git", "repo")),
                req -> targets(keyCred), vault, false);

        assertThat(ctx.secretRefs()).containsKey("demo");
        assertThat(ctx.repoUsername()).isEqualTo("gu");
    }

    // ---------------------------------------------------------------- zero hosts

    static Stream<Arguments> emptyHostLists() {
        return Stream.of(Arguments.of(List.of()), Arguments.of((Object) null));
    }

    @ParameterizedTest
    @MethodSource("emptyHostLists")
    void resourceWithoutMatchingHostsFailsWithResourceNotFound(List<ExecutionTargetHost> hosts) {
        var vaultTouched = new AtomicBoolean();
        var e = failWith(request(List.of(), null),
                req -> new ExecutionTargets(csId, Map.of(), new VaultSecretRef("capabilities", csId.toString()), hosts),
                touching(vaultTouched));

        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.RESOURCE_NOT_FOUND);
        assertThat(e.getMessage()).isEqualTo(JobContextResolver.NO_MATCHING_TARGET_MESSAGE)
                .isEqualTo("No matching execution target found for the requested connection types");
        assertThat(vaultTouched).isFalse();
    }

    private static VaultSecretReader touching(AtomicBoolean touched) {
        return new VaultSecretReader() {
            @Override
            public Credential credential(UUID id) {
                touched.set(true);
                throw new AssertionError("vault must not be called");
            }

            @Override
            public Optional<Map<String, String>> kv(String engine, String path) {
                touched.set(true);
                throw new AssertionError("vault must not be called");
            }
        };
    }

    // ---------------------------------------------------------------- no secrets in exceptions

    private static void assertNoSecretsAnywhere(Throwable error) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        var queue = new ArrayDeque<Throwable>(List.of(error));
        while (!queue.isEmpty()) {
            var t = queue.poll();
            if (!seen.add(t)) continue;
            var text = t + " " + t.getMessage() + " " + t.getLocalizedMessage();
            assertThat(text).doesNotContain("secret-token").doesNotContain("Bearer").doesNotContain("hvs.secret");
            if (t.getCause() != null) queue.add(t.getCause());
            queue.addAll(Arrays.asList(t.getSuppressed()));
        }
        assertThat(error.getCause()).isNull();
        assertThat(error.getSuppressed()).isEmpty();
    }

    static Stream<Arguments> leakyTargetErrors() {
        return Stream.of(
                Arguments.of(400), Arguments.of(401), Arguments.of(403), Arguments.of(404), Arguments.of(422),
                Arguments.of(500));
    }

    @ParameterizedTest
    @MethodSource("leakyTargetErrors")
    void targetLookupErrorsDoNotCarrySecrets(int status) {
        var leaky = new IllegalStateException("wrapped " + LEAKY_HTTP, feignError(status));
        leaky.addSuppressed(new RuntimeException(LEAKY_VAULT));
        assertNoSecretsAnywhere(failTargets(leaky));
    }

    @Test
    void targetLookupConnectionErrorsDoNotCarrySecrets() {
        assertNoSecretsAnywhere(failTargets(connectionError()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("vaultErrors")
    void vaultErrorsDoNotCarrySecrets(String name, Supplier<RuntimeException> error, AnsibleJobErrorCode expected) {
        Supplier<RuntimeException> leaky = () -> {
            var e = error.get();
            e.addSuppressed(new VaultRuntimeException("suppressed " + LEAKY_VAULT, vaultFeignError(500)));
            return e;
        };
        assertNoSecretsAnywhere(failWith(request(List.of(), null), req -> targets(keyCred), failingCredentials(leaky)));
    }

    @Test
    void vaultErrorWithSecretInMessageDoesNotLeak() {
        var e = failWith(request(List.of(), null), req -> targets(keyCred),
                failingCredentials(() -> new RuntimeException("token=Bearer secret-token " + LEAKY_VAULT)));
        assertNoSecretsAnywhere(e);
    }

    private ExecutionTargets twoHostTargets() {
        var second = UUID.randomUUID();
        return new ExecutionTargets(null, Map.of(), null, List.of(
                new ExecutionTargetHost("10.0.0.5", resourceId, List.of("ssh"), "ssh", 22, "ubuntu", pwCred, false),
                new ExecutionTargetHost("10.0.0.6", second, List.of("ssh"), "ssh", 22, "ubuntu", keyCred, false)));
    }

    @Test
    void allTargetsAreSentWithTheirGroupsInRequestOrder() {
        var a = UUID.randomUUID();
        var captured = new AtomicReference<ExecutionTargetsRequest>();
        var base = request(List.of(), null, null);
        var request = new AnsibleJobCreateRequest(base.action(),
                List.of(AnsibleJobTargetDTO.of(a, "k3s_agent", "scale_target"), AnsibleJobTargetDTO.of(resourceId)),
                null, null, null, null, null);

        var ctx = new JobContextResolver().resolve(request, req -> {
            captured.set(req);
            return twoHostTargets();
        }, vault);

        assertThat(captured.get().targets()).containsExactly(AnsibleJobTargetDTO.of(a, "k3s_agent", "scale_target"),
                AnsibleJobTargetDTO.of(resourceId));
        assertThat(ctx.resourceIds()).containsExactly(a, resourceId);
        assertThat(ctx.hosts()).hasSize(2);
        assertThat(ctx.hosts()).extracting(ResolvedHost::password).containsExactly("winpw", null);
        assertThat(ctx.hosts()).extracting(ResolvedHost::privateKey).containsExactly(null, "PRIVATE");
        assertThat(ctx.allSecretValues()).contains("winpw", "PRIVATE");
        assertThat(ctx.toString()).doesNotContain("winpw").doesNotContain("PRIVATE");
    }

    @Test
    void jobWithSeveralResourcesIgnoresCapabilitySecretsRef() {
        var base = request(List.of(), null, "docker-1");
        var request = new AnsibleJobCreateRequest(base.action(),
                List.of(AnsibleJobTargetDTO.of(resourceId), AnsibleJobTargetDTO.of(UUID.randomUUID())), "docker-1", null,
                null, null, null);

        var ctx = new JobContextResolver().resolve(request, req -> targets(keyCred), vault);

        assertThat(ctx.capabilitySecrets()).isEmpty();
    }

    @Test
    void singleResourceJobKeepsCapabilitySecrets() {
        var ctx = new JobContextResolver().resolve(request(List.of(), null), req -> targets(keyCred), vault);

        assertThat(ctx.capabilitySecrets()).containsEntry("api_key", "k-1");
        assertThat(ctx.resourceIds()).containsExactly(resourceId);
    }

    @Test
    void jobWithoutTargetsDoesNotCallResourceManagement() {
        var base = request(List.of(), null, null);
        var request = new AnsibleJobCreateRequest(base.action(), null, null, null, null, null, null);

        var ctx = new JobContextResolver().resolve(request, req -> {
            throw new AssertionError("no lookup expected");
        }, vault);

        assertThat(ctx.resourceIds()).isEmpty();
        assertThat(ctx.hosts()).isEmpty();
    }
}
