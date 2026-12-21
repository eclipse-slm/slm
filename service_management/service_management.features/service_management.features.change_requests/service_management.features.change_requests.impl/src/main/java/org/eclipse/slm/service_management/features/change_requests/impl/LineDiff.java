package org.eclipse.slm.service_management.features.change_requests.impl;

import java.util.ArrayList;
import java.util.List;

/**
 * Unified line diff (longest common subsequence) of two texts, for the diff the service management builds for a change
 * request. The texts are small (the canonical JSON of a service offering version), so the quadratic table is fine; above
 * {@link #MAX_LINES} lines per side the diff is replaced by a note.
 */
final class LineDiff {

    static final int CONTEXT = 3;
    static final int MAX_LINES = 5000;

    private LineDiff() {
    }

    /** Unified diff from {@code from} to {@code to}; empty string if both are equal. A null text counts as empty. */
    static String unified(String fromLabel, String from, String toLabel, String to) {
        var a = lines(from);
        var b = lines(to);
        if (a.equals(b)) {
            return "";
        }
        var out = new StringBuilder()
                .append("--- ").append(fromLabel).append('\n')
                .append("+++ ").append(toLabel).append('\n');
        if (a.size() > MAX_LINES || b.size() > MAX_LINES) {
            return out.append("@@ content too large for a line diff (").append(a.size()).append(" -> ")
                    .append(b.size()).append(" lines) @@\n").toString();
        }
        var ops = operations(a, b);
        var i = 0;
        while (i < ops.size()) {
            if (ops.get(i).kind == ' ') {
                i++;
                continue;
            }
            // hunk: from CONTEXT lines before the change to CONTEXT lines after the last change that is close enough
            var start = Math.max(0, i - CONTEXT);
            var end = i;
            while (end < ops.size()) {
                if (ops.get(end).kind != ' ') {
                    end++;
                    continue;
                }
                var nextChange = end;
                while (nextChange < ops.size() && ops.get(nextChange).kind == ' ') {
                    nextChange++;
                }
                if (nextChange < ops.size() && nextChange - end <= 2 * CONTEXT) {
                    end = nextChange;
                } else {
                    end = Math.min(ops.size(), end + CONTEXT);
                    break;
                }
            }
            var first = ops.get(start);
            int fromCount = 0, toCount = 0;
            for (var k = start; k < end; k++) {
                if (ops.get(k).kind != '+') fromCount++;
                if (ops.get(k).kind != '-') toCount++;
            }
            out.append("@@ -").append(first.fromLine + (fromCount == 0 ? 0 : 1)).append(',').append(fromCount)
                    .append(" +").append(first.toLine + (toCount == 0 ? 0 : 1)).append(',').append(toCount)
                    .append(" @@\n");
            for (var k = start; k < end; k++) {
                out.append(ops.get(k).kind).append(ops.get(k).text).append('\n');
            }
            i = end;
        }
        return out.toString();
    }

    private record Op(char kind, String text, int fromLine, int toLine) {
    }

    /** Edit script; fromLine/toLine are the 0-based positions in a and b before the operation. */
    private static List<Op> operations(List<String> a, List<String> b) {
        var lcs = new int[a.size() + 1][b.size() + 1];
        for (var i = a.size() - 1; i >= 0; i--) {
            for (var j = b.size() - 1; j >= 0; j--) {
                lcs[i][j] = a.get(i).equals(b.get(j)) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }
        var ops = new ArrayList<Op>();
        int i = 0, j = 0;
        while (i < a.size() || j < b.size()) {
            if (i < a.size() && j < b.size() && a.get(i).equals(b.get(j))) {
                ops.add(new Op(' ', a.get(i), i, j));
                i++;
                j++;
            } else if (i < a.size() && (j == b.size() || lcs[i + 1][j] >= lcs[i][j + 1])) {
                // removals before additions, as in the usual unified diff
                ops.add(new Op('-', a.get(i), i, j));
                i++;
            } else {
                ops.add(new Op('+', b.get(j), i, j));
                j++;
            }
        }
        return ops;
    }

    private static List<String> lines(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        return List.of(text.replace("\r\n", "\n").split("\n", -1));
    }
}
