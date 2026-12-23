# HTTPS and Certificates

SLM uses **Traefik** as reverse proxy and TLS termination point for all inbound HTTPS traffic. External clients connect to
Traefik, and Traefik forwards the requests to the internal components (UI, Keycloak, backend services, AAS
infrastructure).

## Internal PKI

Certificates are managed by **OpenBao** (the Vault-compatible secret store, service `vault`), which acts as the PKI of the SLM instance:

```text
Eclipse SLM - ROOT CA            (Vault mount pki_root_slm, valid 10 years)
└── Intermediate CA              (Vault mount pki_int_slm,  valid 5 years)
    └── Traefik certificate      (for SLM_HOSTNAME, valid 1 day, renewed automatically)
```

Traefik obtains a short-lived leaf certificate from the intermediate CA via an OpenBao agent. The certificate is rotated
automatically, no manual renewal is necessary.

## Trust the SLM root CA

Until the root CA is trusted by a client, browsers show a certificate warning and tools like `curl` or Java refuse the
connection. Download the root CA certificate from OpenBao:

```sh
curl -o slm-root-ca.pem http://<host>:8200/v1/pki_root_slm/cert/ca
```

and import it into the trust store of your operating system and browser. Examples:

::::tabs
== Ubuntu / Debian
```sh
sudo cp slm-root-ca.pem /usr/local/share/ca-certificates/slm-root-ca.crt
sudo update-ca-certificates
```
==
== Java
```sh
keytool -importcert -alias slm-root-ca -file slm-root-ca.pem \
  -keystore "$JAVA_HOME/lib/security/cacerts" -storepass changeit
```
==
== Windows
```powershell
Import-Certificate -FilePath slm-root-ca.pem -CertStoreLocation Cert:\LocalMachine\Root
```
==
::::

::: tip
Firefox uses its own certificate store by default. Import the certificate under
*Settings → Privacy & Security → Certificates → View Certificates → Authorities*.
:::

## Using your own certificate

If SLM must be exposed with a public or enterprise certificate, place an additional reverse proxy in front of Traefik.
That proxy terminates TLS with your certificate and forwards the traffic to Traefik, which keeps managing the internal
certificates. Make sure the proxy

- forwards the original `Host` header (`SLM_HOSTNAME`), because Keycloak tokens are issued for this host, and
- trusts the SLM root CA for the upstream connection to Traefik.
