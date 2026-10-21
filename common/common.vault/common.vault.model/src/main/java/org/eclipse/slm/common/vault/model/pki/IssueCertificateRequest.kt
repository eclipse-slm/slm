package org.eclipse.slm.common.vault.model.pki

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
data class IssueCertificateRequest(

    @field:JsonProperty("common_name")
    val commonName: String,

    /** Comma separated IP subject alternative names. */
    @field:JsonProperty("ip_sans")
    val ipSans: String? = null,

    @field:JsonProperty("ttl")
    val ttl: String? = null

)
