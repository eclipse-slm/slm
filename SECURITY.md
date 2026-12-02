# Security Policy

The Eclipse Service Lifecycle Management project follows the
[Eclipse Foundation Vulnerability Reporting Policy](https://www.eclipse.org/security/policy/).

## Supported versions

Security fixes are provided for the latest release and the `develop` branch.

## Reporting a vulnerability

**Please do not report security vulnerabilities through public GitHub issues, discussions or pull requests.**

Report them privately to the Eclipse Foundation Security Team via e-mail to
[security@eclipse-foundation.org](mailto:security@eclipse-foundation.org).

Please include as much of the following information as possible:

- affected version(s) and component(s),
- a description of the vulnerability and its impact,
- steps to reproduce or a proof of concept,
- any known mitigations.

The project team and the Eclipse Foundation Security Team will acknowledge your report, keep you informed about the
progress and coordinate the disclosure with you.

## Security notes for operators

- Change the default passwords (`fabos`, Keycloak `admin`, AWX `admin`) after installation.
- Expose only ports 80 and 443 to users, see
  [Ports and endpoints](https://eclipse-slm.github.io/slm/docs/operations/ports-and-endpoints).
