# Contributing

Contributions of all kinds are welcome: bug reports, feature ideas, documentation improvements and code. The binding
rules are in [CONTRIBUTING.md](https://github.com/eclipse-slm/slm/blob/develop/CONTRIBUTING.md) in the repository; this
page gives an overview.

## Before you start

- **Eclipse Contributor Agreement.** SLM is an Eclipse Foundation project. Sign the
  [ECA](https://www.eclipse.org/legal/ECA.php) with the e-mail address you use for your commits and link your GitHub
  account in your Eclipse profile – otherwise pull requests cannot be merged.
- **Discuss larger changes first.** Open an [issue](https://github.com/eclipse-slm/slm/issues) to describe what you plan.
  This avoids duplicate work and surprises in the review.
- **Security issues** are reported privately, see the
  [security policy](https://github.com/eclipse-slm/slm/blob/develop/SECURITY.md).

## Branching model

```text
main ─────●──────────────────────●───────────▶  releases (tagged)
           \                    /
develop ────●───●───●───●──────●───●────────▶  integration, SNAPSHOT builds
                 \     /  \       /
feature/xyz       ●───●    ●─────●              feature / fix branches
```

| Branch | Purpose | CI result |
|---|---|---|
| `main` | Released versions | Release artifacts and images, documentation for the release |
| `develop` | Integration branch | `SNAPSHOT` artifacts and images, staging deployment, latest documentation |
| `feature/*`, `fix/*` | Changes, branched from `develop` | Images tagged with the branch name, e.g. `ghcr.io/eclipse-slm/slm/ui:feature-xyz` |
| `release/*` | Release preparation | see [Release process](./release-process) |

## Pull request checklist

- [ ] Branch is based on `develop`, the pull request targets `develop`.
- [ ] `mvn clean verify -Ddocker.image.skip=true` passes locally (UI changes: `npm --prefix ui run lint` and `test:unit`).
- [ ] Tests were added or updated.
- [ ] Changed REST APIs: [OpenAPI specifications](./openapi-specifications) regenerated.
- [ ] User-visible changes are documented in `docs/` (see [Documentation](./documentation)).
- [ ] The description explains *what* changed and *why*, and references the issue (`Fixes #123`).

Branch images make it easy to test your change on a real instance: set the image of the changed component in the
installer [configuration](/docs/operations/configuration#per-component).

## Where to go next

- [Development environment](./development-environment) – build, test and run SLM locally
- [Project structure](./project-structure) – how the repository is organized
- [Design models](./design-models) – state machines and data models
