package org.eclipse.slm.service_management.service.initializer;

import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceOfferingCategory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The initializer reads the service categories through the service management client, which decodes with the
 * JsonMapper of Spring Boot. The initializer then creates every offering in the category with the id it read.
 */
public class ServiceOfferingCategoryJsonTest {

    @Test
    public void readsCategoryIdWithJsonMapperOfSpringBoot() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .run(context -> {
                    var mapper = context.getBean(JsonMapper.class);

                    var category = mapper.readValue("{\"name\":\"Database\",\"id\":7}", ServiceOfferingCategory.class);

                    assertThat(category.getId()).isEqualTo(7L);
                    assertThat(category.getName()).isEqualTo("Database");
                });
    }
}
