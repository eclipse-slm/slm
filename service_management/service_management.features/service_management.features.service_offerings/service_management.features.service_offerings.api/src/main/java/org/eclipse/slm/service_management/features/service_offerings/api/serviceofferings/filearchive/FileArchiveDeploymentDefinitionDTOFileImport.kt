package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive

import com.fasterxml.jackson.annotation.JsonTypeName
import org.eclipse.slm.common.model.DeploymentType
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinitionDTOFileImport

@JsonTypeName("FILE_ARCHIVE")
class FileArchiveDeploymentDefinitionDTOFileImport : DeploymentDefinitionDTOFileImport(DeploymentType.FILE_ARCHIVE)
