package org.eclipse.slm.ansible_service.service.app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "ansible-service")
public record AnsibleServiceProperties(Jobs jobs, Docker docker, Security security) {

    public record Jobs(
            int parallelism,
            int defaultTimeoutMinutes,
            String defaultImage,
            List<String> allowedImagePrefixes,
            double defaultCpus,
            long defaultMemoryMb,
            int containerUid,
            int containerGid,
            String repoCacheDir
    ) {
    }

    public record Docker(String host, String jobNetwork) {
    }

    public record Security(List<String> allowedCallerClients, List<String> systemClients, String adminRole) {
    }
}
