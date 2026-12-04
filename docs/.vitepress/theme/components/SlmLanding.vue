<script setup lang="ts">
import { withBase } from 'vitepress'

const repo = 'https://github.com/eclipse-slm/slm'

const phases = [
  {
    key: 'release',
    title: 'Release',
    text: 'Publish services as versioned offerings – via wizard or straight from tagged Git repositories.'
  },
  {
    key: 'deploy',
    title: 'Deploy',
    text: 'Match service requirements against resource capabilities and roll out with one click.'
  },
  {
    key: 'operate',
    title: 'Operate',
    text: 'Track instances, jobs and resource state – described as Asset Administration Shells.'
  },
  {
    key: 'retire',
    title: 'Decommission',
    text: 'Undeploy cleanly and release resources for the next workload.'
  }
]

const features = [
  {
    icon: 'devices',
    title: 'Device Management',
    text: 'Industrial PCs, edge devices, servers and clusters in one inventory – onboarded, profiled and kept up to date.',
    link: '/docs/usage/resource-management/devices'
  },
  {
    icon: 'catalog',
    title: 'Service Catalog',
    text: 'Self-service portal for production software with vendors, categories, versions and configurable options.',
    link: '/docs/usage/service-management/service-offerings'
  },
  {
    icon: 'plug',
    title: 'Pluggable Deployment',
    text: 'Ansible-based deployment capabilities, for example for Docker, Docker Compose or Kubernetes – or your own.',
    link: '/docs/usage/resource-management/capabilities'
  },
  {
    icon: 'aas',
    title: 'Asset Administration Shell',
    text: 'Every device and service gets a digital twin based on the Asset Administration Shell, the Industry 4.0 standard.',
    link: '/docs/getting-started/concepts'
  }
]

const deviceFeatures = [
  {
    icon: 'M3 4h18v12H3zM8 20h8M12 16v4M12 7v6M9 10h6',
    title: 'Onboard any device',
    text: 'Linux and Windows machines via SSH or WinRM, API-based targets via HTTP – no agent required.',
    link: '/docs/usage/resource-management/devices'
  },
  {
    icon: 'M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14zM21 21l-5-5',
    title: 'Discover the shop floor',
    text: 'Scan the network with discovery drivers and add the devices you find.',
    link: '/docs/usage/resource-management/discovery'
  },
  {
    icon: 'M7 7h10v10H7zM10 10h4v4h-4zM9 3v4M15 3v4M9 17v4M15 17v4M3 9h4M3 15h4M17 9h4M17 15h4',
    title: 'Know what is out there',
    text: 'Profilers collect hardware, OS and peripheral information and publish it as AAS submodels.',
    link: '/docs/usage/resource-management/profiler'
  },
  {
    icon: 'M12 3v12M7 10l5 5 5-5M4 17v3h16v-3',
    title: 'Keep firmware current',
    text: 'Evaluate the update information of the manufacturers and roll out new firmware to your devices.',
    link: '/docs/usage/resource-management/firmware-update'
  },
  {
    icon: 'M10 3h4v4h-4zM3 17h4v4H3zM17 17h4v4h-4zM12 7v5M5 17v-5h14v5',
    title: 'Clusters from devices',
    text: 'Combine devices into Docker Swarm or Kubernetes clusters and scale them later.',
    link: '/docs/usage/resource-management/clusters'
  },
  {
    icon: 'M12 2 4 5v6c0 5 3.4 9.4 8 11 4.6-1.6 8-6 8-11V5zM9 12l2 2 4-4',
    title: 'Secure access',
    text: 'Credentials in Vault, per-device certificates from the built-in PKI, single sign-on with Keycloak.',
    link: '/docs/usage/common/credential-management'
  }
]

const integrations = [
  'Linux industrial PCs', 'Windows (SSH / WinRM)', 'Docker', 'Docker Compose', 'Docker Swarm',
  'Kubernetes', 'Portainer', 'Asset Administration Shell', 'IDTA submodels', 'Eclipse BaSyx',
  'Ansible', 'REST APIs'
]

