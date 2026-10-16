package org.eclipse.slm.ansible_service.service.app.messaging;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.service.app.persistence.OutboxEntryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;

/** Publishes job events from the outbox table in insertion order (at-least-once). */
@Component
public class OutboxPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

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

    @Scheduled(fixedDelayString = "${ansible-service.outbox.interval-ms:1000}")
    public void publishPending() {
        for (var entry : this.repository.findTop100BySentAtIsNullOrderByIdAsc()) {
            try {
                this.sender.accept(JSON.readValue(entry.getPayload(), AnsibleJobEventMessage.class));
            } catch (Exception e) {
                LOG.warn("Publishing job event of job {} failed, retrying later: {}", entry.getJobId(), e.getMessage());
                return;
            }
            entry.setSentAt(Instant.now());
            this.repository.save(entry);
        }
    }

    @Scheduled(cron = "${ansible-service.outbox.cleanup-cron:0 30 3 * * *}")
    public void deleteSentEntries() {
        var deleted = this.repository.deleteBySentAtBefore(Instant.now().minus(RETENTION));
        LOG.debug("Deleted {} sent outbox entries", deleted);
    }
}
