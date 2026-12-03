package org.eclipse.slm.resource_management.service.initializer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Rewrites repository URLs of init references, e.g. to a git mirror in air-gapped installations. Rules have the form
 * {@code <prefix>=<replacement>}; the longest matching prefix wins, URLs without a matching prefix stay unchanged.
 */
public final class RepositoryUrlRewriter {

    private final Map<String, String> rules = new LinkedHashMap<>();

    public RepositoryUrlRewriter(List<String> rules) {
        if (rules == null) {
            return;
        }
        for (var rule : rules) {
            if (rule == null || rule.isBlank()) {
                continue;
            }
            var separator = rule.indexOf('=');
            if (separator <= 0) {
                throw new IllegalArgumentException("Invalid repository URL rewrite '" + rule
                        + "', expected <prefix>=<replacement>");
            }
            this.rules.put(rule.substring(0, separator).trim(), rule.substring(separator + 1).trim());
        }
    }

    public String rewrite(String url) {
        String bestPrefix = null;
        for (var prefix : rules.keySet()) {
            if (url.startsWith(prefix) && (bestPrefix == null || prefix.length() > bestPrefix.length())) {
                bestPrefix = prefix;
            }
        }
        return bestPrefix == null ? url : rules.get(bestPrefix) + url.substring(bestPrefix.length());
    }

    public boolean isEmpty() {
        return rules.isEmpty();
    }
}
