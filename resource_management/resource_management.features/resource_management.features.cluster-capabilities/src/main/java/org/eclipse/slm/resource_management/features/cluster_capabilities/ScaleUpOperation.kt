package org.eclipse.slm.resource_management.features.cluster_capabilities

import org.eclipse.slm.resource_management.features.capabilities.model.ClusterMemberType
import java.util.*

class ScaleUpOperation(
    resourceId: UUID,

    val clusterMemberType: ClusterMemberType
) : ScaleOperation(resourceId)
{
}
