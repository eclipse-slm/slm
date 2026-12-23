<script setup>
import { withBase } from 'vitepress'
</script>

# Import

Content can be imported into an SLM instance instead of creating it manually: service offerings into the Service
Management, devices and capability assignments into the Resource Management.

## Service Management

Service offerings are imported by the init container `service-management-init` during the start-up of the stack. It reads
offerings (folders containing a [`fabos.yaml`](/docs/usage/service-management/service-offerings#git-based-service-offerings))
from Git repositories and local directories.

The sources are configured in the installer [configuration](/docs/operations/configuration):

```yaml
# env.override.yml
SERVICE_MANAGEMENT:
  INITIALIZATION_GIT_REPOS: >-
    https://github.com/eclipse-slm/slm-service-catalog-content.git,myGitUser:myAccessToken@https://git.example.org/my/offerings.git
  INITIALIZATION_LOCAL_DIRECTORIES: /my/local/dir1,/my/local/dir2
```

| Key | Description |
|---|---|
| `INITIALIZATION_GIT_REPOS` | Comma separated list of Git repositories. Default is the public [service offering content repository](https://github.com/eclipse-slm/slm-service-catalog-content). Each entry is `[{username}:{passwordOrAccessToken}@]{repositoryUrl}[:{branchOrTag}]`; credentials are needed for private repositories only. |
| `INITIALIZATION_LOCAL_DIRECTORIES` | Comma separated list of directories. The paths refer to the file system of the `service-management-init` container, so the directories must be mounted into it. |

### Private repositories

To keep the access token out of the repository list, an entry may contain placeholders `${NAME}`. They are replaced
by the environment variable `NAME` of the init container, which is set with `INIT.ADDITIONAL_ENVIRONMENT`:

```yaml
# env.override.yml
SERVICE_MANAGEMENT:
  INITIALIZATION_GIT_REPOS: >-
    https://github.com/eclipse-slm/slm-service-catalog-content.git,${GIT_USER}:${GIT_TOKEN}@https://github.com/my-org/my-offerings.git:main
  INIT:
    ADDITIONAL_ENVIRONMENT:
      GIT_USER: x-access-token
      GIT_TOKEN: github_pat_...
```

For GitHub, a fine-grained personal access token with read access to the contents of the repository is sufficient;
the username is not checked (e.g. `x-access-token`). An entry whose variables are not set is skipped with a warning,
the other repositories are imported anyway. Credentials are never logged. The same placeholders work in `address`, `username`
and `password` of the `service-repositories.yaml` of a content repository, e.g. for the credentials of a private
container registry (service repository of type `DOCKER_REGISTRY`).

To run the import again on a running instance, restart the init container:

```sh
docker start -a eclipse-slm-service-management-init-1
```

::: tip
Imported offerings are regular offerings. For offerings that should stay synchronized with a Git repository (new tags
become new versions automatically), use [Git-based service offerings](/docs/usage/service-management/service-offerings#git-based-service-offerings)
instead.
:::

## Resource Management

Devices and their capabilities can be imported from an Excel file via the importer API of the Resource Management:

```text
https://<host>/resource-management/importer
```

Use <a :href="withBase('/files/importer/devices.xlsx')" download="devices.xlsx">devices.xlsx</a> as template. The importer
reads the sheet `Devices` (and `Locations`, `Capabilities` for the referenced entries) and expects the following columns:

| Column | Type | Optional | Description |
|---|---|---|---|
| Name | string | no | Device display name in the Excel file |
| Hostname | string | no | Hostname of the device |
| IP Address | string | no | IP address of the device |
| Is Resource | string | no | Import flag. Use `yes` to import the row as device |
| Resource ID | UUID | no | Unique ID of the device |
| Connection Type | string | yes | Remote access connection type (e.g. `ssh`) |
| Connection Port | number | yes | Remote access port (e.g. `22`) |
| Username | string | yes | Remote access username |
| Password | string | yes | Remote access password |
| Location ID | UUID | yes | ID of the location from the `Locations` sheet |
| Asset ID | string | yes | Asset identifier of the device |
| Firmware Version | string | yes | Firmware version of the device |
| Capabilities | JSON array of strings | yes | Capability names from the `Capabilities` sheet, e.g. `["BaseConfig", "Docker:skip"]`. The suffix `:skip` links the capability without installing it. |

Both endpoints need the full path of the owner group, which is `/users/<keycloak-user-id>` for a user's personal group,
and an access token (see [API](/docs/usage/common/api#authentication)).

### Import devices

Only administrators (role `slm-admin`) can add or rename locations with an import. For other users, all entries of the
sheet `Locations` must already exist with the same name; otherwise the import is rejected with 403 and nothing is
imported.

```sh
curl --request POST \
  --url https://<host>/resource-management/importer/resources \
  --header 'Authorization: Bearer <access_token>' \
  --form 'file=@devices.xlsx' \
  --form 'fullPathOwnerGroupId=/users/266a635c-cbeb-426d-b833-dfab1f8364ba'
```

### Import capabilities

Installs or links the capabilities listed in the `Capabilities` column on the imported devices.

```sh
curl --request POST \
  --url https://<host>/resource-management/importer/capabilities \
  --header 'Authorization: Bearer <access_token>' \
  --form 'file=@devices.xlsx' \
  --form 'fullPathOwnerGroupId=/users/266a635c-cbeb-426d-b833-dfab1f8364ba' \
  --form 'forceInstall=true'
```

`forceInstall=true` installs all capabilities again, even if they are already linked to the device. This can be used to
update the capabilities of devices. Default is `false`.
