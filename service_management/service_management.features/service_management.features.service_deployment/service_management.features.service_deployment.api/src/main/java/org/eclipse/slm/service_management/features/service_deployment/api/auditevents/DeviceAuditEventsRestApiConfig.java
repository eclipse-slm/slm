package org.eclipse.slm.service_management.features.service_deployment.api.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstancesRestApiConfig;

public class DeviceAuditEventsRestApiConfig {

    public static final String BASE_PATH = ServiceInstancesRestApiConfig.BASE_PATH;

    public static final String TAG = "Service Instance Audit Events";

    /**
     * Keycloak realm role a caller needs to report (POST) audit events. Reporting is also bound to the service
     * instance: the token must come from the instance's own client {@code slm-service-<serviceInstanceId>} (claim
     * {@code azp}), which gets this role when its service offering uses the deployment variable
     * {@code SLM_CLIENT_SECRET}. Reading needs access to the service instance (or the instance's own client).
     */
    public static final String DEVICE_ROLE = "slm-device";

}
