package org.eclipse.slm.service_management.features.service_deployment.api.gates

/**
 * Condition on a value in the AAS of the target resource: the property at [idShortPath] in the submodel of the
 * resource with semantic id [submodelSemanticId] is compared with [values] by [operator]. Example: submodel of an
 * MES adapter, path `OperatingState`, operator IN, values `IDLE, STOPPED`.
 *
 * With [timestampPath] the condition also requires that the property at that path (an xs:dateTime in the same
 * submodel) is at most [maxAgeSeconds] old, so a value that is no longer maintained keeps the window closed.
 */
data class GateCondition(
    val submodelSemanticId: String = "",
    val idShortPath: String = "",
    val operator: GateConditionOperator = GateConditionOperator.EQUALS,
    val values: List<String> = emptyList(),
    val timestampPath: String? = null,
    val maxAgeSeconds: Int? = null,
    val description: String? = null
)

enum class GateConditionOperator {
    EQUALS,
    NOT_EQUALS,
    /** Value is one of [GateCondition.values]. */
    IN,
    NOT_IN,
    /** Numeric comparison with the first of [GateCondition.values]. */
    LESS_THAN,
    GREATER_THAN
}
