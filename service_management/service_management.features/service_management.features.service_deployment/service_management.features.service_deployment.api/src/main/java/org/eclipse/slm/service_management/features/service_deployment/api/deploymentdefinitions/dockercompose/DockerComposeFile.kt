package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.annotation.JsonSerialize
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinFeature
import tools.jackson.module.kotlin.KotlinModule

@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonIgnoreProperties(ignoreUnknown = true)
data class DockerComposeFile(

    @param:JsonProperty("services")
    var services: Map<String, DockerComposeFileService>,

    @param:JsonProperty("networks")
    var networks: Map<String, Object>?,

    @JsonSerialize(using = DockerComposeFileVolumeMapSerializer::class)
    @param:JsonProperty("volumes")
    var volumes: Map<String, Object>?
)
{
    fun toJsonString(): String {
        val objectMapper = JsonMapper.builder().addModule(KotlinModule.Builder().disable(KotlinFeature.StrictNullChecks).build()).build()
        return objectMapper.writeValueAsString(this)
    }
}
