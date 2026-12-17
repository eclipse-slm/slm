package org.eclipse.slm.service_management.service.app;

import org.eclipse.slm.service_management.features.service_offerings.impl.DTOConfig;

import jakarta.transaction.Transactional;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.transaction.annotation.EnableTransactionManagement;

@SpringBootApplication(scanBasePackages = {
        "org.eclipse.slm.service_management",
        "org.eclipse.slm.service_management.features.service_deployment",
        "org.eclipse.slm.service_management.features.service_offerings",
        "org.eclipse.slm.service_management.features.autonomy_policies",
        "org.eclipse.slm.notification_service.messaging",
        "org.eclipse.slm.resource_management.service.client",
        // AnsibleJobSubmitter and the shared job event listener/dispatcher (RabbitMQ connection factory and template
        // come from Spring Boot's RabbitAutoConfiguration, spring.rabbitmq from the Consul config)
        "org.eclipse.slm.ansible_service.service.client",
        "org.eclipse.slm.aas.clients",
        "org.eclipse.slm.common.access",
        "org.eclipse.slm.consul",
        "org.eclipse.slm.common.keycloak",
        "org.eclipse.slm.common.minio",
        "org.eclipse.slm.common.model",
        "org.eclipse.slm.common.parent",
        "org.eclipse.slm.common.utils",
        "org.eclipse.slm.vault",
        "org.eclipse.slm.common.parent.service"
})
@EntityScan(basePackages = {
        "org.eclipse.slm.service_management.common",
        "org.eclipse.slm.service_management.features.service_offerings",
        "org.eclipse.slm.service_management.features.service_deployment",
        "org.eclipse.slm.service_management.features.service_rollouts",
        "org.eclipse.slm.service_management.features.autonomy_policies",
        "org.eclipse.slm.service_management.features.change_requests",
        "org.eclipse.slm.common.access"
})
@EnableJpaRepositories(basePackages = {
        "org.eclipse.slm.service_management",
        "org.eclipse.slm.common.access"
})
@EnableAsync
@EnableTransactionManagement
@EnableConfigurationProperties
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void init() {
        DTOConfig.configureModelMapper();
    }

    @Bean
    public CommandLineRunner commandLineRunner(ApplicationContext ctx) {
        return args -> {
        };
    }

}

