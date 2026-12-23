import { defineConfig } from 'vitepress'
import { tabsMarkdownPlugin } from 'vitepress-plugin-tabs'
import lightbox from "vitepress-plugin-lightbox"

const repo = 'https://github.com/eclipse-slm/slm'
const onlineDocs = 'https://eclipse-slm.github.io/slm/'

// Two ways to publish the docs:
// - GitHub Pages (default): served below /slm/, every release below /slm/version/X.Y/ (VERSION_PATH)
// - bundled with an installation (docs image): DOCS_BASE sets the path the site is served at (e.g. /docs/) and
//   DOCS_VERSION the SLM version it belongs to; the version menu then links to the online docs of all versions
const bundled = !!process.env.DOCS_BASE
const base = process.env.DOCS_BASE || `/slm${process.env.VERSION_PATH || '/'}`
const versionNav = bundled
  ? {
      text: process.env.DOCS_VERSION || 'bundled',
      items: [{ text: 'Online documentation (all versions)', link: onlineDocs }]
    }
  : { component: "versions" }

// https://vitepress.dev/reference/site-config
export default defineConfig({
  title: "Eclipse SLM",
  description: "Eclipse Service Lifecycle Management (SLM) – manage software services in production environments from release to decommissioning: onboard heterogeneous resources, publish services in a self-service catalog and deploy them automatically.",
  base,
  lang: 'en-US',
  cleanUrls: false,
  // needs the git history, which the docs image build does not have
  lastUpdated: !bundled,
  // Internal design specs and implementation plans: kept in the repository, not part of the published docs
  // (their prose contains generic types like Map<UUID, String>, which Vue would parse as HTML tags)
  srcExclude: ['**/README.md', 'superpowers/**'],
  head: [
    ['link', { rel: 'icon', href: `${base}favicon.ico` }],
    // Width of the text the reader chose (theme/components/ContentWidth.vue), before the page is shown
    ['script', {}, "try{const w=localStorage.getItem('slm-docs-width');if(['narrow','medium','wide'].includes(w))document.documentElement.dataset.slmWidth=w}catch{}"],
    ['meta', { name: 'theme-color', content: '#00a0e3' }],
    ['meta', { property: 'og:type', content: 'website' }],
    ['meta', { property: 'og:title', content: 'Eclipse Service Lifecycle Management' }],
    ['meta', { property: 'og:description', content: 'Open-source platform to manage software services on the shop floor – from release to retirement.' }],
  ],
  markdown: {
    // the default themes have too little contrast (comments, constants) on the surfaces of our theme
    theme: { light: 'github-light-default', dark: 'github-dark-default' },
    config(md) {
      md.use(tabsMarkdownPlugin);
      md.use(lightbox, {});
    }
  },
  themeConfig: {
    // https://vitepress.dev/reference/default-theme-config
    siteTitle: "",
    logo: {
     light: '/img/logo.svg',
     dark: '/img/logo_on_dark.png'
    },

    nav: [
      { text: 'Getting Started', link: '/docs/getting-started/', activeMatch: '/docs/getting-started/' },
      { text: 'User Guide', link: '/docs/usage/', activeMatch: '/docs/usage/' },
      { text: 'Operations', link: '/docs/operations/', activeMatch: '/docs/operations/' },
      { text: 'Development', link: '/docs/development/contributing', activeMatch: '/docs/development/' },
      {
        text: 'Links',
        items: [
          { text: 'Releases', link: `${repo}/releases` },
          { text: 'Issues', link: `${repo}/issues` },
          { text: 'Eclipse Project', link: 'https://projects.eclipse.org/projects/dt.slm' },
        ]
      },
      versionNav
    ],

    search: {
      provider: "local"
    },

    editLink: {
      pattern: `${repo}/edit/develop/docs/:path`,
      text: 'Edit this page on GitHub'
    },

    outline: {
      level: [2, 3]
    },

    sidebar:  {
      '/docs/': [
        {
          text: 'Getting Started',
          collapsed: false,
          items: [
            { text: "Welcome", link: "/docs/getting-started/" },
            { text: "Overview", link: "/docs/getting-started/overview" },
            { text: "Concepts", link: "/docs/getting-started/concepts" },
            { text: "Architecture", link: "/docs/getting-started/architecture" },
            { text: "Installation", link: "/docs/getting-started/installation" },
            {
              text: "First Steps",
              link: "/docs/getting-started/first-steps/",
              collapsed: true,
              items: [
                { text: "Step 1: Add Resource", link: "/docs/getting-started/first-steps/step1-add-resource" },
                { text: "Step 2: Install Deployment Capability", link: "/docs/getting-started/first-steps/step2-install-deployment-capability" },
                { text: "Step 3: Create Service Vendor", link: "/docs/getting-started/first-steps/step3-create-service-vendor" },
                { text: "Step 4: Create Service Offering", link: "/docs/getting-started/first-steps/step4-create-service-offering" },
                { text: "Step 5: Deploy Service", link: "/docs/getting-started/first-steps/step5-deploy-service" }
              ]
            },
            { text: "Import", link: "/docs/getting-started/import" },
          ],
        },
        {
          text: 'User Guide',
          collapsed: true,
          items: [
            { text: "Overview", link: "/docs/usage/" },
            {
              text: "Common",
              collapsed: true,
              items: [
                { text: "User Management", link: "/docs/usage/common/user-management" },
                { text: "Credential Management", link: "/docs/usage/common/credential-management" },
                { text: "API", link: "/docs/usage/common/api" },
                { text: "Reporting Issues", link: "/docs/usage/common/reporting-issues" },
              ]
            },
            {
              text: "Resource Management",
              collapsed: true,
              items: [
                { text: "Devices", link: "/docs/usage/resource-management/devices" },
                { text: "Capabilities", link: "/docs/usage/resource-management/capabilities" },
                { text: "Clusters", link: "/docs/usage/resource-management/clusters" },
                { text: "Discovery", link: "/docs/usage/resource-management/discovery" },
                { text: "Profiler", link: "/docs/usage/resource-management/profiler" },
                { text: "Target Runtime", link: "/docs/usage/resource-management/target-runtime" },
                { text: "Firmware Update", link: "/docs/usage/resource-management/firmware-update" },
                { text: "Who May Start Jobs", link: "/docs/usage/resource-management/job-permissions" },
              ]
            },
            {
              text: "Service Management",
              collapsed: true,
              items: [
                { text: "Service Offerings", link: "/docs/usage/service-management/service-offerings" },
                { text: "Access to Service Instances", link: "/docs/usage/service-management/service-instance-access" },
                { text: "Service Rollouts", link: "/docs/usage/service-management/service-rollouts" },
                { text: "Change Requests", link: "/docs/usage/service-management/change-requests" },
                { text: "Production Windows", link: "/docs/usage/service-management/production-windows" },
                { text: "Autonomy Policies", link: "/docs/usage/service-management/autonomy-policies" },
                { text: "Change Log", link: "/docs/usage/service-management/change-log" }
              ]
            },
          ],
        },
        {
          text: 'Operations',
          collapsed: true,
          items: [
            { text: "Overview", link: "/docs/operations/" },
            { text: "Configuration", link: "/docs/operations/configuration" },
            { text: "Ports and Endpoints", link: "/docs/operations/ports-and-endpoints" },
            { text: "HTTPS and Certificates", link: "/docs/operations/https-and-certificates" },
            { text: "Ansible Service", link: "/docs/operations/ansible-service" },
            { text: "Troubleshooting", link: "/docs/operations/troubleshooting" },
          ],
        },
        {
          text: 'Development',
          collapsed: true,
          items: [
            { text: "Contributing", link: "/docs/development/contributing" },
            { text: "Development Environment", link: "/docs/development/development-environment" },
            { text: "Playbook authors", link: "/docs/development/playbook-migration" },
            { text: "Debugging Jobs", link: "/docs/development/debugging" },
            { text: "Project Structure", link: "/docs/development/project-structure" },
            { text: "OpenAPI Specifications", link: "/docs/development/openapi-specifications" },
            { text: "Design Models", link: "/docs/development/design-models" },
            { text: "Documentation", link: "/docs/development/documentation" },
            { text: "Release Process", link: "/docs/development/release-process" },
           ],
        },
      ]
    },

    socialLinks: [
      { icon: 'github', link: repo }
    ],

    footer: {
      message: 'Released under the <a href="https://github.com/eclipse-slm/slm/blob/main/LICENSE">Apache License 2.0</a>. ' +
        '<a href="https://www.eclipse.org/legal/privacy/">Privacy Policy</a> · ' +
        '<a href="https://www.eclipse.org/legal/terms-of-use/">Terms of Use</a> · ' +
        '<a href="https://www.eclipse.org/legal/copyright/">Copyright Agent</a> · ' +
        '<a href="https://www.eclipse.org/legal/">Legal</a>',
      copyright: 'Copyright © Eclipse Foundation and the Eclipse SLM contributors'
    }
  }
})
