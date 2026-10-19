package org.eclipse.slm.resource_management.common.actions

/**
 * Input type of an [ActionParameter]. The values (and their JSON names) are the same as the former AWX survey item types,
 * so existing UI dialogs keep working.
 */
enum class ActionParameterType {
    text,
    password,
    integer,
    float,
    multiplechoice,
    multiselect
}
