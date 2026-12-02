# Overview

## Motivation

Manufacturing companies already own many computing and storage resources, but often do not use them to their full
extent. Production environments are heterogeneous and hard to manage, and deploying software to them frequently
involves complex or even manual work. Digital transformation and the Industrial Internet of Things further increase the
number of devices and the share of software in production.

Centralizing and automating the management of such system landscapes saves cost and improves the quality of software
operation at the same time.

## What SLM does

- **Manage resources centrally.** Devices, servers and clusters are registered in SLM – manually, by
  [discovery](/docs/usage/resource-management/discovery) or by [import](/docs/getting-started/import). SLM keeps their
  access data, capabilities and firmware state.
- **Describe everything as a digital twin.** Properties and capabilities of resources as well as the requirements of
  services are described with the [Asset Administration Shell](https://industrialdigitaltwin.org/) (AAS), an open
  standard of Industrie 4.0. Static information is stored in an AAS repository, dynamic information is collected by
  monitoring and published in an AAS compliant way.
- **Offer services in a self-service portal.** Service vendors publish offerings with versions, options and
  requirements. Users order them with a few clicks.
- **Deploy automatically and where it fits.** On order, SLM compares the requirements of the service with the
  capabilities of the available resources and deploys the service using a pluggable
  [deployment capability](/docs/usage/resource-management/capabilities) (Docker, Docker Compose, Kubernetes, CODESYS, …).
- **Operate and decommission.** Running service instances, jobs and resources can be monitored in the portal, updated
  and removed again.

SLM focuses on **container based applications**, but the capability concept allows any deployment technology that can
be automated with Ansible.

## History

SLM was initially developed in the [FabOS research project](https://www.fab-os.org) and is one of the core components
of the FabOS platform. After
version 1.2.0 it was transferred to the [Eclipse Foundation](https://projects.eclipse.org/projects/dt.slm), where it is
developed as part of the Eclipse Digital Twin top-level project.
