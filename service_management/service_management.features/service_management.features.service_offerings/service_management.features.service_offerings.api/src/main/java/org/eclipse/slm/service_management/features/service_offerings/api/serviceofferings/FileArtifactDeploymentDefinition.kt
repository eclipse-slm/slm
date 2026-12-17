package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings

/**
 * A deployment definition whose content is a file stored in the object store (uploaded to the service offering version)
 * and fetched by the deployment playbook via a pre-signed URL.
 */
interface FileArtifactDeploymentDefinition {
    /** Object path of the stored file, empty as long as nothing was uploaded. */
    var filePath: String
    /** Original name of the uploaded file. */
    var fileName: String
    /** SHA-256 (hex) of the stored file, calculated by the server during the upload. */
    var sha256: String
}
