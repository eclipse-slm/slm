package org.eclipse.slm.service_management.service.app;

import org.eclipse.slm.service_management.features.change_requests.api.spi.AgentRecognizer;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalPolicyEvaluator;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalValidity;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApproverResolver;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestExecutions;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestProposals;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestQueries;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceTargets;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceVersionHistory;
import org.eclipse.slm.service_management.features.change_requests.api.spi.VersionContentHash;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The service ports of the change requests (SPI) have implementations among the components the application scans: the
 * ones that are used as a single bean exactly one (none silently disables a function, two break the lookup), the
 * others at least one. A full context start would need the whole environment (database, broker, Keycloak, ...).
 */
class ChangeRequestSpiImplementationsTest {

    private static List<String> implementationsOf(Class<?> spi) throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(true);
        var result = new java.util.ArrayList<String>();
        for (var candidate : scanner.findCandidateComponents("org.eclipse.slm.service_management")) {
            if (spi.isAssignableFrom(Class.forName(candidate.getBeanClassName()))) {
                result.add(candidate.getBeanClassName());
            }
        }
        return result;
    }

    @ParameterizedTest
    @ValueSource(classes = {ApproverResolver.class, AgentRecognizer.class, ChangeRequestCompletion.class,
            ChangeRequestExecutions.class, ChangeRequestProposals.class, ChangeRequestQueries.class,
            ServiceInstanceTargets.class, ServiceInstanceVersionHistory.class, VersionContentHash.class})
    void singleBeanSpisHaveExactlyOneImplementation(Class<?> spi) throws Exception {
        assertThat(implementationsOf(spi)).as(spi.getSimpleName()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(classes = {ApprovalPolicyEvaluator.class, ApprovalValidity.class, ChangeRequestActionHandler.class})
    void multiBeanSpisHaveImplementations(Class<?> spi) throws Exception {
        assertThat(implementationsOf(spi)).as(spi.getSimpleName()).isNotEmpty();
    }
}
