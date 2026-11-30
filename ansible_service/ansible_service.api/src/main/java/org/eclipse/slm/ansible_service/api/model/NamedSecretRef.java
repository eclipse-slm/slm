package org.eclipse.slm.ansible_service.api.model;

/** Secret reference that is exposed to the playbook as slm_secrets.refs.&lt;name&gt;. */
public record NamedSecretRef(String name, String engine, String path) {
}
