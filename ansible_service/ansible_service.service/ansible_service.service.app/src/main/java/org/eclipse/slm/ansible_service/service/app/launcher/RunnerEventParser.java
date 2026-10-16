package org.eclipse.slm.ansible_service.service.app.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.model.HostRecap;

import java.time.OffsetDateTime;
import java.time.Instant;
import java.util.*;

/** Parses one line of `ansible-runner run -j` output. */
public class RunnerEventParser {

    private static final ObjectMapper JSON = new ObjectMapper();

    public Optional<RunnerEvent> parseLine(String line) {
        if (line == null || !line.startsWith("{")) {
            return Optional.empty();
        }
        JsonNode node;
        try {
            node = JSON.readTree(line);
        } catch (Exception e) {
            return Optional.empty();
        }
        if (!node.hasNonNull("event")) {
            return Optional.empty();
        }
        var event = node.get("event").asText();
        var data = node.path("event_data");
        var failed = ("runner_on_failed".equals(event) && !data.path("ignore_errors").asBoolean(false))
                || "runner_on_unreachable".equals(event);

        Map<String, Object> artifactData = null;
        Map<String, HostRecap> recap = null;
        if ("playbook_on_stats".equals(event)) {
            artifactData = data.has("artifact_data") ? JSON.convertValue(data.get("artifact_data"), Map.class) : Map.of();
            recap = recap(data);
        }

        return Optional.of(new RunnerEvent(
                node.path("counter").asInt(),
                event,
                textOrNull(data, "host"),
                textOrNull(data, "task"),
                failed,
                node.path("stdout").asText(""),
                parseInstant(node.path("created").asText(null)),
                artifactData,
                recap));
    }

    private static Map<String, HostRecap> recap(JsonNode data) {
        var hosts = new TreeSet<String>();
        for (var key : List.of("ok", "changed", "failures", "dark", "skipped")) {
            data.path(key).fieldNames().forEachRemaining(hosts::add);
        }
        var result = new LinkedHashMap<String, HostRecap>();
        for (var host : hosts) {
            result.put(host, new HostRecap(
                    data.path("ok").path(host).asInt(0),
                    data.path("changed").path(host).asInt(0),
                    data.path("failures").path(host).asInt(0),
                    data.path("dark").path(host).asInt(0),
                    data.path("skipped").path(host).asInt(0)));
        }
        return result;
    }

    private static String textOrNull(JsonNode node, String field) {
        var value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }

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
