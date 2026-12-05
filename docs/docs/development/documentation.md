# Documentation

This documentation is built with [VitePress](https://vitepress.dev/) from the `docs/` folder of the repository and
published on GitHub Pages at [eclipse-slm.github.io/slm](https://eclipse-slm.github.io/slm/).

## Run locally

Requires Node.js 20.19 or newer (Vite 7); older versions fail with `crypto.hash is not a function`.

```sh
cd docs
npm install --legacy-peer-deps   # vitepress-plugin-tabs declares a peer dependency on VitePress 1
npm run dev                      # live preview on http://localhost:5173/slm/
npm run build                    # production build into docs/.vitepress/dist
npm run preview                  # serve the production build
```

## Structure

```text
docs/
├── index.md                       # landing page (renders the SlmLanding component)
├── docs/
│   ├── getting-started/           # overview, concepts, architecture, installation, tutorial
│   ├── usage/                     # user guide, one folder per area
│   ├── operations/                # configuration, ports, certificates, troubleshooting
│   └── development/               # contributor documentation
├── public/                        # static files: images (img/), downloads (files/)
└── .vitepress/
    ├── config.mts                 # site config, navigation and sidebar
    ├── components/versions.vue    # version switcher in the navigation bar
    └── theme/                     # theme extensions, landing page component, brand colors
```

## Writing guidelines

- Write in English, in the second person ("Click **Order** …"), and keep sentences short.
- Put each new page into the sidebar in `.vitepress/config.mts`.
- Use the placeholder `<host>` for the SLM hostname.
- Mark navigation paths in the UI with the `GO TO` box:
  ```md
  ::: info GO TO
  Devices > Instances
  :::
  ```
- Use `::: tip`, `::: warning` and `::: danger` boxes sparingly and only for information that really matters.
- Store screenshots under `public/img/figures/<section>/` and reference them with an absolute path (`/img/figures/...`).
  Link downloads as Markdown links (`[file](/files/...)`) so that the base path is added automatically.
- Draw diagrams with [draw.io](https://www.drawio.com) instead of ASCII art. Store them under `public/img/diagrams/`
  as `.drawio` source plus an SVG export with an embedded copy of the diagram (*File → Export as → SVG*, option
  *Include a copy of my diagram*), so the SVG itself can be opened and edited in draw.io. Reference the SVG in the page.
- Versions and ports of components are defined once as global properties in `.vitepress/theme/index.ts` and used in
  pages as <code v-pre>{{ $slm.ports.resourceManagement }}</code>. Update them there when the stack changes.

## Publishing and versions

The workflow [`build-docs.yml`](https://github.com/eclipse-slm/slm/blob/develop/.github/workflows/build-docs.yml)
builds the documentation on every push to `main` and `develop` and publishes it to the root of the `github-pages`
branch. When a GitHub release is published, the documentation is additionally published under `/version/<major.minor>/`.
The version switcher in the navigation bar lists all versions found in the `github-pages` branch.
