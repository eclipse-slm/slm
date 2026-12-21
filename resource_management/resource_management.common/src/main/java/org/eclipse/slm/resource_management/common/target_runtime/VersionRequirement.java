package org.eclipse.slm.resource_management.common.target_runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One entry of a requirement list: clauses separated by commas, all of which have to hold, e.g. {@code >=3.6,<3.9}.
 * A clause is an operator ({@code ==, !=, >=, <=, >, <}) followed by a value, or a value alone, which means
 * {@code ==}.
 *
 * <p>Versions (digits and dots) are compared numerically, missing parts count as 0 ({@code 3.9.1 >= 3.9}).
 * {@code ==} and {@code !=} with a version compare only as many parts as the clause has: {@code 2.7} matches
 * {@code 2.7.18}. Other values compare case-insensitively for equality; ordering operators never match them.
 */
final class VersionRequirement {

    private static final Pattern CLAUSE = Pattern.compile("^(==|!=|>=|<=|>|<)?\\s*(\\S+)$");
    private static final Pattern VERSION = Pattern.compile("^\\d+(\\.\\d+)*$");

    private record Clause(String operator, String value) {
    }

    private final String text;
    private final List<Clause> clauses;

    private VersionRequirement(String text, List<Clause> clauses) {
        this.text = text;
        this.clauses = clauses;
    }

    /**
     * @throws IllegalArgumentException if the entry is empty or a clause is invalid
     */
    static VersionRequirement parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("empty requirement");
        }
        var clauses = new ArrayList<Clause>();
        for (var part : text.split(",")) {
            var matcher = CLAUSE.matcher(part.trim());
            if (!matcher.matches()) {
                throw new IllegalArgumentException("invalid requirement '" + text + "'");
            }
            var operator = matcher.group(1) == null ? "==" : matcher.group(1);
            var value = matcher.group(2);
            if (!operator.equals("==") && !operator.equals("!=") && !isVersion(value)) {
                throw new IllegalArgumentException("'" + operator + "' needs a version in requirement '" + text + "'");
            }
            clauses.add(new Clause(operator, value));
        }
        return new VersionRequirement(text, clauses);
    }

    boolean matches(String actual) {
        if (actual == null || actual.isBlank()) {
            return false;
        }
        var value = actual.trim();
        for (var clause : clauses) {
            if (!matches(clause, value)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(Clause clause, String actual) {
        var bothVersions = isVersion(clause.value()) && isVersion(actual);
        switch (clause.operator()) {
            case "==":
                return bothVersions ? prefixEquals(actual, clause.value()) : actual.equalsIgnoreCase(clause.value());
            case "!=":
                return bothVersions ? !prefixEquals(actual, clause.value()) : !actual.equalsIgnoreCase(clause.value());
            default:
                if (!bothVersions) {
                    return false;
                }
                var cmp = compare(actual, clause.value());
                return switch (clause.operator()) {
                    case ">=" -> cmp >= 0;
                    case "<=" -> cmp <= 0;
                    case ">" -> cmp > 0;
                    case "<" -> cmp < 0;
                    default -> false;
                };
        }
    }

    static boolean isVersion(String value) {
        return value != null && VERSION.matcher(value).matches();
    }

    /** {@code actual} equals {@code expected} in the parts {@code expected} has. */
    private static boolean prefixEquals(String actual, String expected) {
        var a = parts(actual);
        var e = parts(expected);
        for (int i = 0; i < e.length; i++) {
            if ((i < a.length ? a[i] : 0) != e[i]) {
                return false;
            }
        }
        return true;
    }

    static int compare(String left, String right) {
        var l = parts(left);
        var r = parts(right);
        for (int i = 0; i < Math.max(l.length, r.length); i++) {
            var cmp = Long.compare(i < l.length ? l[i] : 0, i < r.length ? r[i] : 0);
            if (cmp != 0) {
                return cmp;
            }
        }
        return 0;
    }

    private static long[] parts(String version) {
        var split = version.split("\\.");
        var result = new long[split.length];
        for (int i = 0; i < split.length; i++) {
            try {
                result[i] = Long.parseLong(split[i]);
            } catch (NumberFormatException e) {
                // digits only (see VERSION), so only an overflow ends up here
                result[i] = Long.MAX_VALUE;
            }
        }
        return result;
    }

    @Override
    public String toString() {
        return text.toLowerCase(Locale.ROOT);
    }
}
