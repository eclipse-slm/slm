package org.eclipse.slm.ansible_service.service.app.jobs;

import com.github.dockerjava.api.DockerClient;
import org.eclipse.jgit.api.Git;
import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.config.DockerConfig;
import org.eclipse.slm.ansible_service.service.app.context.JobContextResolver;
import org.eclipse.slm.ansible_service.service.app.context.VaultSecretReader;
import org.eclipse.slm.ansible_service.service.app.launcher.DockerJobContainerLauncher;
import org.eclipse.slm.ansible_service.service.app.launcher.RunnerEventParser;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetHost;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargets;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsRequest;
import org.eclipse.slm.ansible_service.service.app.workspace.*;
import org.eclipse.slm.common.credentials.model.Credential;
import org.eclipse.slm.common.credentials.model.CredentialDataUsernamePassword;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.images.builder.ImageFromDockerfile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * End-to-end test of the job chain (context resolution, inventory, private data dir, tar upload, job container,
 * ansible-runner events, persistence) against a real SSH host. Only resource management and Vault are faked.
 */
class JobRunnerSshIT {

    static final String EE_IMAGE = "slm-ansible-service-test-ee:1";
    static final String SSH_IMAGE = "slm-ansible-service-test-ssh-target:1";
    static final String ISSUER = "https://kc/realms/slm";
    static final String SSH_USER = "slm";
    static final String SSH_PASSWORD = "Pw-9f2kq7xZ";
    static final String WRONG_PASSWORD = "Wrong-Pw-4h8sLd";
    static final String SECRET_TOKEN = "tok-7Qm3vR8w";

    /** ssh_ping.yml plus a play that prints the secret ref value and the connection password (must be masked). */
    static final String ECHO_PLAYBOOK = """
            ---
            - import_playbook: ssh_ping.yml
            - name: print secrets
              hosts: ssh
              gather_facts: false
              tasks:
                - name: echo secrets
                  ansible.builtin.debug:
                    msg: "token={{ slm_secrets.refs.demo.token }} password={{ ansible_password }}"
            """;

    static Network network;
    static GenericContainer<?> sshHost;
    static DockerClient docker;

    @TempDir
    static Path repoDir;
    @TempDir
    static Path cacheDir;

    @BeforeAll
    static void setUp() throws Exception {
        new ImageFromDockerfile(EE_IMAGE, false)
                .withFileFromPath(".", Path.of("src/test/resources/test-ee"))
                .get();
        // the linuxserver image lacks python3, which Ansible modules need on the target
        new ImageFromDockerfile(SSH_IMAGE, false)
                .withFileFromPath(".", Path.of("src/test/resources/test-ssh-target"))
                .get();

        network = Network.newNetwork();
        sshHost = new GenericContainer<>(SSH_IMAGE)
                .withNetwork(network)
                .withNetworkAliases("target")
                .withEnv(Map.of("PASSWORD_ACCESS", "true", "USER_NAME", SSH_USER, "USER_PASSWORD", SSH_PASSWORD,
                        "PUID", "1000", "PGID", "1000"))
                .withExposedPorts(2222)
                .waitingFor(new WaitAllStrategy()
                        .withStrategy(Wait.forLogMessage(".*\\[ls\\.io-init\\] done\\..*", 1))
                        .withStrategy(Wait.forListeningPort())
                        .withStartupTimeout(Duration.ofMinutes(2)));
        sshHost.start();

        try (var git = Git.init().setDirectory(repoDir.toFile()).setInitialBranch("main").call()) {
            Files.copy(Path.of("src/test/resources/test-ee/project/ssh_ping.yml"), repoDir.resolve("ssh_ping.yml"));
            Files.writeString(repoDir.resolve("ssh_echo.yml"), ECHO_PLAYBOOK);
            git.add().addFilepattern(".").call();
            git.commit().setMessage("init").setAuthor("t", "t@t").setCommitter("t", "t@t").call();
        }

        // production client configuration (zerodep transport), not the Testcontainers client
        docker = new DockerConfig().dockerClient(new AnsibleServiceProperties(null,
                new AnsibleServiceProperties.Docker("unix:///var/run/docker.sock", "bridge"), null));
    }

    @AfterAll
    static void tearDown() throws Exception {
        if (docker != null) {
            docker.close();
        }
        if (sshHost != null) {
            sshHost.stop();
        }
        if (network != null) {
            network.close();
        }
    }

