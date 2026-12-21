package org.eclipse.slm.resource_management.features.capabilities.model.actions

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonTypeName
import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO
import org.eclipse.slm.ansible_service.api.model.ContainerResources
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef
import org.eclipse.slm.ansible_service.api.model.VaultSecretRef
import org.eclipse.slm.resource_management.common.actions.ActionParameter
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType
import org.eclipse.slm.resource_management.common.target_runtime.ImageVariant
import java.util.Locale

/**
 * Action that is executed as a job of the ansible_service: playbook [playbook] from git repository [repo] at [ref]
 * (branch, tag or commit).
 */
@JsonTypeName("AnsibleAction")
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
class AnsibleAction() : Action(AnsibleAction::class.java.simpleName) {

    var repo: String = ""

    var ref: String = ""

    var playbook: String = ""

    /** Runner image; null uses the default image of the ansible_service. Ignored if [images] is not empty. */
    var image: String? = null

    /**
     * Runner images with the requirements a target has to meet for them (first fitting entry wins, see
     * [org.eclipse.slm.resource_management.common.target_runtime.ImageSelector]). Empty: [image] is used on every
     * target.
     */
    var images: List<ImageVariant> = emptyList()

    /** Vault secrets exposed to the playbook as `slm_secrets.refs.<name>`. */
    var secretRefs: List<NamedSecretRef> = emptyList()

    /** Vault secret with the credentials for cloning [repo]; null for public repositories. */
    var repoCredentialRef: VaultSecretRef? = null

    var tokenAccess: Boolean = false

    /**
     * Resource Management issues a certificate for the resource from the resource's intermediate CA before the
     * INSTALL job and passes it as secret variables `resource_certificate` (PEM with CA chain) and
     * `resource_private_key` (`slm_secrets.params.*`).
     */
    var issueResourceCertificate: Boolean = false

    /**
     * Resource Management creates a confidential Keycloak client `slm-resource-<resourceId>` (service account only,
     * audience `basyx`) before the INSTALL job, or regenerates its secret if it exists, and passes the credentials as
     * secret variables `resource_client_id` and `resource_client_secret` (`slm_secrets.params.*`). The client is
     * deleted when the resource is deleted or the last capability with this flag is uninstalled from it.
     */
    var issueResourceClientCredentials: Boolean = false

    /** Job timeout; null falls back to the caller's default (see [toDto]). */
    var timeoutMinutes: Int? = null

    var resources: ContainerResources? = null

    /** User input requested before the action runs (former AWX survey). */
    var parameter: List<ActionParameter>? = null

    constructor(repo: String, ref: String, playbook: String) : this() {
        this.repo = repo
        this.ref = ref
        this.playbook = playbook
    }

    constructor(repo: String, ref: String, playbook: String, connectionTypes: Set<ConnectionType>)
            : this(repo, ref, playbook) {
        super.connectionTypes = HashSet(connectionTypes)
    }

    /**
     * Maps the action to the job request model of the ansible_service. Connection types are sent as lowercase enum
     * names (ssh, winssh, winrm, http, tcp), the names the ansible_service and the execution targets endpoint match on.
     *
     * @param defaultTimeoutMinutes used when the action itself defines no [timeoutMinutes]
     */
    @JvmOverloads
    fun toDto(defaultTimeoutMinutes: Int? = null): AnsibleActionDTO = toDto(defaultTimeoutMinutes, image)

    /**
     * Like [toDto], with the runner image selected for the job's targets (see
     * [org.eclipse.slm.resource_management.common.target_runtime.ImageSelection]).
     */
    fun toDto(defaultTimeoutMinutes: Int?, selectedImage: String?): AnsibleActionDTO = AnsibleActionDTO(
        repo,
        ref,
        playbook,
        selectedImage,
        connectionTypes.map { it.name.lowercase(Locale.ROOT) }.toSet(),
        secretRefs.toList(),
        repoCredentialRef,
        tokenAccess,
        timeoutMinutes ?: defaultTimeoutMinutes,
        resources
    )

    /**
     * A copy of this action that runs with [selectedImage] (selected for the job's targets, see
     * [org.eclipse.slm.resource_management.common.target_runtime.ImageSelection]) and without [images].
     */
    fun withSelectedImage(selectedImage: String?): AnsibleAction {
        val copy = AnsibleAction(repo, ref, playbook, connectionTypes)
        copy.actionType = actionType
        copy.skipable = skipable
        copy.configParameters = configParameters
        copy.image = selectedImage
        copy.images = emptyList()
        copy.secretRefs = secretRefs
        copy.repoCredentialRef = repoCredentialRef
        copy.tokenAccess = tokenAccess
        copy.issueResourceCertificate = issueResourceCertificate
        copy.issueResourceClientCredentials = issueResourceClientCredentials
        copy.timeoutMinutes = timeoutMinutes
        copy.resources = resources
        copy.parameter = parameter
        return copy
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AnsibleAction) return false
        // image and images included: Hibernate compares the JSON column of the capability with equals, so a changed
        // runner image would otherwise not be stored
        return repo == other.repo && ref == other.ref && playbook == other.playbook && image == other.image &&
                images == other.images
    }

    override fun hashCode(): Int {
        var result = repo.hashCode()
        result = 31 * result + ref.hashCode()
        result = 31 * result + playbook.hashCode()
        result = 31 * result + (image?.hashCode() ?: 0)
        result = 31 * result + images.hashCode()
        return result
    }

    override fun toString(): String {
        return "AnsibleAction(actionType=$actionType, repo='$repo', ref='$ref', playbook='$playbook')"
    }
}
