package org.eclipse.slm.resource_management.features.profiler;

import jakarta.persistence.EntityManagerFactory;
import org.eclipse.slm.resource_management.common.actions.LegacyActionCheck;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@ActiveProfiles("test")
@EnableAutoConfiguration
@ContextConfiguration(classes = {ProfilerJpaRepository.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ProfilerLegacyActionCheckTest {

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ProfilerJpaRepository profilerJpaRepository;

    private LegacyActionCheck check() {
        return new LegacyActionCheck(entityManagerFactory, dataSource,
                List.of(new ProfilerLegacyActionColumns().profilerActionColumn()));
    }

    @AfterEach
    void cleanUp() {
        new JdbcTemplate(dataSource).update("DELETE FROM profiler");
    }

    @Test
    void resolvesTableAndColumnFromTheEntity() {
        assertThat(check().resolveTargets())
                .containsExactly(new LegacyActionCheck.Target("profiler", "uuid", "action"));
    }

    @Test
    void passesWithAnsibleActions() {
        var profiler = new Profiler();
        profiler.setName("ansible-facts");
        profiler.setAction(new AnsibleAction("repo", "ref", "run.yml"));
        profilerJpaRepository.save(profiler);

        assertThatCode(() -> check().check()).doesNotThrowAnyException();
    }

    @Test
    void failsWithIdWhenAStoredProfilerUsesAwxAction() {
        var legacyId = UUID.randomUUID().toString();
        new JdbcTemplate(dataSource).update("INSERT INTO profiler (uuid, name, action) VALUES (?, ?, ?)",
                legacyId, "ansible-facts",
                "{\"actionClass\":\"AwxAction\",\"awxRepo\":\"r\",\"awxBranch\":\"b\",\"playbook\":\"run.yml\"}");

        assertThatThrownBy(() -> check().check())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("profiler.action")
                .hasMessageContaining(legacyId);
    }
}
