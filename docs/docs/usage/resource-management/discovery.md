# Discovery

Discovery is a feature of the SLM that allows you to discover resources in your environment and provide information about them to the SLM.

## Drivers
In order to use the discovery features of the SLM, you need to have a discovery driver installed first.
The driver is responsible for discovering resources in your environment and providing information about them to the SLM.

Drivers are separate containers that implement the gRPC interfaces of the
[Industrial Asset Hub](https://github.com/industrial-asset-hub) (device discovery) and register themselves in the
**driver registry** that is part of the SLM stack. The Resource Management queries this registry to find the available
drivers. Drivers are not deployed by default; enable them with `RESOURCE_MANAGEMENT.DRIVERS.ENABLED` in the installer
[configuration](/docs/operations/configuration#optional-components). The same drivers are used for
[firmware updates](./firmware-update).

To check if you have a discovery driver installed

::: info GO TO
Discovery > Drivers
:::

If you see the message **No drivers**, you need to install one first. Here is one example of a discovery 
driver:

![Overview of Discovery Drivers](/img/figures/use/discovery-1.png)

## Start Discovery

To start a discovery

::: info GO TO
Discovery > Found devices
:::

... and click **Scan network**:
![Button to scan the network](/img/figures/use/discovery-2.png)

Then select the discovery driver you want to use. Depending on the driver you can limit the scan and set options. Click
**Start scan**:

![Dialog to start a scan](/img/figures/use/discovery-3.png)

To check the status of the scan

::: info GO TO
Discovery > Scans
:::

The table shows all scans, their state and the number of devices they found. Click a scan to see its devices:

![List of scans](/img/figures/use/discovery-5.png)

After the scan has finished, the devices it found are listed under **Found devices**:

![Found devices](/img/figures/use/discovery-6.png)

You can search the found devices and switch the filters **Ignored too**, **Latest scan only** and **Without duplicates**
on or off.

Select one or more devices to act on them:

- **Add** adds the devices to the devices managed by SLM.
- **Ignore** hides the devices in all scans, also in later ones. Switch on **Ignored too** and click **Show again** to
  bring them back.
- **Delete** removes the devices from the list. A later scan can find them again.

![Selected devices with the actions](/img/figures/use/discovery-7.png)

Confirm with **Add** in the dialog:

![Dialog to add found devices](/img/figures/use/discovery-8.png)

After the device has been added, it disappears from **Found devices**. To see the device

::: info GO TO
Devices > All devices
:::

where the device can be managed like any other device:

![Added device in the list of devices](/img/figures/use/discovery-9.png)
