package org.eclipse.slm.service_management.features.change_requests.api;

/** Value of a service option for a DEPLOY change request, as in a service order ({@code relation|key} as id). */
public record ServiceOptionValueInput(String serviceOptionId, Object value) {
}