    /** In-memory persistence and the runner wired like JobBeans, with RM and Vault faked. */
    static final class Harness {
        final Map<UUID, AnsibleJobEntity> store = new HashMap<>();
        final List<JobEventEntity> events = new CopyOnWriteArrayList<>();
        final List<JobLogChunkEntity> logs = new CopyOnWriteArrayList<>();
        final List<ExecutionTargetsCall> targetCalls = new CopyOnWriteArrayList<>();
        final UUID resourceId = UUID.randomUUID();
        final UUID credentialId = UUID.randomUUID();
        final JobRunner runner;
        final PreparedContexts prepared = new PreparedContexts();
        final Function<ExecutionTargetsRequest, ExecutionTargets> targetsLookup;
        final VaultSecretReader vault;

        record ExecutionTargetsCall(UUID resourceId, Set<String> connectionTypes) {
        }

        Harness(String vaultPassword) {
            var jobs = mock(AnsibleJobRepository.class);
            when(jobs.findById(any())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.<UUID>getArgument(0))));
            when(jobs.save(any())).thenAnswer(inv -> {
                AnsibleJobEntity e = inv.getArgument(0);
                store.put(e.getId(), e);
                return e;
            });
            var eventRepo = mock(JobEventRepository.class);
            when(eventRepo.save(any())).thenAnswer(inv -> {
                events.add(inv.getArgument(0));
                return inv.getArgument(0);
            });
            var logRepo = mock(JobLogChunkRepository.class);
            when(logRepo.save(any())).thenAnswer(inv -> {
                logs.add(inv.getArgument(0));
                return inv.getArgument(0);
            });
            var outbox = mock(OutboxEntryRepository.class);
            when(outbox.save(any())).thenAnswer(inv -> inv.getArgument(0));

            this.vault = new VaultSecretReader() {
                @Override
                public Credential credential(UUID id) {
                    assertThat(id).isEqualTo(credentialId);
                    return new Credential(id, "ssh", List.of(), new CredentialDataUsernamePassword(SSH_USER, vaultPassword));
                }

                @Override
                public Optional<Map<String, String>> kv(String engine, String path) {
                    return engine.equals("registries") && path.equals("demo")
                            ? Optional.of(Map.of("token", SECRET_TOKEN)) : Optional.empty();
                }
            };

            var props = new AnsibleServiceProperties(
                    new AnsibleServiceProperties.Jobs(1, 5, EE_IMAGE, List.of(), 1.0, 512, 1000, 0, cacheDir.toString()),
                    new AnsibleServiceProperties.Docker("unix:///var/run/docker.sock", network.getId()),
                    new AnsibleServiceProperties.Security(List.of(), List.of(), "slm-admin", "ansible-service", List.of()));
            var fetcher = new RepoFetcher(cacheDir,
                    new RepoFetcher.Options(Set.of("https", "file"), true, 50L * 1024 * 1024, 1000));

