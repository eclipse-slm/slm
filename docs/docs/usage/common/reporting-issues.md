# Reporting Issues

Bugs, questions and feature requests are tracked in the [GitHub issue tracker](https://github.com/eclipse-slm/slm/issues).
Please use the templates offered when you [open a new issue](https://github.com/eclipse-slm/slm/issues/new/choose).

A good bug report contains:

- the SLM version (image tag of the SLM containers, e.g. `docker ps`),
- what you did, what you expected and what happened instead,
- relevant logs, e.g. `docker logs eclipse-slm-<component>-1`, and for failing jobs the job log from the
  job detail view (see [Troubleshooting](/docs/operations/troubleshooting#failing-jobs)),
- screenshots if the problem is visible in the UI.

**About SLM** in the menu lists the version, the variant and the components of your installation with their state. Click
**Copy details** and paste them into the issue.

::: danger Security vulnerabilities
Do **not** report security vulnerabilities in public issues. Follow the
[security policy](https://github.com/eclipse-slm/slm/blob/develop/SECURITY.md) instead.
:::
