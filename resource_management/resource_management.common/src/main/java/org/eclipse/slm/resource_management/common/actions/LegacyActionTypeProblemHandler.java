package org.eclipse.slm.resource_management.common.actions;

import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.deser.DeserializationProblemHandler;
import com.fasterxml.jackson.databind.exc.InvalidTypeIdException;
import com.fasterxml.jackson.databind.jsontype.TypeIdResolver;

import java.io.IOException;

/**
 * Turns Jackson's generic "Could not resolve type id 'AwxAction'" into a message that explains the migration. Other
 * unknown type ids keep Jackson's default handling.
 */
public class LegacyActionTypeProblemHandler extends DeserializationProblemHandler {

    public static final String LEGACY_ACTION_CLASS = "AwxAction";

    public static final String MESSAGE = "Action type '" + LEGACY_ACTION_CLASS + "' is no longer supported. "
            + "Use \"actionClass\": \"AnsibleAction\" with the fields 'repo' (formerly 'awxRepo'), "
            + "'ref' (formerly 'awxBranch') and 'playbook'.";

    @Override
    public JavaType handleUnknownTypeId(DeserializationContext ctxt, JavaType baseType, String subTypeId,
                                        TypeIdResolver idResolver, String failureMsg) throws IOException {
        if (LEGACY_ACTION_CLASS.equals(subTypeId)) {
            throw InvalidTypeIdException.from(ctxt.getParser(), MESSAGE, baseType, subTypeId);
        }
        return null;
    }
}
