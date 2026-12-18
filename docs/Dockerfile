# Documentation bundled with an installation: the VitePress site, served by nginx below DOCS_BASE (default /docs/).
# Built by Maven (module docs) like the other images; the online docs on GitHub Pages are built by build-docs.yml.

# Build stage
FROM node:24-alpine AS build-stage
ARG DOCS_BASE=/docs/
ARG DOCS_VERSION=""
WORKDIR /app
COPY package.json package-lock.json .npmrc ./
RUN npm ci --loglevel warn
COPY . .
RUN DOCS_BASE="$DOCS_BASE" DOCS_VERSION="$DOCS_VERSION" npm run build

# Production stage
FROM nginx:mainline-alpine-slim AS production-stage
ARG DOCS_BASE=/docs/
# kept at runtime for the health check
ENV DOCS_BASE=${DOCS_BASE}
EXPOSE 80
COPY docker/nginx.conf /etc/nginx/conf.d/default.conf
# The site lives below the same path as it is served at, so links and assets need no rewriting
COPY --from=build-stage /app/.vitepress/dist /usr/share/nginx/html${DOCS_BASE}
RUN sed -i "s|@DOCS_BASE@|${DOCS_BASE}|g" /etc/nginx/conf.d/default.conf
HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=3 \
  CMD wget -q -O /dev/null "http://127.0.0.1${DOCS_BASE}index.html" || exit 1
