package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/**
 * The compose file of a service offering version cannot be read. The message names the place in the file, never a
 * value: values may be secrets.
 */
@ResponseStatus(value = HttpStatus.BAD_REQUEST)
class InvalidDockerComposeFileException(message: String) : RuntimeException(message)
