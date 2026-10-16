package org.eclipse.slm.ansible_service.service.app.config;

import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties.ClientRef;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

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
                        "slm-admin", "ansible-service"));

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

    @Test
    void dockerValidation() {
        assertThatThrownBy(() -> new AnsibleServiceProperties.Docker(null, "net"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("ansible-service.docker.host must not be blank");
        assertThatThrownBy(() -> new AnsibleServiceProperties.Docker("unix:///x", " "))
                .hasMessage("ansible-service.docker.job-network must not be blank");
    }

    @Test
    void securityValidation() {
        var security = new AnsibleServiceProperties.Security(null, null, "slm-admin", "ansible-service");
        assertThat(security.allowedCallers()).isEmpty();
        assertThat(security.systemCallers()).isEmpty();
        assertThat(security.audience()).isEqualTo("ansible-service");

        assertThatThrownBy(() -> new AnsibleServiceProperties.Security(List.of(), List.of(), "", "ansible-service"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("ansible-service.security.admin-role must not be blank");
        assertThatThrownBy(() -> new AnsibleServiceProperties.Security(List.of(), List.of(), "slm-admin", " "))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("ansible-service.security.audience must not be blank");
        assertThatThrownBy(() -> new AnsibleServiceProperties.Security(List.of(), List.of(), "slm-admin", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("ansible-service.security.audience must not be blank");
    }

    @Test
    void securityListsAreImmutableCopies() {
        var callers = new ArrayList<>(List.of(new ClientRef(ISSUER, "resource-management")));
        var security = new AnsibleServiceProperties.Security(callers, List.of(), "slm-admin", "ansible-service");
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
        assertThat(props.docker().jobNetwork()).isEqualTo("slm-jobs");
        assertThat(props.security().allowedCallers()).containsExactly(
                new ClientRef(ISSUER, "resource-management"),
                new ClientRef("https://kc.example/realms/tenant-b", "service-management"));
        assertThat(props.security().systemCallers()).containsExactly(new ClientRef(ISSUER, "resource-management"));
        assertThat(props.security().audience()).isEqualTo("ansible-service");
        assertThat(props.security().adminRole()).isEqualTo("slm-admin");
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
}
