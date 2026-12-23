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
}