package org.eclipse.slm.ansible_service.service.app.config;

import org.eclipse.slm.ansible_service.service.app.context.JobContextResolver;
import org.eclipse.slm.ansible_service.service.app.context.VaultSecretReaderFactory;
import org.eclipse.slm.ansible_service.service.app.jobs.JobRunner;
import org.eclipse.slm.ansible_service.service.app.jobs.JobService;
import org.eclipse.slm.ansible_service.service.app.jobs.LogStreamHub;
import org.eclipse.slm.ansible_service.service.app.jobs.PreparedContexts;
import org.eclipse.slm.ansible_service.service.app.launcher.DockerJobContainerLauncher;
import org.eclipse.slm.ansible_service.service.app.launcher.JobContainerLauncher;
import org.eclipse.slm.ansible_service.service.app.launcher.RunnerEventParser;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsClientFactory;
import org.eclipse.slm.ansible_service.service.app.workspace.ExtraVarsBuilder;
import org.eclipse.slm.ansible_service.service.app.workspace.InventoryBuilder;
import org.eclipse.slm.ansible_service.service.app.workspace.PrivateDataDirBuilder;
import org.eclipse.slm.ansible_service.service.app.workspace.RepoFetcher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.file.Path;
import java.util.concurrent.ExecutorService;

@Configuration
public class JobBeans {

    @Bean
    JobContainerLauncher jobContainerLauncher(com.github.dockerjava.api.DockerClient dockerClient) {
        return new DockerJobContainerLauncher(dockerClient, new RunnerEventParser());
    }

    @Bean
    JobRunner jobRunner(AnsibleJobRepository jobs, JobEventRepository events, JobLogChunkRepository logs,
                        OutboxEntryRepository outbox, JobContainerLauncher launcher, LogStreamHub hub,
                        AnsibleServiceProperties properties, PreparedContexts preparedContexts,
                        TransactionOperations transactions) {
        return new JobRunner(jobs, events, logs, outbox,
                new RepoFetcher(Path.of(properties.requireJobs().repoCacheDir())), launcher, hub, properties,
                preparedContexts, new PrivateDataDirBuilder(new InventoryBuilder(), new ExtraVarsBuilder(properties.platform())),
                transactions);
    }

    /** Resolves job contexts with the caller's identity: resource management and Vault are called with its token. */
    @Bean
    JobService jobService(AnsibleJobRepository jobs, OutboxEntryRepository outbox, JobRunner runner,
                          @Qualifier("ansibleJobExecutor") TaskExecutor executor,
                          @Qualifier("ansibleResolveExecutor") ExecutorService resolveExecutor,
                          AnsibleServiceProperties properties,
                          TransactionOperations transactions, ExecutionTargetsClientFactory targetsClientFactory,
                          VaultSecretReaderFactory vaultSecretReaderFactory, PreparedContexts preparedContexts) {
        return new JobService(jobs, outbox, runner, executor, resolveExecutor, properties, transactions,
                new JobContextResolver(properties.requireSecurity().systemJobSecretEngines()),
                identity -> request -> targetsClientFactory.create(identity.bearerToken()).resolve(request),
                vaultSecretReaderFactory::create, preparedContexts);
    }
}
