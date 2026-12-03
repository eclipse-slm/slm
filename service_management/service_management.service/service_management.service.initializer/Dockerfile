FROM eclipse-temurin:21-jdk-noble
MAINTAINER Matthias Schneider (matthias.schneider@ipa.fraunhofer.de)

ENV SERVICEMANAGEMENT_URL="http://service-management:9020"\
    SERVICEMANAGEMENT_INITDIRECTORIES=""\
    SERVICEMANAGEMENT_GITREPOS_CLONEDIRECTORY="/tmp"\
    SERVICEMANAGEMENT_GITREPOS_URLS="https://github.com/FabOS-AI/fabos-slm-service-registry-content.git"\
    KEYCLOAK_AUTHSERVERURL="http://keycloak:7080/auth" \
    KEYCLOAK_REALM="fabos" \
    KEYCLOAK_USERNAME="fabos" \
    KEYCLOAK_PASSWORD="password"

# curl is part of the base image; jq is copied from its official static image so that no apt mirror is needed
COPY --from=ghcr.io/jqlang/jq:1.7.1 /jq /usr/local/bin/jq

COPY target/*-exec.jar /app/app.jar
# common.sh is copied from common/common.parent/common.parent.service/src/docker/common.sh to target/copied-sources via maven resources plugin
COPY target/copied-sources/common.sh /app/common.sh
COPY src/main/docker/startup.sh /app/startup.sh
RUN chmod +x /app/startup.sh

WORKDIR /app
RUN mkdir -p /app/custom-repo

ENTRYPOINT ["/bin/bash", "-c", "/app/startup.sh"]
