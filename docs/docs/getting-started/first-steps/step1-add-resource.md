---
prev: /docs/getting-started/first-steps/
---

# Step 1: Add a resource

Log in to the Service Lifecycle Management (SLM) user interface of your host (e.g. https://myhost.local). As SLM
uses certificates of its own certificate authority, your browser shows a warning when you access the UI for the first
time. Either [trust the SLM root CA](/docs/operations/https-and-certificates#trust-the-slm-root-ca) or accept the
warning and proceed to the UI:

![ssl-warning](/img/figures/first-steps/first-steps-step0-ignore-self-signed-cert.png)

If not changed, default user is `fabos` and password `password`.

First, you need to add a device which will be managed by the Service Lifecycle Management. In a new installation the
dashboard shows a guide with the first four steps. You can use it, or go to the devices yourself:

::: info GO TO
Devices > All devices
:::

...and click **Add device**:

![Button to add a device](/img/figures/first-steps/first-steps-step1-add-resource-button.png)

Enter a hostname (choose one if the device has none) and a valid IP address. The other fields are optional. Click
**Create device**:

![Dialog to add a device](/img/figures/first-steps/first-steps-step1-add-device-dialog.png)

In the next step you add the remote access. Select **Connection type**, **Connection port** and **Credential type**. If
SLM has no remote access to the device, click **Skip**. You can add it later on the page of the device.

::: warning ATTENTION
The user must be in group `sudo` if you select `ssh` as connection type.
:::

The next fields depend on the credential type. For `Username and password`, for example, enter a valid username and
password for the device and a name for the credential:

::::tabs
== Username and password
![Remote access with username and password](/img/figures/first-steps/first-steps-step1-set-cred-username-password.png)
==

== SSH Key
Select `Key pair` as credential type, enter the username and paste or upload the public and the private key.

![Remote access with an SSH key](/img/figures/first-steps/first-steps-step1-set-cred-ssh-key.png)
==
::::

Finally, click **Add remote access**.

As a result you see your device in the list:
![List of devices with the new device](/img/figures/first-steps/first-steps-step1-add-resource-result.png)
