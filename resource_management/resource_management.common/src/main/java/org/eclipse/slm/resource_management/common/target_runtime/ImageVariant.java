package org.eclipse.slm.resource_management.common.target_runtime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * One runner image of an Ansible action with the requirements a target has to meet for it, e.g.
 * <pre>{"image": "ghcr.io/org/ee:1.0.0", "requires": {"python": ["2.7", "&gt;=3.6,&lt;3.9"]}}</pre>
 * See {@link ImageSelector} for the meaning of {@code requires}. An entry without requirements fits every profiled
 * target.
 *
 * @param image    the runner image
 * @param requires requirements per fact of the {@link TargetRuntime}; every key has to be met
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ImageVariant(String image, Map<String, List<String>> requires) {

    public ImageVariant {
        requires = requires == null ? Map.of() : Map.copyOf(requires);
    }

    /** A copy with {@code placeholder} in the image replaced by {@code value}. */
    public ImageVariant replaceInImage(String placeholder, String value) {
        if (image == null || !image.contains(placeholder)) {
            return this;
        }
        return new ImageVariant(image.replace(placeholder, value), requires);
    }
}
