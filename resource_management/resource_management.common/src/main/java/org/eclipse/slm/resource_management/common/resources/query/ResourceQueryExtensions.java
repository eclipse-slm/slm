package org.eclipse.slm.resource_management.common.resources.query;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** The sort orders and filters of all {@link ResourceQueryExtension}s, by their keys. */
@Component
public class ResourceQueryExtensions {

    /** Filter of an extension with the extension it belongs to. */
    record ExtensionFilter(ResourceQueryExtension extension, ResourceQueryExtension.Filter filter) {

        String key() {
            return this.filter.key();
        }

        String expression() {
            return "(" + this.filter.expression() + ")";
        }
    }

    private final Map<String, ResourceQueryExtension> sorts = new LinkedHashMap<>();
    private final Map<String, ExtensionFilter> filters = new LinkedHashMap<>();

    public ResourceQueryExtensions(ObjectProvider<ResourceQueryExtension> extensions) {
        var builtIn = Arrays.stream(ResourceSort.values()).map(Enum::name).collect(Collectors.toSet());
        // Aliases of the tables of the query itself
        var aliases = new HashSet<>(Set.of("r", "d", "l", "c", "p", "cs", "po", "ps"));
        extensions.orderedStream().forEach(extension -> {
            requireNew(aliases.add(extension.alias().toLowerCase()), extension.alias());
            extension.sorts().keySet().forEach(key ->
                    requireNew(!builtIn.contains(key) && this.sorts.put(key, extension) == null, key));
            extension.filters().forEach(filter ->
                    requireNew(this.filters.put(filter.key(), new ExtensionFilter(extension, filter)) == null, filter.key()));
        });
    }

    private static void requireNew(boolean isNew, String name) {
        if (!isNew) {
            throw new IllegalStateException("The name '" + name + "' of a resource query extension is already used");
        }
    }

    Collection<ExtensionFilter> filters() {
        return this.filters.values();
    }

    /** The chosen filters; unknown ones and unknown values are an error of the request, not ignored. */
    List<ExtensionFilter> filtersOf(ResourceFilter filter) {
        return filter.extensions().entrySet().stream().map(entry -> {
            var chosen = this.filters.get(entry.getKey());
            if (chosen == null || !chosen.filter().values().contains(entry.getValue())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Unknown filter '" + entry.getKey() + ":" + entry.getValue() + "'");
            }
            return chosen;
        }).toList();
    }

    /** A sort order: the tables it needs besides the ones of the query, and the expression. */
    record Order(String join, ResourceQueryExtension extension, String expression) {
    }

    Order order(String sort) {
        for (var builtIn : ResourceSort.values()) {
            if (builtIn.name().equals(sort)) {
                return new Order(builtIn.join(), null, builtIn.expression());
            }
        }
        var extension = this.sorts.get(sort);
        if (extension == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown sort order '" + sort + "'");
        }
        return new Order("", extension, "(" + extension.sorts().get(sort) + ")");
    }
}
