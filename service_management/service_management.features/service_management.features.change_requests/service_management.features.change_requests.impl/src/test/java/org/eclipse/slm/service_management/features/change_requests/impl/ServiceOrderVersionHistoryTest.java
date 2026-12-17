package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceVersionHistory.RanVersion;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ServiceOrderVersionHistoryTest {

    private final UUID v1 = UUID.randomUUID();
    private final UUID v2 = UUID.randomUUID();
    private final UUID v3 = UUID.randomUUID();
    private final List<ServiceOrder> orders = new ArrayList<>();

    private ServiceOrder order(UUID version, ServiceOrderType type, ServiceOrderResult result, String hash) {
        var order = new ServiceOrder(UUID.randomUUID());
        order.setCreated(new Date(1_000_000L * (orders.size() + 1)));
        order.setServiceOfferingVersionId(version);
        order.setType(type);
        order.setServiceOrderResult(result);
        order.setContentHash(hash);
        orders.add(order);
        return order;
    }

    @Test
    void previousVersionFirstThenOlderOnesWithoutTheCurrent() {
        order(v1, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL, "h1");
        order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h2");
        order(v3, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h3");

        assertThat(ServiceOrderVersionHistory.ranBefore(orders))
                .containsExactly(new RanVersion(v2, "h2", true), new RanVersion(v1, "h1", false));
    }

    @Test
    void afterARollbackThePreviousVersionFollowsTheStackNotTheVersionJustLeft() {
        order(v1, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL, "h1");
        order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h2");
        order(v3, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h3");
        order(v2, ServiceOrderType.ROLLBACK, ServiceOrderResult.SUCCESSFULL, "h2b");

        // current v2; stack v1, v2 -> previous is v1, v3 (newer) only after it; newest run of v2 is not listed
        assertThat(ServiceOrderVersionHistory.ranBefore(orders))
                .containsExactly(new RanVersion(v1, "h1", true), new RanVersion(v3, "h3", false));
    }

    @Test
    void failedOrdersAndRunsThatFailedTheirCheckDoNotCount() {
        order(v1, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL, "h1")
                .setVerificationState(VerificationState.FAILED);
        order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.FAILED, "h2");
        order(v3, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h3");

        // v1 is still the directly previous version, but without a run that passed its check: no hash
        assertThat(ServiceOrderVersionHistory.ranBefore(orders)).containsExactly(new RanVersion(v1, null, true));
    }

    @Test
    void aPreviousVersionThatFailedItsCheckStaysFirstSoAnOlderOneIsNotTakenForIt() {
        order(v1, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL, "h1");
        order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h2")
                .setVerificationState(VerificationState.FAILED);
        order(v3, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h3");

        assertThat(ServiceOrderVersionHistory.ranBefore(orders))
                .containsExactly(new RanVersion(v2, null, true), new RanVersion(v1, "h1", false));
    }

    @Test
    void theNewestRunThatPassedItsCheckGivesTheHash() {
        order(v1, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL, "old");
        order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h2");
        order(v1, ServiceOrderType.ROLLBACK, ServiceOrderResult.SUCCESSFULL, "bad")
                .setVerificationState(VerificationState.FAILED);
        order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h2");

        assertThat(ServiceOrderVersionHistory.ranBefore(orders)).containsExactly(new RanVersion(v1, "old", true));
    }

    @Test
    void ordersWithoutHashGiveNullSoAPersonDecides() {
        order(v1, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL, null);
        order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h2");

        assertThat(ServiceOrderVersionHistory.ranBefore(orders)).containsExactly(new RanVersion(v1, null, true));
    }

    @Test
    void afterARollbackToTheFirstVersionThereIsNoPreviousVersion() {
        order(v1, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL, "h1");
        order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, "h2");
        order(v1, ServiceOrderType.ROLLBACK, ServiceOrderResult.SUCCESSFULL, "h1");

        // v2 ran, but going there again is not a rollback to the previous version
        assertThat(ServiceOrderVersionHistory.ranBefore(orders)).containsExactly(new RanVersion(v2, "h2", false));
    }

    @Test
    void noOrdersNoVersions() {
        assertThat(ServiceOrderVersionHistory.ranBefore(List.of())).isEmpty();
    }
}