            this.targetsLookup = request -> {
                targetCalls.add(new ExecutionTargetsCall(request.targets().get(0).resourceId(), request.connectionTypes()));
                return new ExecutionTargets(null, Map.of(), null, List.of(
                        new ExecutionTargetHost("target", resourceId, List.of("ssh"), "ssh", 2222, SSH_USER,
                                credentialId, false)));
            };
            this.runner = new JobRunner(jobs, eventRepo, logRepo, outbox, fetcher,
                    new DockerJobContainerLauncher(docker, new RunnerEventParser()), mock(LogStreamHub.class),
                    props, prepared, new PrivateDataDirBuilder(new InventoryBuilder(), new ExtraVarsBuilder()),
                    TransactionOperations.withoutTransaction());
        }

        AnsibleJobEntity run(String playbook) {
            var action = new AnsibleActionDTO(repoDir.toUri().toString(), "main", playbook, null, Set.of("ssh"),
                    List.of(new NamedSecretRef("demo", "registries", "demo")), null, false, 5, null);
            var job = new AnsibleJobEntity();
            job.setId(UUID.randomUUID());
            job.setOwnerIssuer(ISSUER);
            job.setOwner("alice");
            job.setStatus(AnsibleJobStatus.PENDING);
            job.setResourceIds(List.of(resourceId));
            job.setRepo(action.repo());
            job.setRef(action.ref());
            job.setPlaybook(playbook);
            job.setImage(EE_IMAGE);
            job.setCreatedAt(Instant.now());
            store.put(job.getId(), job);

            var request = new AnsibleJobCreateRequest(action, List.of(AnsibleJobTargetDTO.of(resourceId)), null, Map.of(), Map.of(), null);
            // as JobService.create does it: resolved before the job runs, handed over via PreparedContexts
            prepared.put(job.getId(), new JobContextResolver().resolve(request, targetsLookup, vault, false));
            runner.run(job.getId(), request);
            assertThat(prepared.size()).isZero();
            return store.get(job.getId());
        }

        String allLogs() {
            var sb = new StringBuilder();
            logs.forEach(l -> sb.append(l.getContent()));
            return sb.toString();
        }

        String allEvents() {
            var sb = new StringBuilder();
            events.forEach(e -> sb.append(e.getEvent()).append('|').append(e.getHost()).append('|')
                    .append(e.getTask()).append('|').append(e.getStdout()).append('\n'));
            return sb.toString();
        }
    }

    static List<?> containersOf(UUID jobId) {
        return docker.listContainersCmd().withShowAll(true)
                .withLabelFilter(Map.of(DockerJobContainerLauncher.LABEL_JOB_ID, jobId.toString())).exec();
    }

    static void assertNoSecretsLeaked(Harness h, AnsibleJobEntity job) {
        for (var secret : List.of(SSH_PASSWORD, WRONG_PASSWORD, SECRET_TOKEN)) {
            assertThat(h.allLogs()).as("logs").doesNotContain(secret);
            assertThat(h.allEvents()).as("events").doesNotContain(secret);
            assertThat(String.valueOf(job.getErrorMessage())).as("error message").doesNotContain(secret);
            assertThat(String.valueOf(job.getArtifactData())).as("artifact data").doesNotContain(secret);
            assertThat(String.valueOf(job.getRecap())).as("recap").doesNotContain(secret);
        }
    }

    @Test
    void runsPlaybookAgainstSshHostWithResolvedCredentialsAndSecretRefs() {
        var h = new Harness(SSH_PASSWORD);

        var done = h.run("ssh_echo.yml");

        assertThat(done.getStatus()).as("status (error: %s)\nlogs:\n%s", done.getErrorMessage(), h.allLogs())
                .isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(done.getErrorCode()).isNull();
        assertThat(done.getCommitId()).hasSize(40);
        assertThat(done.getContainerId()).isNotBlank();
        // set_stats data rendered from a Jinja expression arrives as a string
        assertThat(done.getArtifactData()).containsEntry("secret_len", String.valueOf(SECRET_TOKEN.length()));
        assertThat(done.getRecap()).containsKey("target");
        @SuppressWarnings("unchecked")
        var targetRecap = (Map<String, Object>) done.getRecap().get("target");
        assertThat(targetRecap).containsEntry("ok", 3).containsEntry("failures", 0).containsEntry("unreachable", 0);

        assertThat(h.targetCalls).singleElement().satisfies(call -> {
            assertThat(call.resourceId()).isEqualTo(h.resourceId);
            assertThat(call.connectionTypes()).containsExactly("ssh");
        });
        assertThat(h.events).anySatisfy(e -> {
            assertThat(e.getEvent()).isEqualTo("runner_on_ok");
            assertThat(e.getHost()).isEqualTo("target");
            assertThat(e.getTask()).isEqualTo("ping");
        });
        assertThat(h.events).extracting(JobEventEntity::getCounter).isSorted();
        // the debug task printed both secrets: they arrive masked
        assertThat(h.allLogs()).contains("token=" + SecretMasker.MASK + " password=" + SecretMasker.MASK);
        assertNoSecretsLeaked(h, done);
        assertThat(containersOf(done.getId())).isEmpty();
    }

    @Test
    void wrongSshPasswordFailsJobAsUnreachableWithoutLeakingSecrets() {
        var h = new Harness(WRONG_PASSWORD);

        var done = h.run("ssh_ping.yml");

        assertThat(done.getStatus()).as("status (error: %s)", done.getErrorMessage()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(done.getErrorCode()).isEqualTo(AnsibleJobErrorCode.PLAYBOOK_FAILED);
        assertThat(done.getErrorMessage()).contains("Task 'ping' failed on host 'target'");
        @SuppressWarnings("unchecked")
        var targetRecap = (Map<String, Object>) done.getRecap().get("target");
        assertThat(targetRecap).containsEntry("unreachable", 1).containsEntry("ok", 0);
        assertThat(h.events).anySatisfy(e -> {
            assertThat(e.getEvent()).isEqualTo("runner_on_unreachable");
            assertThat(e.getHost()).isEqualTo("target");
            assertThat(e.isFailed()).isTrue();
        });
        assertThat(done.getArtifactData() == null ? Map.of() : done.getArtifactData()).doesNotContainKey("secret_len");
        assertNoSecretsLeaked(h, done);
        assertThat(containersOf(done.getId())).isEmpty();
    }
}
