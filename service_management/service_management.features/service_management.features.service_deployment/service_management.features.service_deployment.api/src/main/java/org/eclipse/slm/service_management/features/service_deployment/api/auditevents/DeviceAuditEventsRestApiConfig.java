package org.eclipse.slm.service_management.features.service_deployment.api.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstancesRestApiConfig;

public class DeviceAuditEventsRestApiConfig {

    public static final String BASE_PATH = ServiceInstancesRestApiConfig.BASE_PATH;

    public static final String TAG = "Service Instance Audit Events";

    /**
     * Keycloak realm role a caller needs to report (POST) audit events, in addition to access to the service
     * instance. Reading them needs no extra role.
     */
    public static final String DEVICE_ROLE = "slm-device";

}
