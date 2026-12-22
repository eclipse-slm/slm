package org.eclipse.slm.resource_management.common.resources.query;

/**
 * Built-in sort orders of the device list. Names and versions are sorted naturally (2 before 10), IP addresses by value,
 * locations by their path. A {@link ResourceQueryExtension} can add more.
 */
public enum ResourceSort {
    hostname("NATURAL_SORT_KEY(r.hostname)"),
    ip("INET6_ATON(r.ip)"),
    product("d.product"),
    firmwareVersion("NATURAL_SORT_KEY(r.firmware_version)"),
    location("l.path");

    /** Sort key of each location: the names from the top level location down to it. */
    private static final String LOCATION_PATHS = " LEFT JOIN (WITH RECURSIVE paths AS ("
            + "SELECT uuid, CAST(NATURAL_SORT_KEY(name) AS CHAR(2000)) AS path FROM location WHERE parent_id IS NULL"
            + " UNION ALL SELECT c.uuid, LEFT(CONCAT(p.path, ' / ', NATURAL_SORT_KEY(c.name)), 2000)"
            + " FROM location c JOIN paths p ON c.parent_id = p.uuid) SELECT uuid, path FROM paths) l ON l.uuid = r.location_id";

    private final String expression;

    ResourceSort(String expression) {
        this.expression = expression;
    }

    String expression() {
        return this.expression;
    }

    String join() {
        return this == location ? LOCATION_PATHS : "";
    }
}
