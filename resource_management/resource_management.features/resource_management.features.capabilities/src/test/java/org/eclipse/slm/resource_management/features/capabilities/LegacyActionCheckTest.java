package org.eclipse.slm.resource_management.features.capabilities;

import jakarta.persistence.EntityManagerFactory;
import org.eclipse.slm.resource_management.common.actions.LegacyActionCheck;
import org.eclipse.slm.resource_management.common.actions.LegacyActionColumn;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@ActiveProfiles("test")
@EnableAutoConfiguration
@ContextConfiguration(classes = {CapabilityJpaRepository.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class LegacyActionCheckTest {

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private CapabilityJpaRepository capabilityJpaRepository;

    private LegacyActionCheck check() {
        return new LegacyActionCheck(entityManagerFactory, dataSource,
                List.of(new CapabilityLegacyActionColumns().capabilityActionsColumn()));
    }

    @AfterEach
    void cleanUp() {
        new JdbcTemplate(dataSource).update("DELETE FROM deployment_capability");
        new JdbcTemplate(dataSource).update("DELETE FROM base_configuration_capability");
    }

    @Test
    void resolvesTablesAndColumnsFromTheEntities() {
        var targets = check().resolveTargets();

        assertThat(targets).extracting(LegacyActionCheck.Target::table)
                .containsExactlyInAnyOrder("deployment_capability", "base_configuration_capability");
        assertThat(targets).extracting(LegacyActionCheck.Target::column).containsOnly("actions");
        assertThat(targets).extracting(LegacyActionCheck.Target::idColumn).containsOnly("uuid");
    }

    @Test
    void passesWithoutLegacyRows() {
        var capability = new DeploymentCapability();
        capability.setName("Docker");
        capability.setCapabilityClass("DeploymentCapability");
        capability.setActions(Map.of(ActionType.INSTALL, new AnsibleAction("repo", "ref", "install.yml")));
        capabilityJpaRepository.save(capability);

        assertThatCode(() -> check().check()).doesNotThrowAnyException();
    }

    @Test
    void failsWithIdsWhenAStoredCapabilityUsesAwxAction() {
        var legacyId = UUID.randomUUID().toString();
        new JdbcTemplate(dataSource).update(
                "INSERT INTO deployment_capability (uuid, name, capability_class, actions) VALUES (?, ?, ?, ?)",
                legacyId, "Docker", "DeploymentCapability",
                "{\"INSTALL\": {\"actionClass\" : \"AwxAction\", \"awxRepo\": \"r\", \"awxBranch\": \"b\", \"playbook\": \"install.yml\"}}");

        assertThatThrownBy(() -> check().check())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(legacyId)
                .hasMessageContaining("deployment_capability.actions")
                .hasMessageContaining("removed action type 'AwxAction'")
                .hasMessageContaining("actionClass 'AnsibleAction'");
    }

    @Test
    void ignoresAwxActionTextOutsideOfActionClass() {
        var capability = new DeploymentCapability();
        capability.setName("Docker");
        capability.setCapabilityClass("DeploymentCapability");
        capability.setActions(Map.of(ActionType.INSTALL, new AnsibleAction("https://github.com/x/AwxAction", "ref", "install.yml")));
        capabilityJpaRepository.save(capability);

        assertThatCode(() -> check().check()).doesNotThrowAnyException();
    }
}
