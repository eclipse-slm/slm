package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose

enum class DockerComposeFileVolumeType(val volumeType: String) {
    VOLUME("volume"),
    BIND("bind")
}
