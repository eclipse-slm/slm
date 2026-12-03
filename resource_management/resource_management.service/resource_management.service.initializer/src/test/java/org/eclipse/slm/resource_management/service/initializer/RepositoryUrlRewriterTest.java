package org.eclipse.slm.resource_management.service.initializer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RepositoryUrlRewriterTest {

    @Test
    void rewritesLongestMatchingPrefix() {
        var rewriter = new RepositoryUrlRewriter(List.of(
                "https://github.com/=https://git.internal/github/",
                "https://github.com/eclipse-slm/ = https://git.internal/mirror/slm/"));

        assertThat(rewriter.rewrite("https://github.com/eclipse-slm/slm-dc-docker"))
                .isEqualTo("https://git.internal/mirror/slm/slm-dc-docker");
        assertThat(rewriter.rewrite("https://github.com/other/repo")).isEqualTo("https://git.internal/github/other/repo");
        assertThat(rewriter.rewrite("https://gitlab.com/x/y")).isEqualTo("https://gitlab.com/x/y");
    }

    @Test
    void emptyOrBlankRulesRewriteNothing() {
        var rewriter = new RepositoryUrlRewriter(java.util.Arrays.asList("", " ", null));
        assertThat(rewriter.isEmpty()).isTrue();
        assertThat(new RepositoryUrlRewriter(null).rewrite("https://h/r")).isEqualTo("https://h/r");
    }

    @Test
    void rejectsRuleWithoutSeparator() {
        assertThatThrownBy(() -> new RepositoryUrlRewriter(List.of("https://github.com/")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
