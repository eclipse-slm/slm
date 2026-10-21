package org.eclipse.slm.common.vault.model.pki

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

/** Certificate issued by a PKI role. Contains the private key: never log or print it. */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
data class IssueCertificateResponse(

    @field:JsonProperty("certificate")
    val certificate: String,

    @field:JsonProperty("issuing_ca")
    val issuingCa: String,

    @field:JsonProperty("ca_chain")
    val caChain: List<String>? = null,

    @field:JsonProperty("private_key")
    val privateKey: String,

    @field:JsonProperty("serial_number")
    val serialNumber: String? = null

) {
    override fun toString(): String = "IssueCertificateResponse(serialNumber=$serialNumber)"
}
