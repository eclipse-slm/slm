package org.eclipse.slm.service_management.common.api.variables

import com.fasterxml.jackson.annotation.JsonFormat

@JsonFormat(shape = JsonFormat.Shape.OBJECT)
enum class DeploymentVariableType(val key: String, val prettyName: String) {
    TARGET_RESOURCE_ID("TARGET_RESOURCE_ID", "Target Resource Id"),
    TARGET_RESOURCE_IP("TARGET_RESOURCE_IP", "Target Resource IP"),
    // Read access to the BaSyx APIs: Service Management creates a Keycloak client per service instance
    // (slm-service-<id>, audience basyx, no write role) if an offering uses one of these variables
    AAS_TOKEN_URL("AAS_TOKEN_URL", "AAS Token URL (Keycloak token endpoint)"),
    AAS_CLIENT_ID("AAS_CLIENT_ID", "AAS Client ID (read access to the BaSyx APIs)"),
    AAS_CLIENT_SECRET("AAS_CLIENT_SECRET", "AAS Client Secret (read access to the BaSyx APIs)"),
    // Access to the Service Management API as the service instance itself (e.g. a component on the device that
    // reports audit events): the same client slm-service-<id>, additionally with the realm role slm-device and an
    // audience mapper for Service Management, if an offering uses SLM_CLIENT_SECRET
    SLM_API_URL("SLM_API_URL", "SLM API URL (external base URL of Service Management)"),
    SLM_TOKEN_URL("SLM_TOKEN_URL", "SLM Token URL (Keycloak token endpoint)"),
    SLM_CLIENT_ID("SLM_CLIENT_ID", "SLM Client ID (the service instance's own client)"),
    SLM_CLIENT_SECRET("SLM_CLIENT_SECRET", "SLM Client Secret (the service instance's own client)"),
}