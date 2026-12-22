package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose

/** Volume of a service in short syntax: [SOURCE:]TARGET[:MODE] */
class DockerComposeFileVolume(
    var type: DockerComposeFileVolumeType
) {
    var target: String? = null

    var source: String? = null

    /** Access mode, e.g. ro or rw,z */
    var mode: String? = null

    val readonly: Boolean
        get() = mode?.split(",")?.contains("ro") ?: false

    constructor(volumeStringShortSyntax: String) : this(DockerComposeFileVolumeType.VOLUME) {
        val parts = DockerComposeFileParser.splitShortSyntax(volumeStringShortSyntax)
        if (parts.size == 1) {
            this.target = parts[0]
        } else {
            this.type = typeOfSource(parts[0])
            this.source = parts[0]
            this.target = parts[1]
            if (parts.size > 2) {
                this.mode = parts[2]
            }
        }
    }

    fun toVolumeString(): String = listOfNotNull(source, target, mode).joinToString(":")

    companion object {
        /** A path is a bind mount, everything else the name of a volume. */
        @JvmStatic
        fun typeOfSource(source: String): DockerComposeFileVolumeType =
            if (source.startsWith("/") || source.startsWith(".") || source.startsWith("~")) {
                DockerComposeFileVolumeType.BIND
            } else {
                DockerComposeFileVolumeType.VOLUME
            }
    }
}
