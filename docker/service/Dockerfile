# Dockerfile is copied to target/copied-sources via maven resources plugin (see module pom.xml of using module)

FROM eclipse-temurin:25-jdk-noble

ENV CONSUL_SCHEME="http" \
    CONSUL_HOST="consul" \
    CONSUL_PORT=8500 \
    CONSUL_DATACENTER="fabos" \
    CONSUL_ACLTOKEN="password" \
    AAS_BROKER="aas-broker"

# The Java 25 base image has no curl any more (startup scripts and health checks need it)
RUN apt-get -o Acquire::Retries=5 update && \
    apt-get -o Acquire::Retries=5 install -y --no-install-recommends curl && \
    rm -rf /var/lib/apt/lists/*
# jq is copied from its official static image
COPY --from=ghcr.io/jqlang/jq:1.7.1 /jq /usr/local/bin/jq

COPY target/*-exec.jar /app/app.jar
# common.sh and startup.sh are copied to target/copied-sources via maven resources plugin (see module pom.xml of using module)
COPY target/copied-sources/common.sh /app/common.sh
COPY target/copied-sources/startup.sh /app/startup.sh
RUN chmod +x /app/startup.sh

WORKDIR /app

ENTRYPOINT ["/bin/bash", "-c", "/app/startup.sh"]
