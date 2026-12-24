FROM eclipse-temurin:25-jdk-noble

ENV RESOURCEMANAGEMENT_URL="http://resource-management:9010" \
    RESOURCEMANAGEMENT_INITDIRECTORIES="/init/" \
    CONSUL_SCHEME="http" \
    CONSUL_HOST="consul" \
    CONSUL_PORT=8500 \
    CONSUL_DATACENTER="fabos" \
    CONSUL_ACLTOKEN="password" \
    KEYCLOAK_AUTHSERVERURL="http://localhost:7080/auth" \
    KEYCLOAK_REALM="fabos" \
    KEYCLOAK_USERNAME="fabos" \
    KEYCLOAK_PASSWORD="password"

# The Java 25 base image has no curl any more (startup scripts and health checks need it)
RUN apt-get -o Acquire::Retries=5 update && \
    apt-get -o Acquire::Retries=5 install -y --no-install-recommends curl && \
    rm -rf /var/lib/apt/lists/*
# jq is copied from its official static image
COPY --from=ghcr.io/jqlang/jq:1.7.1 /jq /usr/local/bin/jq

COPY target/*-exec.jar /app/app.jar
# common.sh is copied from docker/service/common.sh to target/copied-sources via maven resources plugin
COPY target/copied-sources/common.sh /app/common.sh
COPY src/main/docker/startup.sh /app/startup.sh
RUN chmod +x /app/startup.sh

COPY src/main/resources/init/capabilities.json /init/capabilities.json
COPY src/main/resources/init/profiler.json /init/profiler.json

WORKDIR /app

ENTRYPOINT ["/bin/bash", "-c", "/app/startup.sh"]
