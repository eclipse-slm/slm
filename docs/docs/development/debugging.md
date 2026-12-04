---
permalink: /docs/development/debugging/
---

# Debugging

## Failing Jobs
An overview of all jobs can be found in the `Jobs` section. The status column can determine whether a job failed or was successful. A job can have the statuses `PENDING`, `PREPARING`, `RUNNING`, `SUCCESSFUL`, `FAILED`, `CANCELED` and `TIMED_OUT`. If a job has failed, more details can be found in the job detail view. 

![failing-jobs-slm-overview](/img/figures/development/failing-jobs-slm-overview.png)

### Job detail view

Select a job in the `Jobs` section to open its detail view. It shows the job details (status, error code and message, resource, timestamps), the events of the playbook run, the recap per host and the log output. While a job is running, the log is streamed live; a running job can be canceled. The logs of jobs that finished longer ago than the [log retention period](/docs/operations/ansible-service#job-log-retention) (default 90 days) are removed; the detail view then shows when the log was removed, the job itself and its events are kept. When contacting the developers regarding a problem, attach the log of the job and a screenshot of the job view.

Jobs are executed by the [Ansible Service](/docs/operations/ansible-service). A job fails with an error code and message already before the playbook starts, if for example the repository cannot be fetched, a Vault secret is not accessible or the requested image is not allowed.

### Ansible Service API

The same information is available via the REST API of the Ansible Service (`https://<<your-slm-host>>/ansible-service`, Swagger UI `/ansible-service/swagger-ui/index.html`, see [API](/docs/usage/common/api#ansible-service)):

| Endpoint | Description |
|---|---|
| `GET /jobs/{jobId}` | Status, error code and message, artifact data (results of `set_stats`) |
| `GET /jobs/{jobId}/events` | Events of the playbook run (tasks, hosts, recap) |
| `GET /jobs/{jobId}/logs` | Complete log |
| `GET /jobs/{jobId}/logs/stream` | Live log (Server-Sent Events) |
| `POST /jobs/{jobId}/cancel` | Cancel a job |

Secrets are masked (`********`) in logs, events and artifact data. Secret values shorter than 4 characters cannot be masked.

### Job containers
Every job runs in a container with the label `slm.job-id=<jobId>` in the Docker network `slm-jobs` on the Docker host. The container is removed after the job. The logs of the service itself can be inspected with `docker logs eclipse-slm-ansible-service-1`.

Typical causes of failing jobs:
* The image `ghcr.io/eclipse-slm/ansible-ee-<name>:<capability tag>` cannot be pulled (no internet access, tag does not exist). Jobs install nothing at start, see [Playbook authors](/docs/development/playbook-migration).
* A playbook uses a collection or role that is not contained in the image of the capability (`couldn't resolve module/action`).
* A play with `hosts: all` also targets `localhost`, see [Playbook authors](/docs/development/playbook-migration#hosts-all-includes-localhost).
* `401`/`403` when creating jobs: audience or issuer of the token does not match, see [Ansible Service](/docs/operations/ansible-service#callers-and-tokens).
