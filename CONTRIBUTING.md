# Contributing to Eclipse SLM

Thanks for your interest in the Eclipse Service Lifecycle Management (SLM)! Contributions of all kinds are welcome:
bug reports, feature ideas, documentation improvements and code.

## Project resources

- Documentation: https://eclipse-slm.github.io/slm/
- Source code: https://github.com/eclipse-slm/slm
- Issue tracker: https://github.com/eclipse-slm/slm/issues
- Project page: https://projects.eclipse.org/projects/dt.slm

## Eclipse Contributor Agreement

SLM is an [Eclipse Foundation](https://www.eclipse.org) project. Before your contribution can be accepted, you must
electronically sign the [Eclipse Contributor Agreement (ECA)](https://www.eclipse.org/legal/ECA.php):

1. Create an account at [accounts.eclipse.org](https://accounts.eclipse.org) using the e-mail address you use for your
   Git commits.
2. Sign the ECA in your account profile.
3. Add your GitHub username to your Eclipse account.

The ECA check runs automatically on every pull request.

## Reporting issues

Use the [issue templates](https://github.com/eclipse-slm/slm/issues/new/choose) for bug reports and feature requests.
Please include the SLM version, steps to reproduce and relevant logs.

**Security vulnerabilities must not be reported in public issues**, see [SECURITY.md](SECURITY.md).

## Development workflow

| Branch | Purpose |
|---|---|
| `main` | Released versions, tagged with the release version |
| `develop` | Integration branch, every push produces `SNAPSHOT` artifacts and images |
| `feature/<topic>` | New features, branched from `develop` |
| `fix/<topic>` | Bug fixes, branched from `develop` |
| `release/<version>` | Release preparation, see [RELEASE.md](RELEASE.md) |

1. Fork the repository (or create a branch if you are a committer) from `develop`.
2. Make your changes. Keep pull requests focused on one topic.
3. Add or update tests and documentation (`docs/`).
4. Make sure the build passes: `mvn clean verify -Ddocker.image.skip=true` (Docker must be running for integration tests).
5. Open a pull request against `develop` and describe *what* you changed and *why*.

CI builds and tests every pull request. For `feature/*` and `fix/*` branches in the main repository, container images
tagged with the branch name (e.g. `ghcr.io/eclipse-slm/slm/ui:feature-my-topic`) are published, which makes it easy to
test a branch on a real instance.

The [developer documentation](https://eclipse-slm.github.io/slm/docs/development/development-environment) explains how
to set up a development environment and how the repository is structured.

## Coding guidelines

- Follow the existing structure and code style of the module you are changing.
- New REST endpoints must be documented with OpenAPI annotations; regenerate the specifications as described in
  [OpenAPI specifications](https://eclipse-slm.github.io/slm/docs/development/openapi-specifications).
- Write commit messages in the imperative mood ("Add capability import from Git") and reference issues where applicable
  (`Fixes #123`).

## License

By contributing you agree that your contributions are licensed under the [Apache License 2.0](LICENSE).
