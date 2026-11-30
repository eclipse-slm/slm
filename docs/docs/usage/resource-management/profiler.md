---
permalink: /docs/usage/resource-management/profiler
---

# Profiler

## What are Profiler?

Profiler have been introduced in Release 1.3.0 of SLM. They are used to gather information about devices registered in 
SLM and publish them via AAS submodels registered in AAS of the respective device. Profiler can be added dynamically 
via the REST API of the [Resource Management](/docs/usage/common/api#resource-management). Admins can also manage them in 
the UI under Admin → Profilers.

## Default Profiler
By default, SLM provides the following Profiler:

* [Ansible Facts](https://github.com/FabOS-AI/fabos-slm-pr-ansible-facts)
* [Webcams](https://github.com/FabOS-AI/fabos-slm-pr-webcams)



## Deferred
::: warning
The default profilers (Ansible Facts, Webcams) are **currently not available**. With the replacement of AWX by the [Ansible Service](/docs/getting-started/architecture#configuration-manager) they are no longer registered automatically at startup (`init/profiler.json` is empty), and the profiler mechanism has no migrated playbooks yet. They were already limited before: they read credentials from an outdated Vault path and the Webcams profiler writes to BaSyx v1 endpoints that do not exist in the current stack. Profilers need a multi-resource job and a result path that stores submodels via Resource Management; this is open work. Profilers can be registered again via the REST API once their playbooks are migrated to the [new playbook contract](/docs/development/playbook-migration). Execution environment definitions `ansible-ee-pr-ansible-facts` and `ansible-ee-pr-webcams` already exist for them.
:::
