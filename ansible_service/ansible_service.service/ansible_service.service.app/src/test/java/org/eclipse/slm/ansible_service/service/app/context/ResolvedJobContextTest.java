package org.eclipse.slm.ansible_service.service.app.context;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResolvedJobContextTest {

    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private static ResolvedHost host() {
        return new ResolvedHost("10.0.0.5", ID, List.of("ssh"), "ssh", 22, "ubuntu", "hostPw!1",
                "-----BEGIN KEY-----\nsecretkeymaterial\n-----END KEY-----\n", false);
    }

    @Test
    void hostToStringRedactsPasswordAndPrivateKey() {
        var s = host().toString();

        assertThat(s).contains("10.0.0.5").contains("ubuntu").contains("ssh")
                .doesNotContain("hostPw!1").doesNotContain("secretkeymaterial").doesNotContain("BEGIN KEY");
    }

    @Test
    void hostToStringShowsNullSecretsAsNull() {
        var s = new ResolvedHost("h", null, List.of(), "ssh", 22, "u", null, null, false).toString();

        assertThat(s).contains("password=null").contains("privateKey=null");
    }

    @Test
    void contextToStringRedactsSecretsAndPrintsKeysOnly() {
        var ctx = new ResolvedJobContext(List.of(ID), "svc", ID, Map.of("metaKey", "metaValue"), List.of(host()),
                Map.of("capKey", "capSecretValue"), Map.of("ref", Map.of("refKey", "refSecretValue")),
                Map.of("varKey", "secretVarValue"), Map.of("plainVar", "plainValue"), "repoUser", "repoSecretPw");

        var s = ctx.toString();

        assertThat(s).contains("capKey").contains("refKey").contains("ref").contains("varKey").contains("svc")
                .contains("repoUser")
                .doesNotContain("capSecretValue").doesNotContain("refSecretValue").doesNotContain("secretVarValue")
                .doesNotContain("repoSecretPw").doesNotContain("hostPw!1").doesNotContain("secretkeymaterial");
    }

    @Test
    void nullCollectionsAreNormalisedToEmpty() {
        var ctx = new ResolvedJobContext(List.of(ID), "svc", null, null, null, null, null, null, null, null, null);

        assertThat(ctx.hosts()).isEmpty();
        assertThat(ctx.capabilitySecrets()).isEmpty();
        assertThat(ctx.secretRefs()).isEmpty();
        assertThat(ctx.secretVars()).isEmpty();
        assertThat(ctx.vars()).isEmpty();
        assertThat(ctx.serviceMeta()).isEmpty();
        assertThat(ctx.allSecretValues()).isEmpty();
        assertThat(ctx.toString()).contains("svc");
    }

    @Test
    void collectionsAreImmutableCopies() {
        var vars = new HashMap<String, Object>();
        vars.put("a", null);
        var hosts = new ArrayList<>(List.of(host()));
        var ctx = new ResolvedJobContext(List.of(ID), "svc", null, Map.of(), hosts, Map.of(), Map.of(), Map.of(), vars, null, null);
        hosts.clear();
        vars.put("b", 1);

        assertThat(ctx.hosts()).hasSize(1);
        assertThat(ctx.vars()).containsOnlyKeys("a");
        assertThatThrownBy(() -> ctx.vars().put("c", 2)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ctx.hosts().add(host())).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void allSecretValuesSkipsNulls() {
        var secretVars = new HashMap<String, String>();
        secretVars.put("x", null);
        secretVars.put("y", "secretY");
        var refInner = new HashMap<String, String>();
        refInner.put("k", null);
        var ctx = new ResolvedJobContext(List.of(ID), "svc", null, null,
                List.of(new ResolvedHost("h", null, List.of(), "ssh", 22, "u", null, null, false)),
                null, Map.of("r", refInner), secretVars, null, null, null);

        assertThat(ctx.allSecretValues()).containsExactly("secretY");
    }
}
