package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A range of versions, e.g. {@code >=1.2.0 <2.0.0}.
 *
 * <p>Syntax: comparators separated by whitespace must all match, alternatives are separated by {@code ||}
 * ({@code >=1.0 <2.0 || >=3.0}). A comparator is an operator ({@code >=}, {@code >}, {@code <=}, {@code <},
 * {@code =}; none means {@code =}) followed by a version. An empty range or {@code *} matches every version.
 *
 * <p>Versions are compared semver-like by {@link #VERSION_COMPARATOR}: a leading {@code v} is ignored, the
 * dot-separated parts are compared numerically (missing parts count as 0, so {@code 1.2} equals {@code 1.2.0}),
 * a version with pre-release ({@code 1.0.0-rc.1}) is lower than the release, build metadata ({@code +abc}) is ignored.
 */
public final class VersionRange {

    /** Semver-like comparison of version strings, see the class description. */
    public static final Comparator<String> VERSION_COMPARATOR = VersionRange::compareVersions;

    private static final Pattern COMPARATOR_PATTERN = Pattern.compile("(>=|<=|>|<|=)?\\s*([^\\s<>=|]+)");

    private enum Operator { GE, GT, LE, LT, EQ }

    private record Comparison(Operator operator, String version) {
        boolean matches(String candidate) {
            int c = compareVersions(candidate, version);
            return switch (operator) {
                case GE -> c >= 0;
                case GT -> c > 0;
                case LE -> c <= 0;
                case LT -> c < 0;
                case EQ -> c == 0;
            };
        }
    }

    private final String expression;

    /** Alternatives (OR) of comparator sets (AND). No alternatives: every version matches. */
    private final List<List<Comparison>> alternatives;

    private VersionRange(String expression, List<List<Comparison>> alternatives) {
        this.expression = expression;
        this.alternatives = alternatives;
    }

    /**
     * Parses a range.
     *
     * @throws IllegalArgumentException if the range is not valid
     */
    public static VersionRange parse(String expression) {
        var trimmed = expression == null ? "" : expression.trim();
        if (trimmed.isEmpty() || trimmed.equals("*")) {
            return new VersionRange(trimmed, Collections.emptyList());
        }

        var alternatives = new ArrayList<List<Comparison>>();
        for (var alternative : trimmed.split("\\|\\|", -1)) {
            var text = alternative.trim();
            if (text.isEmpty()) {
                throw new IllegalArgumentException("Invalid version range '" + expression + "': empty alternative");
            }
            var comparisons = new ArrayList<Comparison>();
            var matcher = COMPARATOR_PATTERN.matcher(text);
            int position = 0;
            while (position < text.length()) {
                if (Character.isWhitespace(text.charAt(position))) {
                    position++;
                    continue;
                }
                if (!matcher.find(position) || matcher.start() != position) {
                    throw new IllegalArgumentException("Invalid version range '" + expression + "' at '"
                            + text.substring(position) + "'");
                }
                var version = matcher.group(2);
                if (version.equals("*")) {
                    // ">=*" etc. make no sense, a plain "*" inside a set matches everything
                    if (matcher.group(1) != null) {
                        throw new IllegalArgumentException("Invalid version range '" + expression + "': operator before '*'");
                    }
                } else {
                    if (!Character.isLetterOrDigit(version.charAt(0))) {
                        throw new IllegalArgumentException("Invalid version '" + version + "' in version range '" + expression + "'");
                    }
                    comparisons.add(new Comparison(operatorOf(matcher.group(1)), version));
                }
                position = matcher.end();
            }
            alternatives.add(comparisons);
        }

        return new VersionRange(trimmed, alternatives);
    }

    /** Whether the range is valid, see {@link #parse(String)}. */
    public static boolean isValid(String expression) {
        try {
            parse(expression);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public boolean matches(String version) {
        if (alternatives.isEmpty()) {
            return true;
        }
        if (version == null || version.isBlank()) {
            return false;
        }
        for (var comparisons : alternatives) {
            if (comparisons.stream().allMatch(c -> c.matches(version.trim()))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return expression.isEmpty() ? "*" : expression;
    }

    private static Operator operatorOf(String symbol) {
        if (symbol == null) {
            return Operator.EQ;
        }
        return switch (symbol) {
            case ">=" -> Operator.GE;
            case ">" -> Operator.GT;
            case "<=" -> Operator.LE;
            case "<" -> Operator.LT;
            default -> Operator.EQ;
        };
    }

    /** Compares two versions semver-like, see the class description. */
    public static int compareVersions(String a, String b) {
        var va = split(a);
        var vb = split(b);

        int c = compareIdentifiers(va[0], vb[0], true);
        if (c != 0) {
            return c;
        }
        // A version without pre-release is higher than one with pre-release
        if (va[1].isEmpty() || vb[1].isEmpty()) {
            return Boolean.compare(va[1].isEmpty(), vb[1].isEmpty());
        }
        return compareIdentifiers(va[1], vb[1], false);
    }

    /** [release, pre-release] of a version, without leading "v" and build metadata. */
    private static String[] split(String version) {
        var v = version == null ? "" : version.trim();
        if (v.length() > 1 && (v.charAt(0) == 'v' || v.charAt(0) == 'V') && Character.isDigit(v.charAt(1))) {
            v = v.substring(1);
        }
        int plus = v.indexOf('+');
        if (plus >= 0) {
            v = v.substring(0, plus);
        }
        int dash = v.indexOf('-');
        if (dash >= 0) {
            return new String[]{v.substring(0, dash), v.substring(dash + 1)};
        }
        return new String[]{v, ""};
    }

    /**
     * Compares dot-separated identifiers: numeric ones numerically, others lexically, numeric lower than
     * non-numeric. With {@code padWithZero} missing identifiers count as 0, otherwise the shorter list is lower.
     */
    private static int compareIdentifiers(String a, String b, boolean padWithZero) {
        var pa = a.isEmpty() ? new String[0] : a.split("\\.");
        var pb = b.isEmpty() ? new String[0] : b.split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            if (!padWithZero && (i >= pa.length || i >= pb.length)) {
                return Integer.compare(pa.length, pb.length);
            }
            var x = i < pa.length ? pa[i] : "0";
            var y = i < pb.length ? pb[i] : "0";
            boolean xNumeric = isNumeric(x);
            boolean yNumeric = isNumeric(y);
            int c;
            if (xNumeric && yNumeric) {
                c = compareNumeric(x, y);
            } else if (xNumeric != yNumeric) {
                c = xNumeric ? -1 : 1;
            } else {
                c = x.compareTo(y);
            }
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    private static boolean isNumeric(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static int compareNumeric(String x, String y) {
        var a = x.replaceFirst("^0+(?=.)", "");
        var b = y.replaceFirst("^0+(?=.)", "");
        if (a.length() != b.length()) {
            return Integer.compare(a.length(), b.length());
        }
        return a.compareTo(b);
    }
}
