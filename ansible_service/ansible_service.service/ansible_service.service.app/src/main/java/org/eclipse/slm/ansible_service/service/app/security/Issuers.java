package org.eclipse.slm.ansible_service.service.app.security;

import java.util.Objects;

/** Normalisation and comparison of OIDC issuer identifiers ({@code iss}). */
public final class Issuers {

    private Issuers() {
    }

    /** Strips a single trailing "/" so "https://kc/realms/a/" and "https://kc/realms/a" compare equal. */
    public static String normalize(String issuer) {
        if (issuer == null) {
            return null;
        }
        return issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
    }

    /** True if both issuers are non-blank and equal after {@link #normalize(String)}. */
    public static boolean same(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) {
            return false;
        }
        return Objects.equals(normalize(a), normalize(b));
    }
}
