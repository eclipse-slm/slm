FROM eclipse-temurin:25-jdk-noble
MAINTAINER Matthias Schneider (matthias.schneider@ipa.fraunhofer.de)

ENV SERVICEMANAGEMENT_URL="http://service-management:9020"\
    SERVICEMANAGEMENT_INITDIRECTORIES=""\
    SERVICEMANAGEMENT_GITREPOS_CLONEDIRECTORY="/tmp"\
    SERVICEMANAGEMENT_GITREPOS_URLS="https://github.com/eclipse-slm/slm-service-catalog-content.git"\
    KEYCLOAK_AUTHSERVERURL="http://keycloak:7080/auth" \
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

WORKDIR /app
RUN mkdir -p /app/custom-repo

ENTRYPOINT ["/bin/bash", "-c", "/app/startup.sh"]
