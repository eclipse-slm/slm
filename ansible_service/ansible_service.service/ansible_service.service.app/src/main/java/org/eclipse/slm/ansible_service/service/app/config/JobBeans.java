package org.eclipse.slm.ansible_service.service.app.config;

import org.eclipse.slm.ansible_service.service.app.context.JobContextResolver;
import org.eclipse.slm.ansible_service.service.app.context.VaultSecretReaderFactory;
import org.eclipse.slm.ansible_service.service.app.jobs.JobRunner;
import org.eclipse.slm.ansible_service.service.app.jobs.LogStreamHub;
import org.eclipse.slm.ansible_service.service.app.launcher.DockerJobContainerLauncher;
import org.eclipse.slm.ansible_service.service.app.launcher.JobContainerLauncher;
import org.eclipse.slm.ansible_service.service.app.launcher.RunnerEventParser;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsClientFactory;
import org.eclipse.slm.ansible_service.service.app.workspace.ExtraVarsBuilder;
import org.eclipse.slm.ansible_service.service.app.workspace.InventoryBuilder;
import org.eclipse.slm.ansible_service.service.app.workspace.PrivateDataDirBuilder;
import org.eclipse.slm.ansible_service.service.app.workspace.RepoFetcher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.file.Path;

@Configuration
public class JobBeans {

    @Bean
    JobContainerLauncher jobContainerLauncher(com.github.dockerjava.api.DockerClient dockerClient) {
        return new DockerJobContainerLauncher(dockerClient, new RunnerEventParser());
    }

    @Bean
    JobRunner jobRunner(AnsibleJobRepository jobs, JobEventRepository events, JobLogChunkRepository logs,
                        OutboxEntryRepository outbox, JobContainerLauncher launcher, LogStreamHub hub,
                        AnsibleServiceProperties properties, ExecutionTargetsClientFactory targetsClientFactory,
                        VaultSecretReaderFactory vaultSecretReaderFactory, TransactionOperations transactions) {
        return new JobRunner(jobs, events, logs, outbox,
                new RepoFetcher(Path.of(properties.requireJobs().repoCacheDir())), launcher, hub, properties,
                new JobContextResolver(properties.requireSecurity().systemJobSecretEngines()),
                identity -> request -> targetsClientFactory.create(identity.bearerToken()).resolve(request),
                vaultSecretReaderFactory::create,
                new PrivateDataDirBuilder(new InventoryBuilder(), new ExtraVarsBuilder()), transactions);
    }
}
