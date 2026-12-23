package org.eclipse.slm.resource_management.common.resources.query;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Further sort orders and filters of the device query. A module that keeps its own searchable values per device
 * contributes them as a bean of this type; the query, the facets and the ids then support them like the built-in ones.
 * An extension only narrows and orders the devices, the access rules always apply as well.
 *
 * <p>The table is joined only when a request needs it. All texts become part of the SQL statements, so they must be
 * constants of the module and never user input.
 *
 * @param alias   name of the table in the expressions, unique among all extensions
 * @param table   table with the values; its primary key {@code resource_id} is the id of the device. A device does not
 *                need a row, the expressions then see NULL
 * @param sorts   SQL expression per sort key; devices for which it is NULL come last in both directions
 * @param filters filters with a fixed set of values
 */
public record ResourceQueryExtension(String alias, String table, Map<String, String> sorts, List<Filter> filters) {

    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]*");

    public ResourceQueryExtension {
        requireName(alias);
        requireName(table);
        sorts = Map.copyOf(sorts);
        filters = List.copyOf(filters);
        sorts.keySet().forEach(ResourceQueryExtension::requireName);
    }

    /**
     * @param key        name of the filter in requests, unique among all extensions
     * @param expression SQL expression with the value of a device
     * @param values     the values that can be chosen, in the order of the facet
     */
    public record Filter(String key, String expression, List<String> values) {

        public Filter {
            requireName(key);
            values = List.copyOf(values);
            values.forEach(ResourceQueryExtension::requireName);
        }
    }

    String join() {
        return " LEFT JOIN " + this.table + " " + this.alias + " ON " + this.alias + ".resource_id = r.uuid";
    }

    private static void requireName(String name) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("'" + name + "' must consist of letters, digits and underscores");
        }
    }
}
