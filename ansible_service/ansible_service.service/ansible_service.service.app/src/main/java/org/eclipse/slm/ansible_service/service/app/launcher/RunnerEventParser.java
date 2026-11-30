package org.eclipse.slm.ansible_service.service.app.launcher;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.model.HostRecap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Parses one line of {@code ansible-runner run -j} output.
 *
 * <p>{@link #parseLine(String)} never throws: anything that is not a well-formed runner event (plain log output,
 * malformed JSON, JSON without a numeric {@code counter} or a textual {@code event}) yields {@link Optional#empty()}.
 *
 * <p>An event is considered <em>failed</em> if it is
 * <ul>
 *     <li>{@code runner_on_unreachable}, or</li>
 *     <li>{@code runner_on_failed}, {@code runner_on_async_failed} or {@code runner_item_on_failed} and
 *     {@code event_data.ignore_errors} is not {@code true}.</li>
 * </ul>
 * All other events (including {@code runner_on_ok}, {@code runner_on_skipped} and {@code playbook_on_stats}) are not
 * failed. The overall job result is derived from the stats event / exit code, not from this flag.
 */
public class RunnerEventParser {

    private static final Logger LOG = LoggerFactory.getLogger(RunnerEventParser.class);

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private static final List<String> FAILED_UNLESS_IGNORED =
            List.of("runner_on_failed", "runner_on_async_failed", "runner_item_on_failed");

    private static final List<String> RECAP_KEYS =
            List.of("ok", "changed", "failures", "dark", "skipped", "processed", "rescued", "ignored");

    public Optional<RunnerEvent> parseLine(String line) {
        if (line == null) {
            return Optional.empty();
        }
        var stripped = line.strip();
        if (!stripped.startsWith("{")) {
            return Optional.empty();
        }
        try {
            return parseJson(stripped);
        } catch (Exception e) {
            LOG.debug("Ignoring unparsable ansible-runner output line: {}", e.toString());
            return Optional.empty();
        }
    }

    private Optional<RunnerEvent> parseJson(String line) throws Exception {
        var node = JSON.readTree(line);
        if (node == null || !node.isObject()) {
            return Optional.empty();
        }
        var eventNode = node.get("event");
        var counterNode = node.get("counter");
        if (eventNode == null || !eventNode.isTextual() || counterNode == null || !counterNode.canConvertToInt()
                || !counterNode.isIntegralNumber()) {
            return Optional.empty();
        }
        var event = eventNode.asText();
        var data = node.path("event_data");

        Map<String, Object> artifactData = null;
        Map<String, HostRecap> recap = null;
        if ("playbook_on_stats".equals(event)) {
            var artifactNode = data.path("artifact_data");
            artifactData = artifactNode.isObject() ? JSON.convertValue(artifactNode, MAP_TYPE) : Map.of();
            recap = recap(data);
        }

        return Optional.of(new RunnerEvent(
                counterNode.asInt(),
                event,
                textOrNull(data, "host"),
                textOrNull(data, "task"),
                isFailed(event, data),
                node.path("stdout").asText(""),
                parseInstant(textOrNull(node, "created")),
                artifactData,
                recap));
    }

    private static boolean isFailed(String event, JsonNode data) {
        if ("runner_on_unreachable".equals(event)) {
            return true;
        }
        return FAILED_UNLESS_IGNORED.contains(event) && !data.path("ignore_errors").asBoolean(false);
    }

    private static Map<String, HostRecap> recap(JsonNode data) {
        var hosts = new TreeSet<String>();
        for (var key : RECAP_KEYS) {
            var section = data.path(key);
            if (section.isObject()) {
                section.fieldNames().forEachRemaining(hosts::add);
            }
        }
        var result = new LinkedHashMap<String, HostRecap>();
        for (var host : hosts) {
            result.put(host, new HostRecap(
                    data.path("ok").path(host).asInt(0),
                    data.path("changed").path(host).asInt(0),
                    data.path("failures").path(host).asInt(0),
                    data.path("dark").path(host).asInt(0),
                    data.path("skipped").path(host).asInt(0),
                    data.path("rescued").path(host).asInt(0),
                    data.path("ignored").path(host).asInt(0)));
        }
        return result;
    }

    private static String textOrNull(JsonNode node, String field) {
        var value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }

    /** Parses ISO-8601 timestamps; timestamps without offset (ansible-runner default) are interpreted as UTC. */
    private static Instant parseInstant(String value) {
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (Exception e) {
            try {
                return Instant.parse(value.endsWith("Z") ? value : value + "Z");
            } catch (Exception ignored) {
                return null;
            }
        }
    }
}
