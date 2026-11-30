FROM python:3.12-slim
RUN apt-get update && apt-get install -y --no-install-recommends openssh-client sshpass git \
    && rm -rf /var/lib/apt/lists/* \
    && pip install --no-cache-dir "ansible-core==2.17.*" "ansible-runner==2.4.*" \
    && useradd -u 1000 -g 0 -m runner \
    && mkdir -p /runner && chown 1000:0 /runner
USER 1000
WORKDIR /runner
