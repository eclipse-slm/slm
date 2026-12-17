package org.eclipse.slm.service_management.service.initializer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GitRepoInitializerTest {

    private final GitRepoInitializer initializer = new GitRepoInitializer();

    @Test
    void credentialsFromEnvironment() {
        initializer.setEnvironment(Map.of("GIT_USER", "x-access-token", "GIT_TOKEN", "secret:with@chars")::get);

        var gitRepo = initializer.parseGitRepo(
                "${GIT_USER}:${GIT_TOKEN}@https://github.com/example-org/slm-service-catalog-content-private.git:develop");

        assertThat(gitRepo).isNotNull();
        assertThat(gitRepo.getUrl()).isEqualTo("https://github.com/example-org/slm-service-catalog-content-private.git");
        assertThat(gitRepo.getName()).isEqualTo("slm-service-catalog-content-private");
        assertThat(gitRepo.getBranchOrTag()).isEqualTo("develop");
        assertThat(gitRepo.getGitUsername()).isEqualTo("x-access-token");
        assertThat(gitRepo.getGitPassword()).isEqualTo("secret:with@chars");
    }

    @Test
    void missingVariableSkipsRepository() {
        initializer.setEnvironment(Map.of("GIT_USER", "x-access-token")::get);

        assertThat(initializer.parseGitRepo("${GIT_USER}:${GIT_TOKEN}@https://github.com/example-org/private.git")).isNull();
    }

    @Test
    void literalCredentialsStillWork() {
        initializer.setEnvironment(Map.<String, String>of()::get);

        var gitRepo = initializer.parseGitRepo("myuser:mypass@https://github.com/eclipse-slm/slm-service-catalog-content.git:1.0.0");

        assertThat(gitRepo.getUrl()).isEqualTo("https://github.com/eclipse-slm/slm-service-catalog-content.git");
        assertThat(gitRepo.getGitUsername()).isEqualTo("myuser");
        assertThat(gitRepo.getGitPassword()).isEqualTo("mypass");
        assertThat(gitRepo.getBranchOrTag()).isEqualTo("1.0.0");
    }

    @Test
    void springKeepsUnresolvablePlaceholdersOfTheUrlList() {
        // the auto-configuration registers Spring Boot's strict placeholder configurer unless the application has one
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class))
                .withUserConfiguration(Application.PlaceholderConfiguration.class, GitRepoInitializer.class)
                .withPropertyValues(
                        "service-management.git-repos.clone-directory=/tmp/",
                        "service-management.git-repos.urls=https://github.com/eclipse-slm/slm-service-catalog-content.git,"
                                + "u:${SLM_TEST_UNSET_GIT_TOKEN}@https://github.com/example-org/private.git")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var initializer = context.getBean(GitRepoInitializer.class);
                    initializer.setEnvironment(Map.<String, String>of()::get);
                    assertThat(initializer.getGitRepoUrls()).containsExactly(
                            "https://github.com/eclipse-slm/slm-service-catalog-content.git",
                            "u:${SLM_TEST_UNSET_GIT_TOKEN}@https://github.com/example-org/private.git");
                });
    }
}
