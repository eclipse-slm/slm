package org.eclipse.slm.resource_management.common.resources.query

import org.eclipse.slm.resource_management.common.resources.ResourceDTO
import java.util.UUID

/** A resource in a list, with the properties of its AAS that are shown there. */
class ResourceQueryItem(id: UUID) : ResourceDTO(id) {

    var product: String? = null

    var manufacturer: String? = null

    /** Latest firmware version if it is newer than the installed one; null: no update known. */
    var availableFirmwareVersion: String? = null
}
