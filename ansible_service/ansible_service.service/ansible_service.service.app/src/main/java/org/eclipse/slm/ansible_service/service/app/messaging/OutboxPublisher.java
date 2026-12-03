package org.eclipse.slm.ansible_service.service.app.messaging;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.service.app.persistence.OutboxEntryEntity;
import org.eclipse.slm.ansible_service.service.app.persistence.OutboxEntryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/** Publishes job events from the outbox table in insertion order (at-least-once). */
@Component
public class OutboxPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final ObjectMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    static final Duration RETENTION = Duration.ofDays(7);

    private final OutboxEntryRepository repository;
    private final Consumer<AnsibleJobEventMessage> sender;

    @Autowired
    public OutboxPublisher(OutboxEntryRepository repository, AnsibleJobEventSender sender) {
        this(repository, sender::sendMessage);
    }

    OutboxPublisher(OutboxEntryRepository repository, Consumer<AnsibleJobEventMessage> sender) {
        this.repository = repository;
        this.sender = sender;
    }

    /**
     * Publishes pending entries in order and stops at the first failure to send, so the order is kept. Entries whose
     * payload cannot be read are skipped (marked sent) instead of blocking all following entries forever. Only
     * exception class names are logged: messages may contain payload details.
     */
    @Scheduled(fixedDelayString = "${ansible-service.outbox.interval-ms:1000}")
    public void publishPending() {
        List<OutboxEntryEntity> pending;
        try {
            pending = this.repository.findTop100BySentAtIsNullOrderByIdAsc();
        } catch (RuntimeException e) {
            LOG.warn("Reading pending job events failed ({}), retrying later", e.getClass().getSimpleName());
            return;
        }
        for (var entry : pending) {
            AnsibleJobEventMessage message;
            try {
                message = JSON.readValue(entry.getPayload(), AnsibleJobEventMessage.class);
            } catch (Exception e) {
                LOG.warn("Job event {} of job {} cannot be read ({}) and is skipped", entry.getId(), entry.getJobId(),
                        e.getClass().getSimpleName());
                if (!markSent(entry)) {
                    return;
                }
                continue;
            }
            try {
                this.sender.accept(message);
            } catch (Exception e) {
                LOG.warn("Publishing job event of job {} failed ({}), retrying later", entry.getJobId(),
                        e.getClass().getSimpleName());
                return;
            }
            if (!markSent(entry)) {
                return;
            }
        }
    }

    @Scheduled(cron = "${ansible-service.outbox.cleanup-cron:0 30 3 * * *}")
    public void deleteSentEntries() {
        try {
            var deleted = this.repository.deleteSentBefore(Instant.now().minus(RETENTION));
            LOG.debug("Deleted {} sent outbox entries", deleted);
        } catch (RuntimeException e) {
            LOG.warn("Deleting sent job events failed ({})", e.getClass().getSimpleName());
        }
    }

    /** False if the entry could not be marked; it is then sent again later (at-least-once). */
    private boolean markSent(OutboxEntryEntity entry) {
        entry.setSentAt(Instant.now());
        try {
            this.repository.save(entry);
            return true;
        } catch (RuntimeException e) {
            LOG.warn("Marking job event of job {} as sent failed ({})", entry.getJobId(), e.getClass().getSimpleName());
            return false;
        }
    }
}
