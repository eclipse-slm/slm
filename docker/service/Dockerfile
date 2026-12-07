# Dockerfile is copied to target/copied-sources via maven resources plugin (see module pom.xml of using module)

FROM eclipse-temurin:21-jdk-noble

ENV CONSUL_SCHEME="http" \
    CONSUL_HOST="consul" \
    CONSUL_PORT=8500 \
    CONSUL_DATACENTER="fabos" \
    CONSUL_ACLTOKEN="password" \
    AAS_BROKER="aas-broker"

# curl is part of the base image; jq is copied from its official static image so that no apt mirror is needed
COPY --from=ghcr.io/jqlang/jq:1.7.1 /jq /usr/local/bin/jq

COPY target/*-exec.jar /app/app.jar
# common.sh and startup.sh are copied to target/copied-sources via maven resources plugin (see module pom.xml of using module)
COPY target/copied-sources/common.sh /app/common.sh
COPY target/copied-sources/startup.sh /app/startup.sh
RUN chmod +x /app/startup.sh

WORKDIR /app

ENTRYPOINT ["/bin/bash", "-c", "/app/startup.sh"]
