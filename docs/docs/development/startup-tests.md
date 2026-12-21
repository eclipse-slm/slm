# Start-up tests of the services

Every backend service has a start-up test (`ApplicationStartupIT` in its `*.service.app` module) that starts the **real application** in a Spring context: all beans, the JPA schema on MariaDB, the RabbitMQ listeners and the Keycloak realm configuration from Consul. It fails if a service cannot start, for example because of an ambiguous constructor, a missing bean, wrong wiring or a schema error. Such errors do not show in unit tests that wire a few classes by hand.

| Service | Test |
|---|---|
| Resource management | `org.eclipse.slm.resource_management.service.app.ApplicationStartupIT` |
| Service management | `org.eclipse.slm.service_management.service.app.ApplicationStartupIT` |
| Notification service | `org.eclipse.slm.notification_service.service.app.ApplicationStartupIT` |
| Platform management | `org.eclipse.slm.platform_management.service.app.ApplicationStartupIT` |
| Information service | `org.eclipse.slm.information_service.service.app.ApplicationStartupIT` |

## Surroundings

The tests use `common.startup-test-support` of [slm-common](https://github.com/eclipse-slm/slm-common) (`@StartupTest`, `StartupTestSupport`). MariaDB, RabbitMQ (with the exchanges of the installer) and Consul run as Testcontainers; Keycloak is a small stub that answers the OpenID configuration and the keys of the realm. Vault, the object store and other clients are mocked in the test itself. The `application.yml` of the service is used as it is, only its import of the configuration from Consul is removed.

## Running them

Docker is required. From the repository root:

```sh
mvn -pl resource_management/resource_management.service/resource_management.service.app -am -Dgroups=startup -Dsurefire.failIfNoSpecifiedTests=false verify
```

The tests carry the JUnit tag `startup`. The job `build` of *Build Core* leaves them out (`-DexcludedGroups=startup`); the job `startup-test` runs them for all services in parallel to `build`.

## Adding a service

Copy the `ApplicationStartupIT` of an existing service, adjust the application class, the name of the service (`spring.application.name`), its Keycloak client and the components it needs (`Component.DATABASE`, `Component.RABBITMQ`), mock the clients of systems that are not part of the surroundings and add the module to `--projects` of the job `startup-test`.