const resources = [
  { icon: 'M4 4h6a2 2 0 0 1 2 2v14a2 2 0 0 0-2-2H4zM20 4h-6a2 2 0 0 0-2 2v14a2 2 0 0 1 2-2h6z', title: 'Documentation', text: 'Concepts, installation, user and developer guides.', href: '/docs/getting-started/', internal: true },
  { icon: 'M8 8l-4 4 4 4M16 8l4 4-4 4M14 5l-4 14', title: 'Source Code', text: 'Browse the code, star the project and follow development.', href: repo },
  { icon: 'M3 12V4h8l10 10-8 8zM7.5 7.5h.01', title: 'Releases', text: 'Release notes and container images on ghcr.io.', href: `${repo}/releases` },
  { icon: 'M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18zM12 8v5M12 16h.01', title: 'Issues & Ideas', text: 'Report bugs or request features on GitHub.', href: `${repo}/issues` },
  { icon: 'M6 3a2 2 0 1 0 0 4a2 2 0 1 0 0-4zM6 17a2 2 0 1 0 0 4a2 2 0 1 0 0-4zM18 17a2 2 0 1 0 0 4a2 2 0 1 0 0-4zM6 7v10M18 17V9a3 3 0 0 0-3-3h-4M13 4l-2 2 2 2', title: 'Contributing', text: 'Set up a dev environment and send your first pull request.', href: '/docs/development/contributing', internal: true },
  { icon: 'M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18zM3 12h18M12 3c3 3 3 15 0 18M12 3c-3 3-3 15 0 18', title: 'Eclipse Project', text: 'Governance, committers and project metadata.', href: 'https://projects.eclipse.org/projects/dt.slm' }
]

const link = (r: { href: string; internal?: boolean }) => (r.internal ? withBase(r.href) : r.href)
</script>

