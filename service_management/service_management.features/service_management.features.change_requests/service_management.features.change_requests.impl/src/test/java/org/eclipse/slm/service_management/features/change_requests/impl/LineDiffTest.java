package org.eclipse.slm.service_management.features.change_requests.impl;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LineDiffTest {

    @Test
    void equalTextsHaveNoDiff() {
        assertThat(LineDiff.unified("a", "x\ny", "b", "x\ny")).isEmpty();
    }

    @Test
    void changedLineIsShownWithContext() {
        var from = String.join("\n", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
        var to = from.replace("5", "five");
        assertThat(LineDiff.unified("version a", from, "version b", to)).isEqualTo("""
                --- version a
                +++ version b
                @@ -2,7 +2,7 @@
                 2
                 3
                 4
                -5
                +five
                 6
                 7
                 8
                """);
    }

    @Test
    void newContentIsAllAdded() {
        assertThat(LineDiff.unified("/dev/null", null, "version b", "x\ny")).isEqualTo("""
                --- /dev/null
                +++ version b
                @@ -0,0 +1,2 @@
                +x
                +y
                """);
    }

    @Test
    void distantChangesGetSeparateHunks() {
        var lines = new StringBuilder();
        for (var i = 1; i <= 30; i++) {
            lines.append(i).append('\n');
        }
        var from = lines.toString().strip();
        var to = from.replace("\n3\n", "\nthree\n").replace("\n28\n", "\ntwenty-eight\n");
        var diff = LineDiff.unified("a", from, "b", to);
        assertThat(diff.lines().filter(l -> l.startsWith("@@"))).hasSize(2);
        assertThat(diff).contains("-3\n+three\n").contains("-28\n+twenty-eight\n");
    }
}
