package org.eclipse.slm.ansible_service.api.model;

/** {@code state} is {@code PULLING} when the pull was started. */
public record AnsibleImagePullResponse(String image, String state) {
}
