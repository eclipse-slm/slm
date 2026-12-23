package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Optional;

/**
 * Decorates a {@link CapabilityJobJpaRepository} and runs test code right after selected reads, to reproduce races
 * deterministically (e.g. a job event processed after the stale job check read the running jobs, or a concurrent
 * writer changing the job between reload and state transition).
 */
final class RacingRepository {

    @FunctionalInterface
    interface Action {
        void run() throws Exception;
    }

    @FunctionalInterface
    interface JobAction {
        void accept(CapabilityJob loaded) throws Exception;
    }

    private final CapabilityJobJpaRepository delegate;

    private volatile Action afterFindByStateIn;

    private volatile JobAction afterEveryFindById;

    RacingRepository(CapabilityJobJpaRepository delegate) {
        this.delegate = delegate;
    }

    /** Runs {@code action} once, after the next {@code findByStateIn}. */
    void afterFindByStateIn(Action action) {
        this.afterFindByStateIn = action;
    }

    /** Runs {@code action} after every {@code findById} that found a job; {@code null} stops it. */
    void afterEveryFindById(JobAction action) {
        this.afterEveryFindById = action;
    }

    CapabilityJobJpaRepository proxy() {
        return (CapabilityJobJpaRepository) Proxy.newProxyInstance(CapabilityJobJpaRepository.class.getClassLoader(),
                new Class<?>[]{CapabilityJobJpaRepository.class}, (proxy, method, args) -> {
                    Object result;
                    try {
                        result = method.invoke(this.delegate, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                    if (method.getName().equals("findByStateIn") && this.afterFindByStateIn != null) {
                        var action = this.afterFindByStateIn;
                        this.afterFindByStateIn = null;
                        action.run();
                    }
                    if (method.getName().equals("findById") && this.afterEveryFindById != null
                            && result instanceof Optional<?> optional && optional.isPresent()) {
                        this.afterEveryFindById.accept((CapabilityJob) optional.get());
                    }
                    return result;
                });
    }
}
