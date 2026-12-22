package org.eclipse.slm.resource_management.common.resources.query;

public enum ResourceState {
    /** A newer firmware version than the installed one is known. */
    UPDATE_AVAILABLE,
    /** No capability is installed. */
    NO_CAPABILITY,
    /** No location is assigned. */
    NO_LOCATION
}
