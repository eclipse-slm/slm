package org.eclipse.slm.resource_management.features.device_integration.discovery.api

class IgnoreDiscoveredResourcesRequest {
    /** Results whose devices are ignored (or shown again), as returned in `resultId` of the inbox. */
    var resultIds: MutableList<String> = mutableListOf()

    /** true: hide the devices in the results of all jobs, also of jobs that run later. false: show them again. */
    var ignored: Boolean = true
}
