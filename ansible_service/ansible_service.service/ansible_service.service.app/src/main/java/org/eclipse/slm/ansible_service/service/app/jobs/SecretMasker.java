package org.eclipse.slm.ansible_service.service.app.jobs;

import java.util.*;

/** Replaces known secret values in log output, events and artifact data. */
public class SecretMasker {

    static final String MASK = "********";
    private static final int MIN_SECRET_LENGTH = 4;

    private final List<String> secrets;

    public SecretMasker(Collection<String> secrets) {
        this.secrets = secrets.stream()
                .filter(Objects::nonNull)
                .filter(s -> s.trim().length() >= MIN_SECRET_LENGTH)
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
    }

    public static SecretMasker none() {
        return new SecretMasker(List.of());
    }

    public String mask(String text) {
        if (text == null) {
            return null;
        }
        var result = text;
        for (var secret : this.secrets) {
            result = result.replace(secret, MASK);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> maskMap(Map<String, Object> map) {
        if (map == null) {
            return null;
        }
        var result = new LinkedHashMap<String, Object>();
        map.forEach((k, v) -> result.put(k, maskValue(v)));
        return result;
    }

    @SuppressWarnings("unchecked")
    private Object maskValue(Object value) {
        if (value instanceof String s) {
            return mask(s);
        }
        if (value instanceof Map<?, ?> m) {
            return maskMap((Map<String, Object>) m);
        }
        if (value instanceof List<?> l) {
            return l.stream().map(this::maskValue).toList();
        }
        return value;
    }
}
