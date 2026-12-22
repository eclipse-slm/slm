package org.eclipse.slm.resource_management.features.profiler

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import java.util.*

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
class ProfilerDTOApi(
    id: UUID? = null,
) {
    var id: UUID = id ?: UUID.randomUUID()
    var name: String = ""
    /** Playbook contract (MAJOR.MINOR) of the profiler's playbook, see [ProfilerPlaybookContract]. */
    var playbookContract: String? = null
    /** Events on which the profiler runs by itself on the affected resource, see [ProfilerTrigger]. */
    var runOn: List<String> = emptyList()
    var action: Action? = null
}
