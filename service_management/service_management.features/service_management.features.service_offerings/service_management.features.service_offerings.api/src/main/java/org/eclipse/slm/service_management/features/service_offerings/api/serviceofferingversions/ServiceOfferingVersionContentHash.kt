package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import java.security.MessageDigest

/**
 * SHA-256 over everything of a service offering version that changes what is installed: the deployment definition
 * (including the hashes of uploaded files and inline content), the service option definitions, requirements,
 * repositories, ports, dependencies, the post-deployment check rule, the version string and the deployment type. Descriptions and the creation date are not part of it.
 * The input is canonical JSON (object keys sorted), so the hash is stable.
 */
object ServiceOfferingVersionContentHash {

    private val mapper = ObjectMapper().findAndRegisterModules()

    @JvmStatic
    fun of(version: ServiceOfferingVersion): String {
        val canonical = mapper.writeValueAsString(canonicalTree(version))
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * The hashed content as indented canonical JSON, one value per line: the base of the diff a change request shows
     * between two versions. Secret values are masked (see [OfferingSecrets]); one that differs from the value in the
     * base version is marked as changed.
     */
    @JvmStatic
    fun maskedCanonicalJson(version: ServiceOfferingVersion, base: ServiceOfferingVersion?): String {
        val tree = canonicalTree(version)
        val baseTree = base?.let { canonicalTree(it) }
        OfferingSecrets.mask(tree.get("deploymentDefinition"), tree.get("serviceOptionCategories"),
            baseTree?.get("deploymentDefinition"), baseTree?.get("serviceOptionCategories"))
        return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(tree)
    }

    private fun canonicalTree(version: ServiceOfferingVersion): JsonNode {
        val root = JsonNodeFactory.instance.objectNode()
        root.put("version", version.version)
        root.set<JsonNode>("deploymentType", mapper.valueToTree(version.deploymentDefinition?.deploymentType?.name))
        root.set<JsonNode>("deploymentDefinition", mapper.valueToTree(version.deploymentDefinition))
        root.set<JsonNode>("serviceOptionCategories", mapper.valueToTree(version.serviceOptionCategories))
        root.set<JsonNode>("serviceRequirements", mapper.valueToTree(version.serviceRequirements))
        root.set<JsonNode>("serviceRepositories", mapper.valueToTree(version.serviceRepositories))
        root.set<JsonNode>("servicePorts", mapper.valueToTree(version.servicePorts))
        root.set<JsonNode>("dependencies", mapper.valueToTree(version.dependencies))
        root.set<JsonNode>("postDeploymentCheck", mapper.valueToTree(version.postDeploymentCheck))
        return sorted(root)
    }

    private fun sorted(node: JsonNode): JsonNode = when (node) {
        is ObjectNode -> {
            val result = JsonNodeFactory.instance.objectNode()
            node.fieldNames().asSequence().sorted().forEach { result.set<JsonNode>(it, sorted(node.get(it))) }
            result
        }
        is ArrayNode -> {
            val result = JsonNodeFactory.instance.arrayNode()
            node.forEach { result.add(sorted(it)) }
            result
        }
        else -> node
    }
}
