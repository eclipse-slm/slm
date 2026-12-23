package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose

import tools.jackson.databind.annotation.JsonDeserialize
import tools.jackson.databind.annotation.JsonSerialize

@JsonSerialize(using = DockerComposeFileDependsOnSerializer::class)
@JsonDeserialize(contentUsing = DockerComposeFileDependsOnDeserializer::class)
class DockerComposeFileDependsOn() : HashMap<String, DockerComposeFileDependsOnDefinition>()
{
}
