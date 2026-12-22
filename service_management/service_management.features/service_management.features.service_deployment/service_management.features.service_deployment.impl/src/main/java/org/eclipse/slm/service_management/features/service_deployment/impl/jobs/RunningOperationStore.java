package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Persists the running deployments, updates, rollbacks and undeployments of the {@link ServiceJobRegistry}, so that their result is not lost when
 * the service management restarts while the ansible job runs. Best effort: a failing database never fails the
 * operation, the operation is then just as before not recoverable. Checks are not stored on purpose: the result is awaited by a
 * caller in memory (gate, verification) that is gone after a restart, a restored check would have nobody to tell.
 */
@Component
public class RunningOperationStore {

    private static final Logger LOG = LoggerFactory.getLogger(RunningOperationStore.class);

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    private final RunningServiceOperationRepository repository;

    public RunningOperationStore(RunningServiceOperationRepository repository) {
        this.repository = repository;
    }

    public void save(ServiceJobRun run) {
        try {
            var snapshot = RunningOperationSnapshot.of(run);
            if (snapshot == null) {
                return;
            }
            var entity = new RunningServiceOperationEntity();
            entity.setKey(run.getKey());
            entity.setServiceInstanceId(run.getServiceInstanceId());
            entity.setAnsibleJobId(run.getAnsibleJobId());
            entity.setSubmittedAt(run.getSubmittedAt());
            entity.setPayload(JSON.writeValueAsString(snapshot));
            this.repository.save(entity);
        } catch (Exception e) {
            LOG.warn("Running {} of service instance [id='{}'] could not be stored, it is lost on a restart ({})",
                    run.getCorrelationType(), run.getServiceInstanceId(), e.getClass().getSimpleName());
        }
    }

    public void delete(String key) {
        try {
            this.repository.deleteById(key);
        } catch (Exception e) {
            LOG.warn("Stored operation [key='{}'] could not be removed ({})", key, e.getClass().getSimpleName());
        }
    }

    /** A stored operation that could be read; unreadable rows are removed. */
    record Stored(RunningServiceOperationEntity entity, RunningOperationSnapshot snapshot) {
    }

    List<Stored> loadAll() {
        var result = new ArrayList<Stored>();
        for (var entity : this.repository.findAll()) {
            parse(entity).ifPresentOrElse(snapshot -> result.add(new Stored(entity, snapshot)), () -> {
                LOG.warn("Dropping unreadable stored operation [key='{}']", entity.getKey());
                this.delete(entity.getKey());
            });
        }
        return result;
    }

    private static Optional<RunningOperationSnapshot> parse(RunningServiceOperationEntity entity) {
        try {
            return Optional.of(JSON.readValue(entity.getPayload(), RunningOperationSnapshot.class));
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
