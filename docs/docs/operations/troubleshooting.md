# Troubleshooting

## Getting an overview

All SLM containers belong to the Docker Compose project `eclipse-slm`:

```sh
docker ps -a --filter "label=com.docker.compose.project=eclipse-slm" \
  --format "table {{.Names}}\t{{.Status}}"
```

Init containers (`*-init-1`) are expected to be in state `Exited (0)` once they have imported their content; the
Resource Management initializer keeps running and retries failed entries every 10 minutes until all are imported. All
other containers should be `Up`. Job containers of the Ansible Service are not part of the Compose project; they carry
the label `slm.job-id` and are removed when the job ends. Logs of a single component:

```sh
docker logs -f eclipse-slm-resource-management-1
```

The backend services register themselves in Consul including health checks, so their health is also visible in the
Consul UI (`https://consul.<host>` or `http://<host>:{{ $consul.ports.http }}`).

## Failing jobs

Installing capabilities, running profilers and deploying services is executed as jobs of the
[Ansible Service](./ansible-service). **Jobs** in the UI lists all jobs. The column **Status**
shows whether a job failed or was successful; click a status above the list to show only these jobs.

![failing-jobs-slm-overview](/img/figures/development/failing-jobs-slm-overview.png)

Click a job to open its page. For a failed job it shows the cause and what you can do next. **Progress** lists the steps of
the playbook, **Log** the complete log, **Events** the events of the run and **Recap** the result per host. Progress and
log of a running job are updated live. Attach the log and a screenshot of the job view when
[reporting an issue](/docs/usage/common/reporting-issues). Administrators find all jobs of the realm and the state of
the execution environment images under **Admin → Ansible Service**. The logs of finished jobs are removed after the
[log retention period](./ansible-service#job-log-retention) (default 90 days); the job itself is kept.

How to analyze failing jobs via the API, the job containers and the typical causes are described in
[Debugging Jobs](/docs/development/debugging).

Things worth checking first:

- The SSH user of the resource must be in group `sudo`.
- The resource needs access to the package and container registries used by the capability or service.
- The resource's operating system must be supported by the capability.

## Known issues

### Browser shows a certificate warning

SLM uses its own certificate authority. Trust the SLM root CA as described in
[HTTPS and certificates](./https-and-certificates).

### Login fails or redirects in a loop

- Make sure the hostname used in the browser is exactly the `SLM_HOSTNAME` used during installation (lowercase).
- Make sure the hostname resolves to the SLM host on your client (DNS or `/etc/hosts`).

### Default deployment capabilities are missing

During the first start the init container `resource-management-init` imports the default capabilities and profilers
from their Git repositories. Failed entries (e.g. GitHub not reachable) are retried every 10 minutes; until then no
deployment capabilities are available in the UI. Check the log of the container
(`docker logs eclipse-slm-resource-management-init-1`) for the reason:

<figure>
    <img src='/img/figures/installation/known-issues-missing-dcs-dc-button-disabled.png' alt="Actions menu of a device without capabilities">
    <figcaption>The entry <b>Capabilities</b> in the actions menu of a device is disabled because no capabilities are available</figcaption>
</figure>

To retry immediately, start the init container again:

```sh
docker start -a eclipse-slm-resource-management-init-1
```

The container imports the capabilities and stops by itself. After reloading the UI, the capabilities are available:

<figure>
    <img src='/img/figures/installation/known-issues-missing-dcs-dc-button-enabled.png' alt="Actions menu of a device with capabilities">
    <figcaption>The entry <b>Capabilities</b> is enabled</figcaption>
</figure>

The same applies to the default service offerings, which are imported by `eclipse-slm-service-management-init-1`.

### The Admin section is not visible

Only users with the Keycloak realm role `slm-admin` see **Admin** in the menu. See
[First Steps – Step 3](/docs/getting-started/first-steps/step3-create-service-vendor#make-default-user-an-admin).

## Reporting issues

If you cannot solve a problem, please open an issue on
[GitHub](https://github.com/eclipse-slm/slm/issues/new/choose) and include the SLM version, the relevant container logs
and – for failing jobs – the job log.
