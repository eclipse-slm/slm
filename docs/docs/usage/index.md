# User Guide

This guide explains how to use the features of the Service Lifecycle Management. If you are new to SLM, start with the
[Concepts](/docs/getting-started/concepts) and the [First Steps](/docs/getting-started/first-steps/) tutorial.

## The user interface at a glance

The menu on the left is divided into groups:

| Navigation entry | Purpose | Documentation |
|---|---|---|
| **Dashboard** | Numbers of your installation, what needs attention and the latest jobs. New installations show a guide with the first steps | – |
| **Jobs** | All jobs (capability installations, deployments, profilers), their state and progress | [Troubleshooting](/docs/operations/troubleshooting#failing-jobs) |
| **Devices › All devices** | Your devices as a list or by location | [Devices](./resource-management/devices) |
| **Devices › Device types** | Device types derived from the digital nameplate, firmware management | [Firmware Update](./resource-management/firmware-update) |
| **Clusters** | Several devices that run services together | [Clusters](./resource-management/clusters) |
| **Discovery › Found devices / Scans / Drivers** | Find devices in the network and add them | [Discovery](./resource-management/discovery) |
| **Catalog** | The service catalog – deploy services from here | [Service Offerings](./service-management/service-offerings) |
| **Services** | Your running service instances | [Service Offerings](./service-management/service-offerings#ordering-and-service-instances) |
| **Rollouts** | Change a service on many devices, step by step | [Service Rollouts](./service-management/service-rollouts) |
| **Manage offerings** | Manage the offerings of your vendor (developers and admins only) | [Service Offerings](./service-management/service-offerings#creating-service-offerings) |
| **Change requests** | Changes that need an approval before they run | [Change Requests](./service-management/change-requests) |
| **Autonomy policies** | What agents may change without asking | [Autonomy Policies](./service-management/autonomy-policies) |
| **Admin** | Components, service categories and vendors, capabilities, profilers, production windows, Ansible Service, change management, users and roles (admins only) | [Capabilities](./resource-management/capabilities), [Profiler](./resource-management/profiler), [Production Windows](./service-management/production-windows), [User Management](./common/user-management) |
| **About SLM** | Version, variant and components of the installation | [Reporting Issues](./common/reporting-issues) |

The bar at the top is the same on every page:

- **Search** (`Ctrl K`, on a Mac `⌘ K`) finds pages, devices, services and catalog entries. Use the arrow keys and
  `Enter` to open a result.
- The **book** opens this documentation, the **bell** your notifications.
- The **account menu** leads to your **Profile** with your [credentials](./common/credential-management) and to **Log
  out**. Under **Appearance** you choose **Light**, **Dark** or **System** (as set in your operating system).

You can make the menu narrow with **Collapse menu**. On phones the most important pages are in a bar at the bottom;
**More** opens the full menu.

## Sections

- **Common** – topics relevant for the whole platform: [user management](./common/user-management),
  [credential management](./common/credential-management), the [API](./common/api) and [reporting issues](./common/reporting-issues).
- **Resource Management** – [devices](./resource-management/devices), [capabilities](./resource-management/capabilities),
  [clusters](./resource-management/clusters), [discovery](./resource-management/discovery),
  [profilers](./resource-management/profiler) and [firmware updates](./resource-management/firmware-update).
- **Service Management** – [service offerings](./service-management/service-offerings), from creating them to ordering
  and removing service instances.
