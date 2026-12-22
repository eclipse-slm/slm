package org.eclipse.slm.resource_management.common.resources.query;

import org.eclipse.slm.resource_management.common.resources.query.ResourceQueryExtension.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResourceQueryExtensionTest {

    private static ResourceQueryExtension extension(String alias, String sort, String filter) {
        return new ResourceQueryExtension(alias, "ratings", Map.of(sort, alias + ".stars"),
                List.of(new Filter(filter, alias + ".grade", List.of("A", "B"))));
    }

    private static void register(ResourceQueryExtension... extensions) {
        var beans = new StaticListableBeanFactory();
        for (var i = 0; i < extensions.length; i++) {
            beans.addBean("extension" + i, extensions[i]);
        }
        new ResourceQueryExtensions(beans.getBeanProvider(ResourceQueryExtension.class));
    }

    @Test
    void namesMustBeUnique() {
        assertThatCode(() -> register()).doesNotThrowAnyException();
        assertThatCode(() -> register(extension("a", "s1", "f1"), extension("b", "s2", "f2"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> register(extension("a", "s1", "f1"), extension("a", "s2", "f2"))).hasMessageContaining("'a'");
        assertThatThrownBy(() -> register(extension("a", "s1", "f1"), extension("b", "s1", "f2"))).hasMessageContaining("'s1'");
        assertThatThrownBy(() -> register(extension("a", "s1", "f1"), extension("b", "s2", "f1"))).hasMessageContaining("'f1'");
        assertThatThrownBy(() -> register(extension("a", "hostname", "f1"))).hasMessageContaining("'hostname'");
        assertThatThrownBy(() -> register(extension("r", "s1", "f1"))).hasMessageContaining("'r'");
    }

    @Test
    void namesCannotContainSql() {
        assertThatThrownBy(() -> extension("a b", "s", "f")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> extension("a", "s;", "f")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Filter("f", "a.x", List.of("A:B"))).isInstanceOf(IllegalArgumentException.class);
    }
}
