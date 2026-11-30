package org.eclipse.slm.notification_service.service.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = {
        "org.eclipse.slm.notification_service",
        "org.eclipse.slm.notification_service.communication.websocket",
        "org.eclipse.slm.common.parent.service",
        "org.eclipse.slm.common.parent.client",
        "org.eclipse.slm.resource_management.service.client",
        "org.eclipse.slm.awx.client",
        "org.eclipse.slm.common.consul",
        "org.eclipse.slm.common.keycloak",
    }
)
@EntityScan(basePackages = { "org.eclipse.slm.notification_service.model" })
@EnableJpaRepositories(basePackages = "org.eclipse.slm.notification_service.persistence")
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
