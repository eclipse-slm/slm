package org.eclipse.slm.resource_management.features.capabilities.dto

import com.fasterxml.jackson.annotation.JsonTypeName
import org.eclipse.slm.resource_management.features.capabilities.model.actions.Action
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction
import java.util.*
import java.util.function.Consumer

@JsonTypeName("BaseConfiguration")
open class BaseConfigurationCapabilityDTOApi(id: UUID? = null) : CapabilityDTOApi(id, "BaseConfigurationCapability") {

    fun setActions(
        repo: String,
        ref: String,
        actionTypes: List<ActionType>
    ) {
        val actions = HashMap<ActionType, Action>()

        actionTypes.forEach(
            Consumer { t: ActionType ->
                actions[t] = AnsibleAction(
                    repo,
                    ref,
                    t.name + ".yml"
                )
            }
        )

        this.actions = actions
    }
}
