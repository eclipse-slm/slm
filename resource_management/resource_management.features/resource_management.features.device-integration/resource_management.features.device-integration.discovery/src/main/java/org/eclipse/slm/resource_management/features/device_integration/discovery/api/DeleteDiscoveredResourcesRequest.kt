package org.eclipse.slm.resource_management.features.device_integration.discovery.api

class DeleteDiscoveredResourcesRequest {
    /** Results to delete, as returned in `resultId` of the inbox. */
    var resultIds: MutableList<String> = mutableListOf()

    /**
     * true: delete the devices of the given results from the results of all discovery jobs, so they do not show up
     * again from an older job. false: delete only the given results.
     */
    var allOccurrences: Boolean = true
}
