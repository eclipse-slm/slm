package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose

/** Reference to an env file of a service ([required] = false: the file may be missing). */
data class DockerComposeFileEnvFile(val path: String, val required: Boolean = true)
