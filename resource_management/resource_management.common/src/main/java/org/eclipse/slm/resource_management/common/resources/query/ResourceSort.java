package org.eclipse.slm.resource_management.common.resources.query;

/**
 * Sort orders of the device list. Names and versions are sorted naturally (2 before 10), IP addresses by value, locations by
 * their path.
 */
public enum ResourceSort {
    hostname("NATURAL_SORT_KEY(r.hostname)"),
    ip("INET6_ATON(r.ip)"),
    product("d.product"),
    firmwareVersion("NATURAL_SORT_KEY(r.firmware_version)"),
    location("l.path");

    private final String expression;

    ResourceSort(String expression) {
        this.expression = expression;
    }

    /** Resources without the value come last in both directions; the id makes the order unique for paging. */
    String orderBy(SortDirection direction) {
        return " ORDER BY " + this.expression + " IS NULL, " + this.expression + " " + direction
                + ", NATURAL_SORT_KEY(r.hostname), r.uuid";
    }
}