<template>
  <div class="slm-landing">
    <!-- HERO -->
    <section class="hero">
      <div class="hero-bg" aria-hidden="true">
        <div class="grid" />
        <div class="glow glow-a" />
        <div class="glow glow-b" />
      </div>

      <div class="container hero-inner">
        <div class="hero-copy">
          <a class="pill" href="https://projects.eclipse.org/projects/dt.slm" target="_blank" rel="noopener">
            <span class="dot" /> Eclipse Foundation Open Source Project
          </a>
          <h1>
            Manage devices and software on the shop floor,
            <span class="grad">from release to decommissioning.</span>
          </h1>
          <p class="lead">
            Eclipse Service Lifecycle Management (SLM) integrates and manages the industrial PCs, edge devices and
            servers in your factory – across vendors. Onboard and monitor heterogeneous devices, publish production
            software to a self-service catalog and deploy it automatically, where it fits.
          </p>
          <div class="actions">
            <a class="btn primary" :href="withBase('/docs/getting-started/installation')">Install SLM <span aria-hidden="true">→</span></a>
            <a class="btn ghost" :href="withBase('/docs/getting-started/')">Documentation</a>
            <a class="btn ghost" :href="repo" target="_blank" rel="noopener">
              <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path fill="currentColor" d="M12 .3a12 12 0 0 0-3.8 23.4c.6.1.8-.3.8-.6v-2c-3.3.7-4-1.6-4-1.6-.6-1.4-1.4-1.8-1.4-1.8-1-.7.1-.7.1-.7 1.2.1 1.8 1.2 1.8 1.2 1 1.8 2.8 1.3 3.5 1 0-.8.4-1.3.7-1.6-2.7-.3-5.5-1.3-5.5-6 0-1.2.5-2.3 1.3-3.1-.2-.4-.6-1.6 0-3.2 0 0 1-.3 3.4 1.2a11.5 11.5 0 0 1 6 0C17.3 4.6 18.3 5 18.3 5c.7 1.6.2 2.8.1 3.2.8.8 1.3 1.9 1.3 3.2 0 4.6-2.8 5.6-5.5 5.9.5.4.9 1.1.9 2.2v3.3c0 .3.1.7.8.6A12 12 0 0 0 12 .3"/></svg>
              GitHub
            </a>
          </div>
          <p class="hint">
            <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true"><path d="M20 6 9 17l-5-5" /></svg>
            Runs on a single Docker host – ready in minutes.
          </p>
        </div>

        <!-- Lifecycle orbit -->
        <div class="orbit-wrap" aria-hidden="true">
          <svg class="orbit" viewBox="0 0 400 400">
            <defs>
              <linearGradient id="ring" x1="0" y1="0" x2="1" y2="1">
                <stop offset="0" stop-color="#00A0E3" />
                <stop offset="1" stop-color="#0a6fb3" />
              </linearGradient>
              <radialGradient id="core" cx="50%" cy="50%" r="50%">
                <stop offset="0" stop-color="#00A0E3" stop-opacity=".55" />
                <stop offset="1" stop-color="#00A0E3" stop-opacity="0" />
              </radialGradient>
              <path id="loop" d="M200,60 a140,140 0 1,1 -0.1,0" />
            </defs>
            <circle cx="200" cy="200" r="120" fill="url(#core)" />
            <circle cx="200" cy="200" r="140" fill="none" stroke="url(#ring)" stroke-width="2" stroke-dasharray="4 8" class="spin" />
            <circle cx="200" cy="200" r="178" fill="none" stroke="rgba(255,255,255,.08)" stroke-width="1" />
            <circle cx="200" cy="200" r="98" fill="none" stroke="rgba(255,255,255,.08)" stroke-width="1" />
            <circle r="6" fill="#fff" class="runner">
              <animateMotion dur="9s" repeatCount="indefinite" rotate="auto"><mpath href="#loop" /></animateMotion>
            </circle>
            <text x="200" y="192" text-anchor="middle" class="core-t">SLM</text>
            <text x="200" y="216" text-anchor="middle" class="core-s">Service Lifecycle</text>
            <text x="200" y="232" text-anchor="middle" class="core-s">Management</text>
          </svg>
          <div class="node n-top"><span>01</span>Release</div>
          <div class="node n-right"><span>02</span>Deploy</div>
          <div class="node n-bottom"><span>03</span>Operate</div>
          <div class="node n-left"><span>04</span>Decommission</div>
          <div class="chip c1">industrial PC</div>
          <div class="chip c2">edge device</div>
          <div class="chip c3">edge cluster</div>
          <div class="chip c4">server</div>
          <div class="chip c5">Docker host</div>
          <div class="chip c6">Kubernetes</div>
          <div class="chip c8">virtual machine</div>
        </div>
      </div>

    </section>

    <!-- DEVICES -->
    <section class="section devices">
      <div class="container dev-wrap">
        <div class="dev-intro">
          <p class="eyebrow">Device management</p>
          <h2>Every device on the shop floor, in one place.</h2>
          <p class="muted">
            Manufacturing environments grow over years: machines and controllers from different manufacturers,
            industrial PCs of every generation, a few servers next to the line. SLM brings them into one inventory,
            describes each of them using the Asset Administration Shell and makes them ready to run software.
          </p>
        </div>
        <ul class="dev-list">
          <li v-for="d in deviceFeatures" :key="d.title">
            <a :href="withBase(d.link)">
              <div class="dev-head">
                <span class="dev-icon"><svg viewBox="0 0 24 24" aria-hidden="true"><path :d="d.icon" /></svg></span>
                <h3>{{ d.title }}</h3>
              </div>
              <p>{{ d.text }}</p>
            </a>
          </li>
        </ul>
      </div>
    </section>

    <!-- LIFECYCLE -->
    <section class="section alt">
      <div class="container">
        <p class="eyebrow">The lifecycle</p>
        <h2>One platform for every phase of your production software.</h2>
        <ol class="phases">
          <li v-for="(p, i) in phases" :key="p.key" class="phase">
            <div class="ph-num">0{{ i + 1 }}</div>
            <h3>{{ p.title }}</h3>
            <p>{{ p.text }}</p>
          </li>
        </ol>
      </div>
    </section>

    <!-- FEATURES (bento) -->
    <section class="section">
      <div class="container">
        <p class="eyebrow">Capabilities</p>
        <h2>Built for heterogeneous production environments.</h2>
        <div class="bento">
          <a v-for="f in features" :key="f.title" class="card" :href="withBase(f.link)">
            <div class="icon" :class="'i-' + f.icon">
              <svg v-if="f.icon === 'devices'" viewBox="0 0 24 24"><path d="M4 5h11v8H4zM2 15h15M19 8h3v11h-3z" /></svg>
              <svg v-else-if="f.icon === 'catalog'" viewBox="0 0 24 24"><path d="M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z" /></svg>
              <svg v-else-if="f.icon === 'plug'" viewBox="0 0 24 24"><path d="M9 2v6M15 2v6M6 8h12v4a6 6 0 0 1-12 0zM12 18v4" /></svg>
              <svg v-else viewBox="0 0 24 24"><path d="M12 2 3 7v10l9 5 9-5V7zM3 7l9 5 9-5M12 12v10" /></svg>
            </div>
            <h3>{{ f.title }}</h3>
            <p>{{ f.text }}</p>
            <span class="more">Learn more →</span>
          </a>
        </div>
      </div>
    </section>

    <!-- INTEGRATION -->
    <section class="section alt">
      <div class="container stack-wrap">
        <div>
          <p class="eyebrow">Vendor-neutral integration</p>
          <h2>Any manufacturer. Any software. One way to manage it.</h2>
          <p class="muted">
            SLM does not tie you to a hardware vendor or runtime. Devices of different manufacturers are integrated
            through open interfaces, software reaches them through pluggable deployment capabilities – for example
            containers or Kubernetes – and everything is described with the Asset Administration Shell, the open
            Industry 4.0 standard for digital twins. Open REST APIs connect SLM to the rest of your IT/OT landscape.
          </p>
          <a class="btn ghost-dark" :href="withBase('/docs/getting-started/concepts')">How it fits together →</a>
        </div>
        <ul class="chips" aria-label="Supported integrations">
          <li v-for="(s, i) in integrations" :key="s" class="tech" :style="{ animationDelay: (i * -0.4) + 's' }">{{ s }}</li>
        </ul>
      </div>
    </section>

    <!-- RESOURCES -->
    <section class="section">
      <div class="container">
        <p class="eyebrow">Get involved</p>
        <h2>Everything you need, one click away.</h2>
        <div class="res-grid">
          <a v-for="r in resources" :key="r.title" class="res" :href="link(r)"
             :target="r.internal ? undefined : '_blank'" :rel="r.internal ? undefined : 'noopener'">
            <h3><span class="dev-icon"><svg viewBox="0 0 24 24" aria-hidden="true"><path :d="r.icon" /></svg></span><span class="res-title">{{ r.title }}</span> <svg class="arrow" viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14M13 6l6 6-6 6" /></svg></h3>
            <p>{{ r.text }}</p>
          </a>
        </div>
      </div>
    </section>

    <!-- CTA -->
    <section class="cta">
      <div class="container cta-inner">
        <h2>Deploy your first service in minutes.</h2>
        <div class="cta-actions">
          <a class="btn primary" :href="withBase('/docs/getting-started/installation')">Install SLM →</a>
          <a class="btn ghost" :href="withBase('/docs/getting-started/first-steps/')">Start the tutorial →</a>
        </div>
      </div>
    </section>

    <footer class="foot">
      <div class="container foot-inner">
        <div>
          <div class="foot-brand">Eclipse <span>SLM</span></div>
          <p>Initially developed in the <a href="https://www.fab-os.org" target="_blank" rel="noopener">FabOS</a> research project.
            Licensed under the <a :href="repo + '/blob/main/LICENSE'" target="_blank" rel="noopener">Apache License 2.0</a>.</p>
        </div>
        <nav class="legal" aria-label="Eclipse Foundation legal">
          <a href="https://www.eclipse.org" target="_blank" rel="noopener">Eclipse Foundation</a>
          <a href="https://www.eclipse.org/legal/privacy/" target="_blank" rel="noopener">Privacy Policy</a>
          <a href="https://www.eclipse.org/legal/terms-of-use/" target="_blank" rel="noopener">Terms of Use</a>
          <a href="https://www.eclipse.org/legal/copyright/" target="_blank" rel="noopener">Copyright Agent</a>
          <a href="https://www.eclipse.org/legal/" target="_blank" rel="noopener">Legal</a>
        </nav>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.slm-landing {
  --brand: #00a0e3;
  --brand-deep: #004263;
  --deep: #0a6fb3;
  --ink: #06121c;
  overflow-x: hidden;
}
.container { max-width: 1200px; margin: 0 auto; padding: 0 24px; }

