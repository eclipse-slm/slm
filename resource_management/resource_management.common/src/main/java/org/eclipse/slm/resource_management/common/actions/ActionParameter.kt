package org.eclipse.slm.resource_management.common.actions

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * User input that an action asks for before it runs. The JSON field names are the ones of the former AWX survey items
 * (`type`, `question_name`, `question_description`, `variable`, `choices`, `min`, `max`, `required`, `default`).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
class ActionParameter() {

    @field:JsonProperty("type")
    var type: ActionParameterType = ActionParameterType.text

    @field:JsonProperty("question_name")
    var questionName: String = ""

    @field:JsonProperty("question_description")
    var questionDescription: String = ""

    @field:JsonProperty("variable")
    var variable: String = ""

    @field:JsonProperty("choices")
    var choices: List<String> = ArrayList()

    @field:JsonProperty("min")
    var min: Int? = null

    @field:JsonProperty("max")
    var max: Int? = null

    @field:JsonProperty("required")
    var required: Boolean = false

    @field:JsonProperty("default")
    var default: String = ""

    constructor(type: ActionParameterType, questionName: String, questionDescription: String, variable: String) : this() {
        this.type = type
        this.questionName = questionName
        this.questionDescription = questionDescription
        this.variable = variable
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ActionParameter) return false
        return type == other.type &&
                questionName == other.questionName &&
                questionDescription == other.questionDescription &&
                variable == other.variable &&
                choices == other.choices &&
                min == other.min &&
                max == other.max &&
                required == other.required &&
                default == other.default
    }

    override fun hashCode(): Int {
        return listOf(type, questionName, questionDescription, variable, choices, min, max, required, default).hashCode()
    }

    override fun toString(): String {
        return "ActionParameter(type=$type, questionName='$questionName', variable='$variable')"
    }
}
