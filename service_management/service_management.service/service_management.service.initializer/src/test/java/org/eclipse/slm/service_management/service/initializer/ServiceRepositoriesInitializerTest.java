package org.eclipse.slm.service_management.service.initializer;

import org.eclipse.slm.service_management.features.service_offerings.api.servicerepositories.ServiceRepository;
import org.eclipse.slm.service_management.service.client.ServiceManagementClientFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ServiceRepositoriesInitializerTest {

    private ServiceRepositoriesInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new ServiceRepositoriesInitializer(mock(ServiceManagementClientFactory.class));
        initializer.setEnvironment(Map.of(
                "REGISTRY_USER", "deploy-token",
                "REGISTRY_PASSWORD", "s3cr$t\\x",
                "EMPTY", "")::get);
    }

    private static ServiceRepository repository(String address, String username, String password) {
        var repository = new ServiceRepository();
        repository.setAddress(address);
        repository.setUsername(username);
        repository.setPassword(password);
        return repository;
    }

    @Test
    void replacesPlaceholdersFromTheEnvironment() {
        var repository = repository("registry.example.org", "${REGISTRY_USER}", "${REGISTRY_PASSWORD}");

        assertThat(initializer.resolvePlaceholders(repository)).isEmpty();

        assertThat(repository.getUsername()).isEqualTo("deploy-token");
        // '$' and '\' in a value are taken literally
        assertThat(repository.getPassword()).isEqualTo("s3cr$t\\x");
        assertThat(repository.getAddress()).isEqualTo("registry.example.org");
    }

    @Test
    void valuesWithoutPlaceholdersStayAsTheyAre() {
        var repository = repository("registry.example.org", "user", "pa$$word");

        assertThat(initializer.resolvePlaceholders(repository)).isEmpty();

        assertThat(repository.getPassword()).isEqualTo("pa$$word");
    }

    @Test
    void reportsMissingOrEmptyVariablesAndLeavesTheRepositoryUnchanged() {
        var repository = repository("registry.example.org", "${REGISTRY_USER}", "${UNSET}${EMPTY}");

        assertThat(initializer.resolvePlaceholders(repository)).containsExactly("UNSET", "EMPTY");

        assertThat(repository.getUsername()).isEqualTo("${REGISTRY_USER}");
    }
}
