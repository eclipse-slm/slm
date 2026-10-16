package org.eclipse.slm.ansible_service.service.app.launcher;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RunnerEventParserTest {

    private final RunnerEventParser parser = new RunnerEventParser();

    @Test
    void parsesTaskEvent() {
        var line = "{\"uuid\":\"u1\",\"counter\":7,\"event\":\"runner_on_ok\",\"stdout\":\"ok: [10.0.0.5]\","
                + "\"created\":\"2026-10-15T10:00:00.123456+00:00\","
                + "\"event_data\":{\"host\":\"10.0.0.5\",\"task\":\"ping\"}}";

        var event = parser.parseLine(line).orElseThrow();

        assertThat(event.counter()).isEqualTo(7);
        assertThat(event.event()).isEqualTo("runner_on_ok");
        assertThat(event.host()).isEqualTo("10.0.0.5");
        assertThat(event.task()).isEqualTo("ping");
        assertThat(event.failed()).isFalse();
        assertThat(event.stdout()).isEqualTo("ok: [10.0.0.5]");
        assertThat(event.created()).isNotNull();
    }

    @Test
    void failedAndUnreachableAreFailed() {
        var failed = parser.parseLine("{\"counter\":1,\"event\":\"runner_on_failed\",\"event_data\":{\"ignore_errors\":false}}").orElseThrow();
        var ignored = parser.parseLine("{\"counter\":2,\"event\":\"runner_on_failed\",\"event_data\":{\"ignore_errors\":true}}").orElseThrow();
        var unreachable = parser.parseLine("{\"counter\":3,\"event\":\"runner_on_unreachable\",\"event_data\":{}}").orElseThrow();

        assertThat(failed.failed()).isTrue();
        assertThat(ignored.failed()).isFalse();
        assertThat(unreachable.failed()).isTrue();
    }

    @Test
    void statsEventCarriesArtifactDataAndRecap() {
        var line = "{\"counter\":20,\"event\":\"playbook_on_stats\",\"stdout\":\"PLAY RECAP\",\"event_data\":{"
                + "\"ok\":{\"h1\":2},\"changed\":{\"h1\":1},\"failures\":{},\"dark\":{\"h2\":1},\"skipped\":{},"
                + "\"artifact_data\":{\"vm_ip\":\"10.0.0.42\"}}}";

        var event = parser.parseLine(line).orElseThrow();

        assertThat(event.artifactData()).isEqualTo(Map.of("vm_ip", "10.0.0.42"));
        assertThat(event.recap().get("h1").ok()).isEqualTo(2);
        assertThat(event.recap().get("h1").changed()).isEqualTo(1);
        assertThat(event.recap().get("h2").unreachable()).isEqualTo(1);
    }

    @Test
    void nonJsonLineIsEmpty() {
        assertThat(parser.parseLine("WARNING: something")).isEmpty();
        assertThat(parser.parseLine("")).isEmpty();
        assertThat(parser.parseLine("{\"no_event\":true}")).isEmpty();
    }

    @Test
    void parsesRealSpikeOutput() throws Exception {
        var lines = Files.readAllLines(Path.of("src/test/resources/runner-events/spike.jsonl"));

        var task = parser.parseLine(lines.get(0)).orElseThrow();
        assertThat(task.counter()).isEqualTo(5);
        assertThat(task.event()).isEqualTo("runner_on_ok");
        assertThat(task.host()).isEqualTo("localhost");
        assertThat(task.task()).isEqualTo("say hello");
        assertThat(task.stdout()).contains("hello spike");
        assertThat(task.created()).isNotNull();
        assertThat(task.failed()).isFalse();

        var stats = parser.parseLine(lines.get(1)).orElseThrow();
        assertThat(stats.counter()).isEqualTo(9);
        assertThat(stats.isStats()).isTrue();
        assertThat(stats.artifactData()).isEqualTo(Map.of("vm_ip", "10.0.0.42"));
        assertThat(stats.recap().get("localhost").ok()).isEqualTo(2);
    }
}
