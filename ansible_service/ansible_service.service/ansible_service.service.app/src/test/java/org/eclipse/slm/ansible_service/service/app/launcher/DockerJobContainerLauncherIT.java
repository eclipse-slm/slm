package org.eclipse.slm.ansible_service.service.app.launcher;

import com.github.dockerjava.api.DockerClient;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.config.DockerConfig;
import org.eclipse.slm.ansible_service.service.app.workspace.WorkspaceBundle;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.LogConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.images.builder.ImageFromDockerfile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DockerJobContainerLauncherIT {

    static final String IMAGE = "slm-ansible-service-test-ee:1";
    static DockerClient docker;
    static Path projectDir = Path.of("src/test/resources/test-ee/project");

    @BeforeAll
    static void buildImage() {
        new ImageFromDockerfile(IMAGE, false)
                .withFileFromPath(".", Path.of("src/test/resources/test-ee"))
                .get();
        // Use the production client configuration (zerodep transport) instead of the Testcontainers client
        docker = dockerClient("unix:///var/run/docker.sock");
    }

    @AfterAll
    static void closeClient() throws Exception {
        if (docker != null) {
            docker.close();
        }
    }

    static DockerClient dockerClient(String host) {
        return new DockerConfig().dockerClient(new AnsibleServiceProperties(
                null, new AnsibleServiceProperties.Docker(host, "bridge"), null));
    }

    static class Collecting implements JobListener {
        final List<String> lines = new CopyOnWriteArrayList<>();
        final List<RunnerEvent> events = new CopyOnWriteArrayList<>();
        public void onLogLine(String line) { lines.add(line); }
        public void onEvent(RunnerEvent event) { events.add(event); }
    }

    static WorkspaceBundle bundle(String extravars) throws Exception {
        var b = new WorkspaceBundle().directory("project", 0555).directory("inventory", 0755)
                .directory("env", 0700).directory("artifacts", 0755).directory("home", 0755);
        try (var files = Files.list(projectDir)) {
            for (var f : files.toList()) {
                b.file("project/" + f.getFileName(), Files.readAllBytes(f), 0444);
            }
        }
        b.file("inventory/hosts.yml", "all:\n  hosts:\n    localhost:\n      ansible_connection: local\n", 0644);
        b.file("env/extravars", extravars, 0600);
        return b;
    }

    static ContainerSpec spec(String playbook, UUID jobId, Duration timeout) {
        return spec(List.of("ansible-runner", "run", "/runner", "-p", playbook, "--ident", jobId.toString(), "-j"),
                timeout);
    }

    static ContainerSpec spec(List<String> command, Duration timeout) {
        return new ContainerSpec(IMAGE, command, Map.of("HOME", "/runner/home"), "bridge", 1.0, 512L, 1000, 0, timeout);
    }

    final DockerJobContainerLauncher launcher = new DockerJobContainerLauncher(docker, new RunnerEventParser());
    final List<UUID> jobIds = new CopyOnWriteArrayList<>();

    UUID newJobId() {
        var jobId = UUID.randomUUID();
        this.jobIds.add(jobId);
        return jobId;
    }

    @AfterEach
    void noContainerLeaks() {
        for (var jobId : this.jobIds) {
            assertThat(containersOf(jobId)).as("containers of job %s", jobId).isEmpty();
        }
    }

    static List<?> containersOf(UUID jobId) {
        return docker.listContainersCmd().withShowAll(true)
                .withLabelFilter(Map.of(DockerJobContainerLauncher.LABEL_JOB_ID, jobId.toString())).exec();
    }

    @Test
    void runsPlaybookAndStreamsEventsWithArtifactData() throws Exception {
        var jobId = newJobId();
        var listener = new Collecting();

        var handle = launcher.start(jobId, bundle("{\"slm\":{\"job_id\":\"" + jobId + "\"}}"),
                spec("stats.yml", jobId, Duration.ofMinutes(3)), listener);
        var result = handle.await();

        assertThat(result.outcome()).isEqualTo(JobHandle.Outcome.COMPLETED);
        assertThat(result.exitCode()).isZero();
        assertThat(result.logComplete()).isTrue();
        assertThat(listener.events).anyMatch(e -> e.event().equals("runner_on_ok"));
        var stats = listener.events.stream().filter(RunnerEvent::isStats).findFirst().orElseThrow();
        assertThat(stats.artifactData()).containsEntry("vm_ip", "10.0.0.42");
        assertThat(String.join("\n", listener.lines)).contains("hello " + jobId);
        assertThat(listener.events).extracting(RunnerEvent::counter).isSorted();
        assertThat(containersOf(jobId)).isEmpty();
    }

    @Test
    void workspaceIsExtractedWithOwnershipAndModes() throws Exception {
        var jobId = newJobId();
        var listener = new Collecting();

        var result = launcher.start(jobId, bundle("{}"), spec(List.of("stat", "-c", "%u:%g %a %n",
                        "/runner", "/runner/project", "/runner/project/stats.yml", "/runner/env",
                        "/runner/env/extravars", "/runner/artifacts", "/runner/home"), Duration.ofMinutes(1)),
                listener).await();

        assertThat(result.outcome()).isEqualTo(JobHandle.Outcome.COMPLETED);
        assertThat(result.exitCode()).isZero();
        assertThat(listener.lines).containsExactly(
                "1000:0 755 /runner",
                "1000:0 555 /runner/project",
                "1000:0 444 /runner/project/stats.yml",
                "1000:0 700 /runner/env",
                "1000:0 600 /runner/env/extravars",
                "1000:0 755 /runner/artifacts",
                "1000:0 755 /runner/home");
        assertThat(result.logComplete()).isTrue();
    }

    @Test
    void containerIsHardened() throws Exception {
        var jobId = newJobId();
        var listener = new Collecting();
        var handle = launcher.start(jobId, bundle("{}"), spec(List.of("sh", "-c",
                "grep -E '^Cap(Prm|Eff)' /proc/self/status; echo ready; sleep 120"), Duration.ofMinutes(2)), listener);
        try {
            var until = Instant.now().plusSeconds(30);
            while (!listener.lines.contains("ready") && Instant.now().isBefore(until)) {
                Thread.sleep(100);
            }

            var hostConfig = docker.inspectContainerCmd(handle.containerId()).exec().getHostConfig();
            assertThat(hostConfig.getCapDrop()).contains(Capability.ALL);
            assertThat(hostConfig.getPidsLimit()).isEqualTo(512L);
            assertThat(hostConfig.getMemory()).isEqualTo(512L * 1024 * 1024);
            assertThat(hostConfig.getMemorySwap()).isEqualTo(hostConfig.getMemory());
            assertThat(hostConfig.getSecurityOpts()).contains("no-new-privileges");
            // logs must not be rotated (the reconnecting log stream replays the complete output); the daemon merges
            // its default log-opts into the effective config, so this also checks the daemon's configuration
            var logConfig = hostConfig.getLogConfig();
            // compared by name: docker-java deserializes LoggingType into a new (non-identical) instance
            assertThat(logConfig.getType().getType()).isEqualTo(LogConfig.LoggingType.JSON_FILE.getType());
            assertThat(logConfig.getConfig() == null ? Map.of() : logConfig.getConfig())
                    .doesNotContainKeys("max-size", "max-file");
            assertThat(listener.lines).contains("CapPrm:\t0000000000000000", "CapEff:\t0000000000000000", "ready");
        } finally {
            handle.cancel();
            assertThat(handle.await().outcome()).isEqualTo(JobHandle.Outcome.CANCELED);
        }
    }

    @Test
    void failingPlaybookReturnsNonZeroExitCode() throws Exception {
        var jobId = newJobId();
        var listener = new Collecting();

        var result = launcher.start(jobId, bundle("{}"), spec("fail.yml", jobId, Duration.ofMinutes(3)), listener).await();

        assertThat(result.outcome()).isEqualTo(JobHandle.Outcome.COMPLETED);
        assertThat(result.exitCode()).isNotZero();
        assertThat(listener.events).anyMatch(RunnerEvent::failed);
        assertThat(result.logComplete()).isTrue();
    }

    @Test
    void timeoutStopsContainer() throws Exception {
        var jobId = newJobId();

        var result = launcher.start(jobId, bundle("{}"), spec("sleep.yml", jobId, Duration.ofSeconds(15)), new Collecting()).await();

        assertThat(result.outcome()).isEqualTo(JobHandle.Outcome.TIMED_OUT);
        assertThat(result.exitCode()).isEqualTo(-1);
    }

    @Test
    void cancelStopsContainer() throws Exception {
        var jobId = newJobId();
        var handle = launcher.start(jobId, bundle("{}"), spec("sleep.yml", jobId, Duration.ofMinutes(5)), new Collecting());

        Thread.sleep(5000);
        handle.cancel();
        handle.cancel();

        var result = handle.await();
        assertThat(result.outcome()).isEqualTo(JobHandle.Outcome.CANCELED);
        assertThat(result.exitCode()).isEqualTo(-1);
        handle.cancel(); // no-op after await
    }

    @Test
    void cancelFromOtherThreadWhileAwaiting() throws Exception {
        var jobId = newJobId();
        var handle = launcher.start(jobId, bundle("{}"), spec("sleep.yml", jobId, Duration.ofMinutes(5)), new Collecting());

        var result = CompletableFuture.supplyAsync(handle::await);
        Thread.sleep(3000);
        CompletableFuture.runAsync(handle::cancel);
        handle.cancel();

        assertThat(result.get(1, TimeUnit.MINUTES).outcome()).isEqualTo(JobHandle.Outcome.CANCELED);
    }

    @Test
    void noCallbacksAfterAwaitReturned() throws Exception {
        var jobId = newJobId();
        var calls = new AtomicInteger();
        var listener = new JobListener() {
            public void onLogLine(String line) { calls.incrementAndGet(); }
            public void onEvent(RunnerEvent event) { calls.incrementAndGet(); }
        };
        var handle = launcher.start(jobId, bundle("{}"), spec("sleep.yml", jobId, Duration.ofMinutes(5)), listener);

        Thread.sleep(5000);
        handle.cancel();
        assertThat(handle.await().outcome()).isEqualTo(JobHandle.Outcome.CANCELED);
        var afterAwait = calls.get();
        Thread.sleep(2000);

        assertThat(afterAwait).isPositive();
        assertThat(calls.get()).isEqualTo(afterAwait);
    }

    @Test
    void listenerExceptionsDoNotStopStreaming() throws Exception {
        var jobId = newJobId();
        var thrownOnLine = new AtomicBoolean();
        var thrownOnEvent = new AtomicBoolean();
        var listener = new Collecting() {
            @Override
            public void onLogLine(String line) {
                if (thrownOnLine.compareAndSet(false, true)) {
                    throw new IllegalStateException("listener failure on line");
                }
                super.onLogLine(line);
            }

            @Override
            public void onEvent(RunnerEvent event) {
                if (thrownOnEvent.compareAndSet(false, true)) {
                    throw new IllegalStateException("listener failure on event");
                }
                super.onEvent(event);
            }
        };

        var result = launcher.start(jobId, bundle("{}"), spec("stats.yml", jobId, Duration.ofMinutes(3)), listener).await();

        assertThat(thrownOnLine).isTrue();
        assertThat(thrownOnEvent).isTrue();
        assertThat(result.outcome()).isEqualTo(JobHandle.Outcome.COMPLETED);
        assertThat(result.exitCode()).isZero();
        assertThat(listener.events).anyMatch(RunnerEvent::isStats);
        assertThat(listener.events.size()).isGreaterThan(1);
    }

    @Test
    void interruptWhileAwaitingCancelsJob() throws Exception {
        var jobId = newJobId();
        var handle = launcher.start(jobId, bundle("{}"), spec("sleep.yml", jobId, Duration.ofMinutes(5)), new Collecting());
        var result = new CompletableFuture<JobHandle.Result>();
        var interruptFlag = new AtomicBoolean();

        var waiter = new Thread(() -> {
            result.complete(handle.await());
            interruptFlag.set(Thread.currentThread().isInterrupted());
        });
        waiter.start();
        Thread.sleep(3000);
        waiter.interrupt();
        waiter.join(TimeUnit.MINUTES.toMillis(1));

        assertThat(result.get(1, TimeUnit.SECONDS).outcome()).isEqualTo(JobHandle.Outcome.CANCELED);
        assertThat(interruptFlag).isTrue();
    }

    @Test
    void reattachFindsRunningContainer() throws Exception {
        var jobId = newJobId();
        var first = launcher.start(jobId, bundle("{}"), spec("sleep.yml", jobId, Duration.ofMinutes(5)), new Collecting());
        Thread.sleep(3000);

        var reattached = launcher.reattach(jobId, 0, new Collecting());

        assertThat(reattached).isPresent();
        assertThat(reattached.get().containerId()).isEqualTo(first.containerId());
        reattached.get().cancel();
        assertThat(reattached.get().await().outcome()).isEqualTo(JobHandle.Outcome.CANCELED);
        assertThat(launcher.reattach(UUID.randomUUID(), 0, new Collecting())).isEmpty();
    }

    @Test
    void reattachRemovesNeverStartedContainer() {
        var jobId = newJobId();
        docker.createContainerCmd(IMAGE)
                .withName("slm-job-" + jobId)
                .withLabels(Map.of(DockerJobContainerLauncher.LABEL_JOB_ID, jobId.toString(),
                        DockerJobContainerLauncher.LABEL_DEADLINE, Instant.now().plusSeconds(60).toString()))
                .withCmd("true")
                .exec();
        assertThat(containersOf(jobId)).hasSize(1);

        assertThat(launcher.reattach(jobId, 0, new Collecting())).isEmpty();
        assertThat(containersOf(jobId)).isEmpty();
    }

    @Test
    void reattachToExitedContainerReturnsExitCodeAndSkipsSeenEvents() throws Exception {
        var jobId = newJobId();
        var first = launcher.start(jobId, bundle("{}"), spec("stats.yml", jobId, Duration.ofMinutes(3)), new Collecting());
        var until = Instant.now().plusSeconds(120);
        while (Boolean.TRUE.equals(docker.inspectContainerCmd(first.containerId()).exec().getState().getRunning())
                && Instant.now().isBefore(until)) {
            Thread.sleep(500);
        }

        var listener = new Collecting();
        var reattached = launcher.reattach(jobId, 2, listener).orElseThrow();
        var result = reattached.await();

        assertThat(result.outcome()).isEqualTo(JobHandle.Outcome.COMPLETED);
        assertThat(result.exitCode()).isZero();
        assertThat(listener.events).isNotEmpty().allMatch(e -> e.counter() > 2);
        assertThat(listener.events).anyMatch(RunnerEvent::isStats);
        assertThat(result.logComplete()).isTrue();
    }

    @Test
    void reattachThrowsWhenDockerIsUnreachable() throws Exception {
        try (var unreachableClient = dockerClient("unix:///nonexistent/docker.sock")) {
            var unreachable = new DockerJobContainerLauncher(unreachableClient, new RunnerEventParser());

            assertThatThrownBy(() -> unreachable.reattach(UUID.randomUUID(), 0, new Collecting()))
                    .isInstanceOf(RuntimeException.class);
        }
    }
}
