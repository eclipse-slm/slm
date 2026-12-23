package org.eclipse.slm.resource_management.common.aas.submodels;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Known AAS submodel templates, offered when a service option of type {@code AAS_SM_TEMPLATE} is defined.
 * The list is empty unless configured, e.g.:
 * <pre>
 * slm:
 *   aas:
 *     submodel-templates:
 *       - name: Camera
 *         semantic-id: https://example.org/templates/camera
 * </pre>
 */
@Component
@ConfigurationProperties(prefix = "slm.aas")
public class SubmodelTemplatesProperties {

    private List<Entry> submodelTemplates = new ArrayList<>();

    public List<Entry> getSubmodelTemplates() {
        return submodelTemplates;
    }

    public void setSubmodelTemplates(List<Entry> submodelTemplates) {
        this.submodelTemplates = submodelTemplates != null ? submodelTemplates : new ArrayList<>();
    }

    public static class Entry {

        private String name;

        private String semanticId;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getSemanticId() {
            return semanticId;
        }

        public void setSemanticId(String semanticId) {
            this.semanticId = semanticId;
        }
    }
}
