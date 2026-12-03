package org.eclipse.slm.ansible_service.service.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {
        "org.eclipse.slm.ansible_service.service.app",
        "org.eclipse.slm.common.parent.service",
        "org.eclipse.slm.common.keycloak",
        "org.eclipse.slm.common.consul",
        "org.eclipse.slm.common.vault",
        "org.eclipse.slm.common.messaging"
})
@EntityScan(basePackages = "org.eclipse.slm.ansible_service.service.app.persistence")
@EnableJpaRepositories(basePackages = "org.eclipse.slm.ansible_service.service.app.persistence")
@EnableDiscoveryClient
@EnableScheduling
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
