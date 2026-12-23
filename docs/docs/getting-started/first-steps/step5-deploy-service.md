# Step 5: Deploy a service

In the last step we deploy the service offering you created in [Step 4](./step4-create-service-offering). The offering is
now listed in the catalog:

::: info GO TO
Catalog
:::

![Catalog with the new offering](/img/figures/first-steps/first-steps-step5-wizard-service-offering-overview.png)

Click the offering to see its details:
![Details of the offering](/img/figures/first-steps/first-steps-step5-wizard-service-offering-details.png)

Click **Deploy**. Select the device you added in [Step 1](./step1-add-resource) under **Where**. Under **Settings** you
can change the service options or keep the default values. Check the summary and click **Deploy**:
![Page to deploy the service](/img/figures/first-steps/first-steps-step5-wizard-deploy.png)

The deployment starts as a job and takes some time. You can follow it under **Jobs**. After it was successful you see the
service under **Services**:
![List of services](/img/figures/first-steps/first-steps-step5-wizard-service-instance.png)

Click the port of the service to open your Node-RED instance:
![Node-RED](/img/figures/first-steps/first-steps-step5-wizard-result.png)

**Congratulations, you have deployed your first service using the Service Lifecycle Management!** 

To remove the service, open its actions menu (three dots) under **Services** and select **Delete**. Confirm with
**Delete**:

![Dialog to delete a service](/img/figures/first-steps/first-steps-step5-delete-service-instance.png)
