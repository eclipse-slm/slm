package org.eclipse.slm.service_management.features.change_requests.api;

/** One structured change, e.g. a parameter: key, value before and after. Lets approval policies check the change. */
public record Change(String key, String oldValue, String newValue) {
}
