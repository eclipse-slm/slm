package org.eclipse.slm.ansible_service.service.app.config;

import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties.ClientRef;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnsibleServicePropertiesTest {

    private static final String ISSUER = "https://kc.example/realms/tenant-a";

    private static AnsibleServiceProperties.Jobs jobs(int parallelism, int timeout, String image, List<String> prefixes,
                                                      double cpus, long memory, int uid, int gid, String cacheDir) {
        return new AnsibleServiceProperties.Jobs(parallelism, timeout, image, prefixes, cpus, memory, uid, gid, cacheDir);
    }

    private static AnsibleServiceProperties.Jobs validJobs() {
        return jobs(2, 20, "default-ee:1", List.of("default-ee"), 1.0, 1024, 1000, 0, "/tmp/cache");
    }

    @Test
    void validRecordsConstruct() {
        var props = new AnsibleServiceProperties(validJobs(),
                new AnsibleServiceProperties.Docker("unix:///var/run/docker.sock", "slm-jobs"),
                new AnsibleServiceProperties.Security(List.of(new ClientRef(ISSUER, "resource-management")), List.of(),
                        "slm-admin", "ansible-service", List.of()));

        assertThat(props.jobs().parallelism()).isEqualTo(2);
    }

    @Test
    void outerComponentsMayBeNull() {
        var props = new AnsibleServiceProperties(null, new AnsibleServiceProperties.Docker("unix:///var/run/docker.sock", "bridge"), null);

        assertThat(props.jobs()).isNull();
        assertThat(props.security()).isNull();
    }

    @Test
    void jobsValidation() {
        assertThatThrownBy(() -> jobs(0, 20, "img", null, 1.0, 1024, 0, 0, "/c"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("ansible-service.jobs.parallelism must be > 0");
        assertThatThrownBy(() -> jobs(1, 0, "img", null, 1.0, 1024, 0, 0, "/c"))
                .hasMessage("ansible-service.jobs.default-timeout-minutes must be > 0");
        assertThatThrownBy(() -> jobs(1, 20, " ", null, 1.0, 1024, 0, 0, "/c"))
                .hasMessage("ansible-service.jobs.default-image must not be blank");
        assertThatThrownBy(() -> jobs(1, 20, null, null, 1.0, 1024, 0, 0, "/c"))
                .hasMessage("ansible-service.jobs.default-image must not be blank");
        assertThatThrownBy(() -> jobs(1, 20, "img", null, 0.0, 1024, 0, 0, "/c"))
                .hasMessage("ansible-service.jobs.default-cpus must be > 0");
        assertThatThrownBy(() -> jobs(1, 20, "img", null, 1.0, 0, 0, 0, "/c"))
                .hasMessage("ansible-service.jobs.default-memory-mb must be > 0");
        assertThatThrownBy(() -> jobs(1, 20, "img", null, 1.0, 1024, -1, 0, "/c"))
                .hasMessage("ansible-service.jobs.container-uid must be >= 0");
        assertThatThrownBy(() -> jobs(1, 20, "img", null, 1.0, 1024, 0, -1, "/c"))
                .hasMessage("ansible-service.jobs.container-gid must be >= 0");
        assertThatThrownBy(() -> jobs(1, 20, "img", null, 1.0, 1024, 0, 0, ""))
                .hasMessage("ansible-service.jobs.repo-cache-dir must not be blank");
    }

    @Test
    void jobsNullPrefixesBecomeEmptyList() {
        assertThat(jobs(1, 20, "img", null, 1.0, 1024, 0, 0, "/c").allowedImagePrefixes()).isEmpty();
    }

    private static AnsibleServiceProperties.Jobs limits(int maxTimeout, double maxCpus, long maxMemory, int maxQueued) {
        return new AnsibleServiceProperties.Jobs(1, 20, "img", null, 1.0, 1024, 0, 0, "/c",
                maxTimeout, maxCpus, maxMemory, maxQueued);
    }

    @Test
    void shortConstructorUsesDefaultLimits() {
        var jobs = validJobs();

        assertThat(jobs.maxTimeoutMinutes()).isEqualTo(240);
        assertThat(jobs.maxCpus()).isEqualTo(4.0);
        assertThat(jobs.maxMemoryMb()).isEqualTo(8192);
        assertThat(jobs.maxQueued()).isEqualTo(100);
    }

    @Test
    void shortConstructorsUseDefaultResolutionLimits() {
        assertThat(validJobs().maxConcurrentResolutions()).isEqualTo(16);
        assertThat(validJobs().resolveTimeoutSeconds()).isEqualTo(30);
        assertThat(limits(240, 4.0, 8192, 100).maxConcurrentResolutions()).isEqualTo(16);
        assertThat(limits(240, 4.0, 8192, 100).resolveTimeoutSeconds()).isEqualTo(30);
    }

    private static AnsibleServiceProperties.Jobs resolution(int maxConcurrentResolutions, int resolveTimeoutSeconds) {
        return new AnsibleServiceProperties.Jobs(1, 20, "img", null, 1.0, 1024, 0, 0, "/c", 240, 4.0, 8192, 100,
                maxConcurrentResolutions, resolveTimeoutSeconds);
    }

    @Test
    void resolutionLimitsValidation() {
        assertThat(resolution(1, 1).maxConcurrentResolutions()).isEqualTo(1);
        assertThat(resolution(1, 1).resolveTimeoutSeconds()).isEqualTo(1);
        assertThatThrownBy(() -> resolution(0, 30))
                .hasMessage("ansible-service.jobs.max-concurrent-resolutions must be > 0");
        assertThatThrownBy(() -> resolution(16, 0))
                .hasMessage("ansible-service.jobs.resolve-timeout-seconds must be > 0");
    }

    @Test
    void bindsResolutionLimits() {
        var map = completeMap();
        map.put("ansible-service.jobs.max-concurrent-resolutions", "4");
        map.put("ansible-service.jobs.resolve-timeout-seconds", "12");

        var jobs = new Binder(new MapConfigurationPropertySource(map))
                .bind("ansible-service", AnsibleServiceProperties.class).get().jobs();

        assertThat(jobs.maxConcurrentResolutions()).isEqualTo(4);
        assertThat(jobs.resolveTimeoutSeconds()).isEqualTo(12);
    }

    @Test
    void limitsValidation() {
        assertThat(limits(20, 1.0, 1024, 1).maxQueued()).isEqualTo(1);
        assertThatThrownBy(() -> limits(0, 4.0, 8192, 100))
                .hasMessage("ansible-service.jobs.max-timeout-minutes must be > 0");
        assertThatThrownBy(() -> limits(10, 4.0, 8192, 100))
                .hasMessage("ansible-service.jobs.default-timeout-minutes must be <= jobs.max-timeout-minutes");
        assertThatThrownBy(() -> limits(240, Double.NaN, 8192, 100))
                .hasMessage("ansible-service.jobs.max-cpus must be > 0");
        assertThatThrownBy(() -> limits(240, 0.5, 8192, 100))
                .hasMessage("ansible-service.jobs.default-cpus must be <= jobs.max-cpus");
        assertThatThrownBy(() -> limits(240, 4.0, 0, 100))
                .hasMessage("ansible-service.jobs.max-memory-mb must be > 0");
        assertThatThrownBy(() -> limits(240, 4.0, 512, 100))
                .hasMessage("ansible-service.jobs.default-memory-mb must be <= jobs.max-memory-mb");
        assertThatThrownBy(() -> limits(240, 4.0, 8192, 0))
                .hasMessage("ansible-service.jobs.max-queued must be > 0");
    }

    @Test
    void imageAllowlistRespectsRepositoryAndNamespaceBoundaries() {
        var jobs = jobs(1, 20, "default-ee:1", List.of("default-ee", "ghcr.io/eclipse-slm/"), 1.0, 1024, 0, 0, "/c");

        assertThat(jobs.isImageAllowed("default-ee:1")).isTrue();
        assertThat(jobs.isImageAllowed("default-ee")).isTrue();
        assertThat(jobs.isImageAllowed("default-ee:2")).isTrue();
        assertThat(jobs.isImageAllowed("default-ee@sha256:abc")).isTrue();
        assertThat(jobs.isImageAllowed("ghcr.io/eclipse-slm/ee:1")).isTrue();
        assertThat(jobs.isImageAllowed("ghcr.io/eclipse-slm/sub/ee@sha256:abc")).isTrue();

        assertThat(jobs.isImageAllowed("default-ee.evil.io/x:1")).isFalse();
        assertThat(jobs.isImageAllowed("default-eevil/x")).isFalse();
        assertThat(jobs.isImageAllowed("default-ee/x:1")).isFalse();
        assertThat(jobs.isImageAllowed("ghcr.io/eclipse-slm")).isFalse();
        assertThat(jobs.isImageAllowed("ghcr.io/eclipse-slm/")).isFalse();
        assertThat(jobs.isImageAllowed("ghcr.io/eclipse-slmx/ee:1")).isFalse();
        assertThat(jobs.isImageAllowed("ghcr.io/eclipse-slm/ee:1 --privileged")).isFalse();
        assertThat(jobs.isImageAllowed("")).isFalse();
        assertThat(jobs.isImageAllowed(null)).isFalse();
    }

    @Test
    void emptyImageAllowlistOnlyAllowsDefaultImage() {
        var jobs = jobs(1, 20, "default-ee:1", List.of(), 1.0, 1024, 0, 0, "/c");

        assertThat(jobs.isImageAllowed("default-ee:1")).isTrue();
        assertThat(jobs.isImageAllowed("default-ee:2")).isFalse();
        assertThat(jobs.isImageAllowed("ghcr.io/eclipse-slm/ee:1")).isFalse();
    }

    @Test
    void dockerValidation() {
        assertThatThrownBy(() -> new AnsibleServiceProperties.Docker(null, "net"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("ansible-service.docker.host must not be blank");
        assertThatThrownBy(() -> new AnsibleServiceProperties.Docker("unix:///x", " "))
                .hasMessage("ansible-service.docker.job-network must not be blank");
    }

    @Test
    void securityValidation() {
        var security = new AnsibleServiceProperties.Security(null, null, "slm-admin", "ansible-service", null);
        assertThat(security.allowedCallers()).isEmpty();
        assertThat(security.systemCallers()).isEmpty();
        assertThat(security.audience()).isEqualTo("ansible-service");
        assertThat(security.systemJobSecretEngines()).isEmpty();

        assertThatThrownBy(() -> new AnsibleServiceProperties.Security(List.of(), List.of(), "", "ansible-service", List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("ansible-service.security.admin-role must not be blank");
        assertThatThrownBy(() -> new AnsibleServiceProperties.Security(List.of(), List.of(), "slm-admin", " ", List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("ansible-service.security.audience must not be blank");
        assertThatThrownBy(() -> new AnsibleServiceProperties.Security(List.of(), List.of(), "slm-admin", null, List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("ansible-service.security.audience must not be blank");
        assertThatThrownBy(() -> new AnsibleServiceProperties.Security(List.of(), List.of(), "slm-admin", "ansible-service",
                List.of(" ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("ansible-service.security.system-job-secret-engines[] must not be blank");
    }

    @Test
    void securityListsAreImmutableCopies() {
        var callers = new ArrayList<>(List.of(new ClientRef(ISSUER, "resource-management")));
        var security = new AnsibleServiceProperties.Security(callers, List.of(), "slm-admin", "ansible-service", List.of());
        callers.clear();

        assertThat(security.allowedCallers()).hasSize(1);
        assertThatThrownBy(() -> security.allowedCallers().add(new ClientRef(ISSUER, "x")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void clientRefValidation() {
        assertThatThrownBy(() -> new ClientRef(null, "resource-management"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("issuer must not be blank");
        assertThatThrownBy(() -> new ClientRef(" ", "resource-management"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("issuer must not be blank");
        assertThatThrownBy(() -> new ClientRef(ISSUER, ""))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("client-id must not be blank");
        assertThatThrownBy(() -> new ClientRef(ISSUER, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("client-id must not be blank");
    }

    @Test
    void defaultImageIsTheVersionedBaseImageIndependentOfTheSlmVersion() throws IOException {
        // The base image has its own version (ansible_service/ee/base/VERSION), not the SLM version
        var sources = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
        var defaultImage = sources.stream()
                .map(source -> source.getProperty("ansible-service.jobs.default-image"))
                .filter(value -> value != null)
                .map(Object::toString)
                .findFirst();

        assertThat(defaultImage).hasValue("ghcr.io/eclipse-slm/ansible-ee-base:1.0.0");
    }

    @Test
    void clientRefMatchesIssuerIgnoringTrailingSlash() {
        var ref = new ClientRef(ISSUER + "/", "resource-management");

        assertThat(ref.issuer()).isEqualTo(ISSUER);
        assertThat(ref.matches(ISSUER, "resource-management")).isTrue();
        assertThat(ref.matches(ISSUER + "/", "resource-management")).isTrue();
        assertThat(ref.matches(ISSUER, "Resource-Management")).isFalse();
        assertThat(ref.matches("https://kc.example/realms/other", "resource-management")).isFalse();
        assertThat(ref.matches(null, "resource-management")).isFalse();
        assertThat(ref.matches(ISSUER, null)).isFalse();
    }

    private static Map<String, String> completeMap() {
        var map = new HashMap<String, String>();
        map.put("ansible-service.jobs.parallelism", "4");
        map.put("ansible-service.jobs.default-timeout-minutes", "30");
        map.put("ansible-service.jobs.default-image", "ghcr.io/eclipse-slm/ee:1");
        map.put("ansible-service.jobs.allowed-image-prefixes[0]", "ghcr.io/eclipse-slm/");
        map.put("ansible-service.jobs.default-cpus", "1.5");
        map.put("ansible-service.jobs.default-memory-mb", "2048");
        map.put("ansible-service.jobs.container-uid", "1000");
        map.put("ansible-service.jobs.container-gid", "0");
        map.put("ansible-service.jobs.repo-cache-dir", "/var/cache/repos");
        map.put("ansible-service.docker.host", "unix:///var/run/docker.sock");
        map.put("ansible-service.docker.job-network", "slm-jobs");
        map.put("ansible-service.security.allowed-callers[0].issuer", ISSUER);
        map.put("ansible-service.security.allowed-callers[0].client-id", "resource-management");
        map.put("ansible-service.security.allowed-callers[1].issuer", "https://kc.example/realms/tenant-b/");
        map.put("ansible-service.security.allowed-callers[1].client-id", "service-management");
        map.put("ansible-service.security.system-callers[0].issuer", ISSUER);
        map.put("ansible-service.security.system-callers[0].client-id", "resource-management");
        map.put("ansible-service.security.audience", "ansible-service");
        map.put("ansible-service.security.admin-role", "slm-admin");
        return map;
    }

    @Test
    void bindsCompleteConfiguration() {
        var props = new Binder(new MapConfigurationPropertySource(completeMap()))
                .bind("ansible-service", AnsibleServiceProperties.class).get();

        assertThat(props.jobs().parallelism()).isEqualTo(4);
        assertThat(props.jobs().defaultCpus()).isEqualTo(1.5);
        assertThat(props.jobs().allowedImagePrefixes()).containsExactly("ghcr.io/eclipse-slm/");
        assertThat(props.jobs().maxTimeoutMinutes()).isEqualTo(240);
        assertThat(props.jobs().maxCpus()).isEqualTo(4.0);
        assertThat(props.jobs().maxMemoryMb()).isEqualTo(8192);
        assertThat(props.jobs().maxQueued()).isEqualTo(100);
        assertThat(props.jobs().maxConcurrentResolutions()).isEqualTo(16);
        assertThat(props.jobs().resolveTimeoutSeconds()).isEqualTo(30);
        assertThat(props.docker().jobNetwork()).isEqualTo("slm-jobs");
        assertThat(props.security().allowedCallers()).containsExactly(
                new ClientRef(ISSUER, "resource-management"),
                new ClientRef("https://kc.example/realms/tenant-b", "service-management"));
        assertThat(props.security().systemCallers()).containsExactly(new ClientRef(ISSUER, "resource-management"));
        assertThat(props.security().audience()).isEqualTo("ansible-service");
        assertThat(props.security().adminRole()).isEqualTo("slm-admin");
        assertThat(props.security().systemJobSecretEngines()).isEmpty();
    }

    @Test
    void bindsSystemJobSecretEngines() {
        var map = completeMap();
        map.put("ansible-service.security.system-job-secret-engines[0]", "registries");
        map.put("ansible-service.security.system-job-secret-engines[1]", "git");

        var security = new Binder(new MapConfigurationPropertySource(map))
                .bind("ansible-service", AnsibleServiceProperties.class).get().security();

        assertThat(security.systemJobSecretEngines()).containsExactly("registries", "git");
    }

    @Test
    void bindsLimits() {
        var map = completeMap();
        map.put("ansible-service.jobs.max-timeout-minutes", "60");
        map.put("ansible-service.jobs.max-cpus", "2.5");
        map.put("ansible-service.jobs.max-memory-mb", "4096");
        map.put("ansible-service.jobs.max-queued", "7");

        var jobs = new Binder(new MapConfigurationPropertySource(map))
                .bind("ansible-service", AnsibleServiceProperties.class).get().jobs();

        assertThat(jobs.maxTimeoutMinutes()).isEqualTo(60);
        assertThat(jobs.maxCpus()).isEqualTo(2.5);
        assertThat(jobs.maxMemoryMb()).isEqualTo(4096);
        assertThat(jobs.maxQueued()).isEqualTo(7);
    }

    @Test
    void bindingFailsForClientRefWithoutClientId() {
        var map = completeMap();
        map.remove("ansible-service.security.allowed-callers[0].client-id");

        assertThatThrownBy(() -> new Binder(new MapConfigurationPropertySource(map))
                .bind("ansible-service", AnsibleServiceProperties.class))
                .isInstanceOf(BindException.class)
                .rootCause().hasMessageContaining("client-id must not be blank");
    }

    @Test
    void bindingFailsForZeroParallelism() {
        var map = completeMap();
        map.put("ansible-service.jobs.parallelism", "0");

        assertThatThrownBy(() -> new Binder(new MapConfigurationPropertySource(map))
                .bind("ansible-service", AnsibleServiceProperties.class))
                .isInstanceOf(BindException.class)
                .rootCause().hasMessage("ansible-service.jobs.parallelism must be > 0");
    }

    @Test
    void secretOutputPrefixesDefaultToEmptyAndRejectBlankEntries() {
        assertThat(new AnsibleServiceProperties.Security(List.of(), List.of(), "slm-admin", "ansible-service",
                List.of()).secretOutputPrefixes()).isEmpty();
        assertThat(new AnsibleServiceProperties.Security(List.of(), List.of(), "slm-admin", "ansible-service",
                List.of(), List.of("resources")).secretOutputPrefixes()).containsExactly("resources");
        assertThatThrownBy(() -> new AnsibleServiceProperties.Security(List.of(), List.of(), "slm-admin",
                "ansible-service", List.of(), List.of(" ")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("secret-output-prefixes");
    }

    @Test
    void maxResourcesDefaultsAndBinds() {
        assertThat(validJobs().maxResources()).isEqualTo(50);

        var map = completeMap();
        map.put("ansible-service.jobs.max-resources", "7");
        var jobs = new Binder(new MapConfigurationPropertySource(map))
                .bind("ansible-service", AnsibleServiceProperties.class).get().jobs();
        assertThat(jobs.maxResources()).isEqualTo(7);

        map.put("ansible-service.jobs.max-resources", "0");
        assertThatThrownBy(() -> new Binder(new MapConfigurationPropertySource(map))
                .bind("ansible-service", AnsibleServiceProperties.class)).isInstanceOf(BindException.class);
    }

    @Test
    void allowedIssuersAndClientIdsExpandToCallerPairsNextToExplicitOnes() {
        var map = completeMap();
        map.put("ansible-service.security.allowed-issuers[0]", "https://kc.example/realms/tenant-c/");
        map.put("ansible-service.security.allowed-issuers[1]", "https://kc.example/realms/tenant-d");
        map.put("ansible-service.security.allowed-client-ids[0]", "resource-management");
        map.put("ansible-service.security.allowed-client-ids[1]", "other");

        var security = new Binder(new MapConfigurationPropertySource(map))
                .bind("ansible-service", AnsibleServiceProperties.class).get().security();

        assertThat(security.allowedCallers()).containsExactlyInAnyOrder(
                new ClientRef(ISSUER, "resource-management"),
                new ClientRef("https://kc.example/realms/tenant-b", "service-management"),
                new ClientRef("https://kc.example/realms/tenant-c", "resource-management"),
                new ClientRef("https://kc.example/realms/tenant-c", "other"),
                new ClientRef("https://kc.example/realms/tenant-d", "resource-management"),
                new ClientRef("https://kc.example/realms/tenant-d", "other"));
    }

    @Test
    void allowedIssuersDefaultToTheServiceClientsAndDeduplicate() {
        var security = new AnsibleServiceProperties.Security(List.of(new ClientRef(ISSUER, "resource_management")),
                List.of(), "slm-admin", "ansible-service", List.of(), List.of(), List.of(ISSUER + "/"), null);

        assertThat(security.allowedCallers()).containsExactlyInAnyOrder(
                new ClientRef(ISSUER, "resource_management"), new ClientRef(ISSUER, "service_management"));
        assertThatThrownBy(() -> new AnsibleServiceProperties.Security(List.of(), List.of(), "slm-admin", "a",
                List.of(), List.of(), List.of(" "), null))
                .hasMessage("ansible-service.security.allowed-issuers[] must not be blank");
    }

    @Test
    void bindsPlatformAndOmitsBlankFields() {
        var map = completeMap();
        map.put("ansible-service.platform.hostname", "slm.example");
        map.put("ansible-service.platform.keycloak-url", "https://slm.example/auth");
        map.put("ansible-service.platform.service-management-url", "");

        var props = new Binder(new MapConfigurationPropertySource(map))
                .bind("ansible-service", AnsibleServiceProperties.class).get();

        assertThat(props.platform().asVars()).containsExactly(
                java.util.Map.entry("hostname", "slm.example"),
                java.util.Map.entry("keycloakUrl", "https://slm.example/auth"));
        assertThat(new Binder(new MapConfigurationPropertySource(completeMap()))
                .bind("ansible-service", AnsibleServiceProperties.class).get().platform()).isNull();
    }
}
