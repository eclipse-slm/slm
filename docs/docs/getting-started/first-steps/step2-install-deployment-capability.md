# Step 2: Install Docker deployment capability

Now that we have added a device, a deployment capability to deploy services needs to be installed. Open the actions menu
(three dots) in the row of your device and select **Capabilities**, then **Install Docker**:

![Actions menu of a device with the capabilities](/img/figures/first-steps/first-steps-step2-install-deployment-capability.png)

::: tip INFO
If the entry is greyed out, SLM has no remote access to the device or does not know its target runtime yet. Hover over
the entry to see the reason, or see [Target Runtime](/docs/usage/resource-management/target-runtime).
:::

The installation starts as a job and takes some time. You find it under **Jobs**. Click the job to follow its progress
and its log live:

![List of jobs with the installation](/img/figures/first-steps/first-steps-step2-install-deployment-capability-jobs.png)

After the job was successful you see `Docker` in the column **Capabilities** of your device:

![Device with the installed capability](/img/figures/first-steps/first-steps-step2-install-deployment-capability-result.png)
