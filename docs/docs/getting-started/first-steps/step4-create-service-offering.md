<script setup>
import { withBase } from 'vitepress'
</script>

# Step 4: Create a service offering

As a developer of a service vendor you now see **Manage offerings** in the menu:
::: tip INFO
If **Manage offerings** is not visible, reload the page or log out and in again.
:::

![Menu entry Manage offerings](/img/figures/first-steps/first-steps-step4-select-service-vendor.png)

The page **Manage offerings** opens. If you are a developer of several vendors, select the vendor at the top of the page.

Creating a new service offering is a two step process. First, you need to create a service offering and then you need to 
create a version of the service offering. A service offering can have multiple versions, but for this example we will 
create only one version.

## Create a service offering

Click **Add offering**:
![Button to add an offering](/img/figures/first-steps/first-steps-step4-add-service-offering-button.png)

Click **Create step by step**:

![Choice between step by step and Git repository](/img/figures/first-steps/first-steps-step4-select-service-offering-wizard.png)

Use the following data for your first offering and click **Create**. A preview shows how the offering looks in the catalog:

| Field | Value |
|-------|-------|
| Name                          | Node-RED |
| Category                      | *Select your created service category (see [Step 3](./step3-create-service-vendor))* |
| Short description             | Node-RED provides a browser-based flow editor that makes it easy to wire together flows using the wide range of nodes in the palette. |
| Description                   | Node-RED is a programming tool for wiring together hardware devices, APIs and online services in new and interesting ways.  It provides a browser-based editor that makes it easy to wire together flows using the wide range of nodes in the palette that can be deployed to its runtime in a single-click. |
| Cover image                   | <img src="/img/figures/first-steps/cover-node-red.png" alt="Node-RED Cover Image" width="200" /> |

Your first offering is now in the list:
![first-steps-step4-overview-with-new-offering](/img/figures/first-steps/first-steps-step4-overview-with-new-offering.png)

## Create a version of a service offering

Click **Add version** (`+`) in the row of your new offering. The wizard for a new version opens. For your first version
enter the version number `1.0.0`, select `Docker Compose` as **Deployment type** and click **Next**:

![First step of the version wizard](/img/figures/first-steps/first-steps-step4-wizard-step1-result.png)

In the next steps you need to enter some Docker Compose related information. Download the three files
<a :href="withBase('/files/first-steps/docker-compose/docker-compose.yml')" download="docker-compose.yml">docker-compose.yml</a>,
<a :href="withBase('/files/first-steps/docker-compose/dot-env.txt')" download=".env">.env</a> and
<a :href="withBase('/files/first-steps/docker-compose/env.list')" download="env.list">env.list</a> or create them with the following content:

`docker-compose.yml`

```yaml
version: "3"

services:
  node-red:
    image: nodered/node-red:2.2.2
    env_file:
      - env.list
    ports:
      - "${NODERED_PORT}:1880"
```

`.env`

```
NODERED_PORT=1880
```

`env.list`

```
TZ=Europe/Berlin
```

Upload the files (the fields for `.env` and `env.list` appear after you have selected the `docker-compose.yml`):
1) `docker-compose.yml` in **Compose file (.yml or .yaml)**
   ![Compose file in the wizard](/img/figures/first-steps/first-steps-step4-wizard-step2-docker-compose.png)

2) `.env` in **Select .env**. Switch on **Service option** for `NODERED_PORT`:
   ![.env file in the wizard](/img/figures/first-steps/first-steps-step4-wizard-step2-dot-env.png)

3) `env.list` in **Select env.list**. Switch on **Service option** for `TZ`:
   ![Environment variable file in the wizard](/img/figures/first-steps/first-steps-step4-wizard-step2-env-list.png)

If your Docker Compose workload needs credentials to pull the images, select them in the field **Registry access**. This
example needs none, so leave the field empty.

Click **Next**. All environment variables marked as **Service option** become service options of the version. Service
options are values that users can change when they deploy the service. For this example enter the following information
for the two service options:

| Key | Description | Type | Editable |
|---|---|---|---|
| `NODERED_PORT` | Port of Node-RED | Port | yes |
| `TZ` | Time zone | Text | yes |

![Service options in the wizard](/img/figures/first-steps/first-steps-step4-wizard-step3.png)

The service options are arranged in groups. The variables from `.env` and `env.list` each get a group of their own. You
can add groups with **Add group** and drag options from one group to another. For this example keep the groups as they are.

Click **Next** to go to the requirements. Requirements are used to find the right device for a service that needs
specific hardware or software. This example has none, so click **Create** to create the version.

![Offering with its first version](/img/figures/first-steps/first-steps-step4-final-result.png)
