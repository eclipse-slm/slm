package org.eclipse.slm.resource_management.common.actions;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Refuses to start when the database still contains action definitions of the removed type {@code AwxAction}.
 *
 * <p>The tables and columns are not hard-coded: for every registered {@link LegacyActionColumn} the check asks the
 * Hibernate mapping model for all concrete entities assignable to the given type (Capability uses TABLE_PER_CLASS, so
 * this yields one table per subclass) and resolves the table, the id column and the column of the given attribute.
 * Candidate rows are pre-filtered in SQL ({@code LIKE '%AwxAction%'}) and then parsed as JSON, so only rows whose
 * {@code actionClass} really is {@code AwxAction} count (whitespace in the stored JSON does not matter).
 *
 * <p>Ordering: {@link LegacyActionCheckOrdering} makes all JPA repositories depend on this bean, so it runs right after
 * the EntityManagerFactory (and the schema update) and before anything reads capabilities or profilers.
 */
@Component(LegacyActionCheck.BEAN_NAME)
public class LegacyActionCheck {

    public static final String BEAN_NAME = "legacyActionCheck";

    private static final Logger LOG = LoggerFactory.getLogger(LegacyActionCheck.class);

    private static final String LEGACY_ACTION_CLASS = LegacyActionTypeProblemHandler.LEGACY_ACTION_CLASS;

    private final EntityManagerFactory entityManagerFactory;
    private final JdbcTemplate jdbcTemplate;
    private final List<LegacyActionColumn> columns;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public LegacyActionCheck(EntityManagerFactory entityManagerFactory, DataSource dataSource,
                             ObjectProvider<LegacyActionColumn> columns) {
        this(entityManagerFactory, dataSource, columns.orderedStream().toList());
    }

    public LegacyActionCheck(EntityManagerFactory entityManagerFactory, DataSource dataSource,
                             List<LegacyActionColumn> columns) {
        this.entityManagerFactory = entityManagerFactory;
        this.jdbcTemplate = new JdbcTemplate(dataSource);
        this.columns = List.copyOf(columns);
    }

    public record Target(String table, String idColumn, String column) {
    }

    @PostConstruct
    public void check() {
        var findings = new LinkedHashMap<String, List<String>>();
        for (var target : resolveTargets()) {
            var ids = findLegacyIds(target);
            if (!ids.isEmpty()) {
                findings.put(target.table() + "." + target.column(), ids);
            }
        }
        if (!findings.isEmpty()) {
            throw new IllegalStateException(message(findings));
        }
        LOG.debug("No stored action definitions of the removed type '{}' found", LEGACY_ACTION_CLASS);
    }

    public List<Target> resolveTargets() {
        var mappingMetamodel = entityManagerFactory.unwrap(SessionFactoryImplementor.class).getMappingMetamodel();
        var targets = new ArrayList<Target>();
        for (var column : columns) {
            mappingMetamodel.forEachEntityDescriptor(descriptor -> {
                var mappedClass = descriptor.getMappedClass();
                if (!column.entityType().isAssignableFrom(mappedClass) || Modifier.isAbstract(mappedClass.getModifiers())) {
                    return;
                }
                if (!(descriptor instanceof AbstractEntityPersister persister)) {
                    throw new IllegalStateException("Cannot resolve table of entity " + mappedClass.getName());
                }
                var target = new Target(
                        persister.getTableName(),
                        persister.getIdentifierColumnNames()[0],
                        persister.getPropertyColumnNames(column.attribute())[0]);
                if (!targets.contains(target)) {
                    targets.add(target);
                }
            });
        }
        targets.sort(Comparator.comparing(Target::table).thenComparing(Target::column));
        return targets;
    }

    private List<String> findLegacyIds(Target target) {
        var sql = "SELECT " + target.idColumn() + ", " + target.column() + " FROM " + target.table()
                + " WHERE " + target.column() + " LIKE ?";
        var ids = new ArrayList<String>();
        jdbcTemplate.query(sql, rs -> {
            if (usesLegacyActionClass(rs.getString(2))) {
                ids.add(rs.getString(1));
            }
        }, "%" + LEGACY_ACTION_CLASS + "%");
        return ids;
    }

    private boolean usesLegacyActionClass(String json) {
        if (json == null) {
            return false;
        }
        try {
            JsonNode tree = objectMapper.readTree(json);
            return tree != null && tree.findValues("actionClass").stream()
                    .anyMatch(value -> LEGACY_ACTION_CLASS.equals(value.asText()));
        } catch (JsonProcessingException e) {
            // Not parseable at all: leave it to the normal mapping, which fails with its own error.
            return false;
        }
    }

    private static String message(Map<String, List<String>> findings) {
        var details = new StringBuilder();
        findings.forEach((column, ids) -> details.append(details.isEmpty() ? "" : "; ")
                .append(column).append(" [ids: ").append(String.join(", ", ids)).append("]"));
        return "Stored capabilities/profilers use the removed action type '" + LEGACY_ACTION_CLASS + "': " + details
                + ". Delete these rows (capabilities and profilers are re-registered from init/*.json) "
                + "or re-register them with actionClass 'AnsibleAction'.";
    }
}
