package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.slm.service_management.features.service_offerings.impl.requirements.RequirementsSubmodel;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A reference must name its type (AAS part 1). The semantic ids of the service offering version submodels point at
 * concept descriptions, so they are model references; without a type they were served as {@code "type": null}.
 */
class SubmodelSemanticIdTest {

    @Test
    void theSemanticIdsAreModelReferences() {
        assertThat(SoftwareNameplateSubmodel.SEMANTIC_ID.getType()).isEqualTo(ReferenceTypes.MODEL_REFERENCE);
        assertThat(RequirementsSubmodel.SEMANTIC_ID.getType()).isEqualTo(ReferenceTypes.MODEL_REFERENCE);
    }
}
