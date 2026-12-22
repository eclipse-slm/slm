package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;
import org.yaml.snakeyaml.resolver.Resolver;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reads the YAML of a compose file into maps, lists and scalars. Anchors, aliases and merge keys are resolved. Plain
 * scalars are typed like docker compose does (YAML 1.2): {@code no}, {@code 22:22} and dates are strings, only
 * {@code true}/{@code false}, numbers and null have a type of their own.
 */
final class DockerComposeYaml {

    private static final int MAX_DEPTH = 100;

    /** Aliases can expand a small file to a huge document. */
    private static final int MAX_NODES = 200_000;

    // Own names: the constants of Resolver would hide them in the subclasses
    private static final Pattern COMPOSE_BOOL = Pattern.compile("^(?:true|True|TRUE|false|False|FALSE)$");
    private static final Pattern COMPOSE_NULL = Pattern.compile("^(?:~|null|Null|NULL| )$");
    private static final Pattern COMPOSE_EMPTY = Pattern.compile("^$");
    private static final Pattern COMPOSE_MERGE = Pattern.compile("^(?:<<)$");
    private static final Pattern COMPOSE_INT = Pattern.compile("^(?:[-+]?(?:0|[1-9][0-9]*)|[-+]?0[0-7]+|0x[0-9a-fA-F]+)$");
    private static final Pattern COMPOSE_FLOAT = Pattern.compile(
            "^[-+]?(?:[0-9]+\\.[0-9]*(?:[eE][-+]?[0-9]+)?|\\.[0-9]+(?:[eE][-+]?[0-9]+)?)$");

    private DockerComposeYaml() {
    }

    /** The document with typed scalars. */
    static Map<String, Object> load(String yaml) {
        return load(yaml, new TypedResolver());
    }

    /** The document with every scalar as written in the file, e.g. {@code 0022} for an environment variable. */
    static Map<String, Object> loadAsText(String yaml) {
        return load(yaml, new TextResolver());
    }

    private static Map<String, Object> load(String yaml, Resolver resolver) {
        var loaderOptions = new LoaderOptions();
        loaderOptions.setAllowDuplicateKeys(false);
        var dumperOptions = new DumperOptions();
        Object document;
        try {
            document = new Yaml(new SafeConstructor(loaderOptions), new Representer(dumperOptions), dumperOptions,
                    loaderOptions, resolver).load(yaml);
        } catch (MarkedYAMLException e) {
            // Not e.getMessage() and no cause: they quote the lines of the file
            var mark = e.getProblemMark();
            throw new InvalidDockerComposeFileException("The compose file is no valid YAML"
                    + (mark == null ? "" : " (line " + (mark.getLine() + 1) + ", column " + (mark.getColumn() + 1) + ")"));
        } catch (YAMLException | NumberFormatException e) {
            throw new InvalidDockerComposeFileException("The compose file is no valid YAML");
        }
        if (!(document instanceof Map<?, ?> map)) {
            throw new InvalidDockerComposeFileException("The compose file is empty or no YAML mapping");
        }
        return copyMap(map, 0, new int[1]);
    }

    private static Map<String, Object> copyMap(Map<?, ?> map, int depth, int[] nodes) {
        var result = new LinkedHashMap<String, Object>();
        map.forEach((key, value) -> result.put(String.valueOf(key), copy(value, depth + 1, nodes)));
        return result;
    }

    /** Own copy of every node (nodes behind an alias are shared) with strings as keys. */
    private static Object copy(Object value, int depth, int[] nodes) {
        if (depth > MAX_DEPTH || ++nodes[0] > MAX_NODES) {
            throw new InvalidDockerComposeFileException("The compose file is nested too deeply or too large");
        }
        if (value instanceof Map<?, ?> map) {
            return copyMap(map, depth, nodes);
        }
        if (value instanceof List<?> list) {
            var result = new ArrayList<Object>(list.size());
            list.forEach(element -> result.add(copy(element, depth + 1, nodes)));
            return result;
        }
        return value;
    }

    private static final class TypedResolver extends Resolver {
        @Override
        protected void addImplicitResolvers() {
            this.addImplicitResolver(Tag.BOOL, COMPOSE_BOOL, "tTfF");
            this.addImplicitResolver(Tag.INT, COMPOSE_INT, "-+0123456789");
            this.addImplicitResolver(Tag.FLOAT, COMPOSE_FLOAT, "-+0123456789.");
            this.addImplicitResolver(Tag.MERGE, COMPOSE_MERGE, "<");
            this.addImplicitResolver(Tag.NULL, COMPOSE_NULL, "~nN\0");
            this.addImplicitResolver(Tag.NULL, COMPOSE_EMPTY, null);
        }
    }

    private static final class TextResolver extends Resolver {
        @Override
        protected void addImplicitResolvers() {
            this.addImplicitResolver(Tag.MERGE, COMPOSE_MERGE, "<");
        }
    }
}
