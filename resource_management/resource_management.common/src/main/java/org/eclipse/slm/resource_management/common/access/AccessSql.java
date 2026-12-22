package org.eclipse.slm.resource_management.common.access;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessLevel;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

/**
 * The access check of {@link AccessControlService#getAccessibleObjectIds(UserContext, String, AccessMode)} as an SQL
 * condition, for queries over many objects: the database filters with a subquery on the policy tables instead of
 * getting thousands of ids as parameters. The semantics must stay the same as there (checked by a test).
 */
public final class AccessSql {

    private AccessSql() {
    }

    /**
     * Condition that is true for the objects the user may access in the given mode. Adds its parameters to
     * {@code parameters}, prefixed with the object type.
     *
     * @param idColumn column with the id of the object, e.g. {@code r.uuid} (never user input)
     */
    public static String condition(UserContext userContext, String objectType, AccessMode mode, String idColumn,
                                   MapSqlParameterSource parameters) {
        if (userContext.isAdmin() || (userContext.isSystem() && mode != AccessMode.WRITE)) {
            return "1 = 1";
        }
        var subjects = userContext.getSubjects();
        if (subjects.isEmpty()) {
            return "1 = 0";
        }
        parameters.addValue(objectType + "_type", objectType);
        parameters.addValue(objectType + "_subjects", subjects);
        parameters.addValue(objectType + "_levels", AccessLevel.allowing(mode).stream().map(Enum::name).toList());
        return idColumn + " IN (SELECT po.object_id FROM policy_objects po"
                + " JOIN policy_subjects ps ON ps.policy_id = po.policy_id"
                + " JOIN access_control_policy p ON p.uuid = po.policy_id"
                + " WHERE po.object_type = :" + objectType + "_type AND ps.subject IN (:" + objectType + "_subjects)"
                + " AND (p.access_level IN (:" + objectType + "_levels) OR p.access_level IS NULL))";
    }
}