/* ---------- HERO ---------- */
.hero {
  position: relative;
  color: #e8f4fb;
  background: var(--ink);
  padding: 72px 0 56px;
  isolation: isolate;
}
.hero-bg { position: absolute; inset: 0; z-index: -1; overflow: hidden; }
.grid {
  position: absolute; inset: 0;
  background-image:
    linear-gradient(rgba(255,255,255,.05) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255,255,255,.05) 1px, transparent 1px);
  background-size: 48px 48px;
  mask-image: radial-gradient(ellipse at 60% 40%, #000 30%, transparent 75%);
}
.glow { position: absolute; border-radius: 50%; filter: blur(90px); opacity: .55; }
.glow-a { width: 520px; height: 520px; background: var(--brand); top: -160px; right: -60px; }
.glow-b { width: 420px; height: 420px; background: var(--brand-deep); bottom: -200px; left: -120px; opacity: .6; }

.hero-inner { display: grid; grid-template-columns: 1.1fr .9fr; gap: 48px; align-items: center; }
.pill {
  display: inline-flex; align-items: center; gap: 8px;
  font-size: 13px; font-weight: 500; color: #bfe6f7;
  padding: 6px 14px; border-radius: 999px;
  background: rgba(0,160,227,.12); border: 1px solid rgba(0,160,227,.35);
  text-decoration: none;
}
.pill .dot { width: 8px; height: 8px; border-radius: 50%; background: #3ee6a0; box-shadow: 0 0 10px #3ee6a0; }
h1 {
  margin: 22px 0 18px;
  font-size: clamp(2.2rem, 4.6vw, 3.6rem);
  line-height: 1.08; font-weight: 800; letter-spacing: -.03em; color: #fff;
}
.grad {
  background: linear-gradient(90deg, #4cc9ff, var(--brand) 45%, var(--deep));
  -webkit-background-clip: text; background-clip: text; color: transparent;
}
.lead { font-size: 1.13rem; line-height: 1.65; color: #a9c3d3; max-width: 600px; }
.actions { display: flex; flex-wrap: wrap; gap: 12px; margin-top: 30px; }
.hint { display: flex; align-items: center; gap: 8px; margin: 16px 0 0; font-size: 14px; color: #8fb3c7; }
.hint svg { fill: none; stroke: #3ee6a0; stroke-width: 2.5; stroke-linecap: round; stroke-linejoin: round; flex: none; }

.btn {
  display: inline-flex; align-items: center; gap: 8px;
  padding: 11px 22px; border-radius: 10px; font-weight: 600; font-size: 15px;
  text-decoration: none; transition: transform .15s ease, box-shadow .2s ease, background .2s ease;
}
.btn:hover { transform: translateY(-2px); }
.btn.primary {
  color: #fff; background: linear-gradient(135deg, var(--brand), #0072b5);
  box-shadow: 0 8px 30px -8px rgba(0,160,227,.7);
}
.btn.primary:hover { box-shadow: 0 12px 36px -8px rgba(0,160,227,.9); }
.btn.ghost { color: #e8f4fb; background: rgba(255,255,255,.06); border: 1px solid rgba(255,255,255,.16); }
.btn.ghost:hover { background: rgba(255,255,255,.12); }
.btn.ghost-dark {
  margin-top: 18px; color: var(--vp-c-brand-1); border: 1px solid var(--vp-c-divider);
  background: var(--vp-c-bg-soft);
}

/* orbit */
.orbit-wrap { position: relative; aspect-ratio: 1; max-width: 440px; width: 100%; justify-self: center; }
.orbit { width: 100%; height: 100%; overflow: visible; }
.spin { transform-origin: 200px 200px; animation: spin 40s linear infinite; }
.runner { filter: drop-shadow(0 0 8px #4cc9ff); }
.core-t { fill: #fff; font-size: 40px; font-weight: 800; letter-spacing: .04em; }
.core-s { fill: #8fb3c7; font-size: 10.5px; letter-spacing: .1em; text-transform: uppercase; }
.node {
  position: absolute; transform: translate(-50%, -50%);
  display: flex; align-items: center; gap: 8px;
  padding: 8px 14px; border-radius: 12px; white-space: nowrap;
  font-weight: 600; font-size: 14px; color: #fff;
  background: rgba(10, 30, 45, .75); backdrop-filter: blur(8px);
  border: 1px solid rgba(76,201,255,.35);
  box-shadow: 0 8px 24px -10px rgba(0,0,0,.6);
}
.node span { font-size: 11px; color: #4cc9ff; font-family: var(--vp-font-family-mono); }
.n-top { left: 50%; top: 15%; }
.n-right { left: 85%; top: 50%; }
.n-bottom { left: 50%; top: 85%; }
.n-left { left: 15%; top: 50%; }
.chip {
  position: absolute; font-size: 11px; font-family: var(--vp-font-family-mono);
  color: #9fd8f0; padding: 3px 9px; border-radius: 6px;
  background: rgba(0,160,227,.1); border: 1px dashed rgba(0,160,227,.4);
  animation: float 6s ease-in-out infinite;
}
.c1 { left: 2%; top: 6%; }
.c2 { right: 0%; top: 4%; animation-delay: -1.5s; }
.c3 { right: -6%; top: 30%; animation-delay: -3s; }
.c4 { right: -4%; bottom: 22%; animation-delay: -4.5s; }
.c5 { right: 8%; bottom: 2%; animation-delay: -1s; }
.c6 { left: 4%; bottom: 4%; animation-delay: -2.5s; }
.c8 { left: -6%; top: 28%; animation-delay: -5.5s; }

/* ---------- SECTIONS ---------- */
.section { padding: 96px 0; }
.section.alt { background: var(--vp-c-bg-soft); }
.eyebrow {
  font-size: 13px; font-weight: 700; letter-spacing: .14em; text-transform: uppercase;
  color: var(--vp-c-brand-1); margin: 0 0 10px;
}
h2 {
  margin: 0 0 40px; border: 0; padding: 0;
  font-size: clamp(1.7rem, 3vw, 2.4rem); line-height: 1.15; font-weight: 800; letter-spacing: -.02em;
  color: var(--vp-c-text-1);
}
.muted { color: var(--vp-c-text-2); line-height: 1.7; max-width: 520px; }

/* phases */
.phases {
  list-style: none; padding: 0; margin: 0;
  display: grid; grid-template-columns: repeat(4, 1fr); gap: 0;
  border-top: 1px solid var(--vp-c-divider);
}
.phase { position: relative; padding: 28px 24px 8px 0; margin: 0; }
.phase::before {
  content: ''; position: absolute; top: -5px; left: 0; width: 9px; height: 9px; border-radius: 50%;
  background: var(--brand); box-shadow: 0 0 0 5px color-mix(in srgb, var(--brand) 20%, transparent);
}
.ph-num { font-family: var(--vp-font-family-mono); font-size: 13px; color: var(--vp-c-text-3); }
.phase h3 { margin: 6px 0 8px; font-size: 1.25rem; font-weight: 700; color: var(--vp-c-text-1); }
.phase p { margin: 0; color: var(--vp-c-text-2); line-height: 1.6; font-size: 15px; }

/* bento */
.bento { display: grid; grid-template-columns: repeat(4, 1fr); gap: 18px; }
.card {
  position: relative; display: flex; flex-direction: column;
  padding: 26px; border-radius: 18px; text-decoration: none;
  background: var(--vp-c-bg); border: 1px solid var(--vp-c-divider);
  transition: transform .2s ease, border-color .2s ease, box-shadow .2s ease;
  overflow: hidden;
}
.card::after {
  content: ''; position: absolute; inset: 0; pointer-events: none; opacity: 0; transition: opacity .3s;
  background: radial-gradient(600px circle at 0% 0%, color-mix(in srgb, var(--brand) 12%, transparent), transparent 40%);
}
.card:hover { transform: translateY(-3px); border-color: color-mix(in srgb, var(--brand) 55%, transparent); box-shadow: 0 18px 40px -24px rgba(0,160,227,.6); }
.card:hover::after { opacity: 1; }
.icon {
  width: 44px; height: 44px; border-radius: 12px; display: grid; place-items: center; margin-bottom: 18px;
  background: linear-gradient(135deg, color-mix(in srgb, var(--brand) 22%, transparent), color-mix(in srgb, var(--brand-deep) 18%, transparent));
}
.icon svg { width: 22px; height: 22px; fill: none; stroke: var(--vp-c-brand-1); stroke-width: 1.8; stroke-linecap: round; stroke-linejoin: round; }
.card h3 { margin: 0 0 8px; font-size: 1.15rem; font-weight: 700; color: var(--vp-c-text-1); }
.card p { margin: 0 0 18px; color: var(--vp-c-text-2); line-height: 1.6; font-size: 15px; flex: 1; }
.more { font-size: 14px; font-weight: 600; color: var(--vp-c-brand-1); }

/* devices */
.dev-wrap { display: grid; grid-template-columns: .9fr 1.1fr; gap: 56px; align-items: start; }
.dev-intro h2 { margin-bottom: 20px; }
.dev-list { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(2, 1fr); gap: 14px; }
.dev-list li { margin: 0; }
.dev-list a {
  display: block; height: 100%; padding: 18px 20px 18px 22px; border-radius: 14px; text-decoration: none;
  background: var(--vp-c-bg-soft); border: 1px solid var(--vp-c-divider);
  border-left: 3px solid var(--brand);
  transition: transform .2s, border-color .2s;
}
.dev-list a:hover { transform: translateY(-2px); border-color: var(--vp-c-brand-1); }
.dev-head { display: flex; align-items: center; gap: 12px; margin-bottom: 8px; }
.dev-icon {
  flex: none; width: 34px; height: 34px; border-radius: 10px; display: grid; place-items: center;
  background: linear-gradient(135deg, color-mix(in srgb, var(--brand) 22%, transparent), color-mix(in srgb, var(--brand-deep) 18%, transparent));
}
.dev-icon svg { width: 18px; height: 18px; fill: none; stroke: var(--vp-c-brand-1); stroke-width: 1.8; stroke-linecap: round; stroke-linejoin: round; }
.dev-list h3 { margin: 0; font-size: 1.02rem; font-weight: 700; color: var(--vp-c-text-1); }
.dev-list p { margin: 0; color: var(--vp-c-text-2); font-size: 14.5px; line-height: 1.55; }

/* stack */
.stack-wrap { display: grid; grid-template-columns: 1fr 1fr; gap: 48px; align-items: center; }
.chips { list-style: none; margin: 0; padding: 0; display: flex; flex-wrap: wrap; gap: 12px; justify-content: center; }
.chips .tech { margin: 0; animation: float 7s ease-in-out infinite; }
.chips .tech:nth-child(3n+1) { border-color: color-mix(in srgb, var(--brand) 45%, transparent); }
.tech {
  padding: 12px 20px; border-radius: 12px; white-space: nowrap; font-weight: 600; font-size: 15px;
  color: var(--vp-c-text-1); background: var(--vp-c-bg); border: 1px solid var(--vp-c-divider);
}

/* resources */
.res-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 16px; }
.res {
  padding: 22px 24px; border-radius: 14px; text-decoration: none;
  background: var(--vp-c-bg); border: 1px solid var(--vp-c-divider);
  transition: border-color .2s, transform .2s;
}
.res:hover { border-color: var(--vp-c-brand-1); transform: translateY(-2px); }
.res h3 { margin: 0 0 10px; font-size: 1.05rem; font-weight: 700; color: var(--vp-c-text-1); display: flex; align-items: center; gap: 12px; }
.res-title { flex: 1; }
.res .arrow { flex: none; width: 18px; height: 18px; fill: none; stroke: var(--vp-c-brand-1); stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; transition: transform .2s; }
.res:hover .arrow { transform: translateX(3px); }
.res p { margin: 0; color: var(--vp-c-text-2); font-size: 14.5px; line-height: 1.55; }

/* cta */
.cta-actions { display: flex; flex-wrap: wrap; justify-content: center; gap: 12px; }
.cta {
  padding: 88px 0; text-align: center; color: #fff;
  background:
    radial-gradient(circle at 20% 20%, rgba(0,160,227,.35), transparent 45%),
    radial-gradient(circle at 80% 80%, rgba(0,160,227,.55), transparent 50%),
    var(--brand-deep);
}
.cta h2 { color: #fff; margin-bottom: 28px; }

/* footer */
.foot { background: var(--ink); color: #8fb3c7; padding: 40px 0; font-size: 14px; }
.foot-inner { display: flex; justify-content: space-between; align-items: flex-start; gap: 32px; flex-wrap: wrap; }
.foot-brand { font-size: 1.35rem; font-weight: 800; letter-spacing: -.01em; color: #fff; margin-bottom: 10px; }
.foot-brand span {
  background: linear-gradient(90deg, #4cc9ff, var(--brand));
  -webkit-background-clip: text; background-clip: text; color: transparent;
}
.foot p { margin: 0; max-width: 520px; line-height: 1.6; }
.foot a { color: #cfe9f5; text-decoration: none; }
.foot a:hover { color: #fff; text-decoration: underline; }
.legal { display: flex; flex-wrap: wrap; gap: 8px 20px; }

/* ---------- motion & responsive ---------- */
@keyframes spin { to { transform: rotate(360deg); } }
@keyframes float { 50% { transform: translateY(-8px); } }

@media (prefers-reduced-motion: reduce) {
  .spin, .chip, .chips .tech { animation: none; }
  .runner { display: none; }
}

@media (max-width: 960px) {
  .hero-inner, .stack-wrap, .dev-wrap { grid-template-columns: 1fr; }
  .orbit-wrap { max-width: 360px; }
  .phases { grid-template-columns: repeat(2, 1fr); row-gap: 12px; }
  .bento, .res-grid { grid-template-columns: repeat(2, 1fr); }
}
@media (max-width: 640px) {
  .hero { padding-top: 48px; }
  .phases, .bento, .res-grid, .dev-list { grid-template-columns: 1fr; }
  .chip { display: none; }
  .node { font-size: 12px; padding: 6px 10px; }
}
</style>
