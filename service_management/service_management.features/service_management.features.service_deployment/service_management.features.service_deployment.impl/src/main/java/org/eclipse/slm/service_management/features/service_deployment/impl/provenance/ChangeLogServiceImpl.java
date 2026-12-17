package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.module.kotlin.KotlinModule;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Append-only, hash-chained change log. The canonical JSON of an entry (sorted keys, timestamps truncated to
 * milliseconds) is stored as a string and hashed as stored: hash = sha256(previousHash + payload). Verification
 * and re-reads therefore never depend on how the database or Jackson round-trips values.
 */
@Service
@EnableConfigurationProperties(ChangeLogProperties.class)
public class ChangeLogServiceImpl implements ChangeLogService {

    private static final Logger LOG = LoggerFactory.getLogger(ChangeLogServiceImpl.class);

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .addModule(new KotlinModule.Builder().build())
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            // absent fields are left out, so entries written before a field was added keep their payload
            .changeDefaultPropertyInclusion(v -> v.withValueInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL))
            .build();

    private final ChangeLogEntryRepository entries;
    private final ChangeLogAnchorRepository anchors;
    private final TransactionTemplate tx;
    private final ChangeLogProperties properties;
    /** Appends per instance are serialized in this JVM; the unique constraint guards against anything else. */
    private final ConcurrentHashMap<UUID, Object> locks = new ConcurrentHashMap<>();

    public ChangeLogServiceImpl(ChangeLogEntryRepository entries, ChangeLogAnchorRepository anchors,
                                PlatformTransactionManager txManager, ChangeLogProperties properties) {
        this.entries = entries;
        this.anchors = anchors;
        this.tx = new TransactionTemplate(txManager);
        this.properties = properties;
    }

    private static final java.util.Set<String> RESERVED_ACTIONS =
            java.util.Set.of("DEPLOY", "UPDATE", "UNDEPLOY", "ROLLBACK", "LOG_PRUNED");

    @Override
    public ChangeLogEntryResult append(UUID serviceInstanceId, ChangeLogEntry entry) {
        if (RESERVED_ACTIONS.contains(entry.getAction())) {
            throw new ChangeLogReservedActionException(entry.getAction());
        }
        return appendInternal(serviceInstanceId, entry, "EXTERNAL");
    }

    /** Append by the SLM itself (job end, retention): may use the reserved actions. */
    public ChangeLogEntryResult appendBySlm(UUID serviceInstanceId, ChangeLogEntry entry) {
        return appendInternal(serviceInstanceId, entry, "SLM");
    }

    public boolean exists(UUID serviceInstanceId, UUID entryId) {
        return entries.findByServiceInstanceIdAndEntryId(serviceInstanceId, entryId).isPresent();
    }

    private ChangeLogEntryResult appendInternal(UUID serviceInstanceId, ChangeLogEntry entry, String origin) {
        var normalized = normalize(entry);
        var payload = toJson(normalized);
        synchronized (locks.computeIfAbsent(serviceInstanceId, k -> new Object())) {
            for (int attempt = 0; ; attempt++) {
                try {
                    var result = tx.execute(status -> doAppend(serviceInstanceId, normalized, payload, origin));
                    return result;
                } catch (DataIntegrityViolationException e) {
                    // chain forked or entryId raced: re-read and retry, at most 3 attempts
                    if (attempt >= 2) throw e;
                }
            }
        }
    }

    private ChangeLogEntryResult doAppend(UUID instanceId, ChangeLogEntry entry, String payload, String origin) {
        var existing = entries.findByServiceInstanceIdAndEntryId(instanceId, entry.getEntryId());
        if (existing.isPresent()) {
            var e = existing.get();
            if (!contentEquals(e.payload, payload)) {
                throw new ChangeLogConflictException(entry.getEntryId());
            }
            return new ChangeLogEntryResult(entry.getEntryId(), true, e.getSequence());
        }
        var last = entries.findFirstByServiceInstanceIdOrderBySequenceDesc(instanceId);
        String previousHash;
        long sequence;
        if (last.isPresent()) {
            previousHash = last.get().hash;
            sequence = last.get().getSequence() + 1;
        } else {
            var anchor = anchors.findById(instanceId);
            previousHash = anchor.map(a -> a.lastPrunedHash).orElse(null);
            sequence = anchor.map(a -> a.getLastPrunedSequence() + 1).orElse(1L);
        }
        var e = new ChangeLogEntryEntity();
        e.serviceInstanceId = instanceId;
        e.entryId = entry.getEntryId();
        e.setSequence(sequence);
        e.receivedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        e.setPreviousHash(previousHash);
        e.setOrigin(origin);
        e.payload = payload;
        e.hash = chainHash(instanceId, sequence, e.receivedAt, origin, previousHash, payload);
        entries.saveAndFlush(e);
        return new ChangeLogEntryResult(entry.getEntryId(), false, sequence);
    }

    /** Duplicate detection compares content, ignoring nothing: the same entryId with other content is a conflict. */
    private static boolean contentEquals(String stored, String candidate) {
        return stored.equals(candidate);
    }

    @Override
    public List<StoredChangeLogEntry> getEntries(UUID serviceInstanceId) {
        return entries.findByServiceInstanceIdOrderBySequenceAsc(serviceInstanceId).stream()
                .map(e -> new StoredChangeLogEntry(e.getSequence(), e.receivedAt, e.hash, e.getPreviousHash(), fromJson(e.payload), e.getOrigin()))
                .toList();
    }

    @Override
    public boolean verify(UUID serviceInstanceId) {
        var stored = entries.findByServiceInstanceIdOrderBySequenceAsc(serviceInstanceId);
        var anchor = anchors.findById(serviceInstanceId);
        String previous = anchor.map(a -> a.lastPrunedHash).orElse(null);
        long expectedSequence = anchor.map(a -> a.getLastPrunedSequence() + 1).orElse(1L);
        for (var e : stored) {
            if (e.getSequence() != expectedSequence
                    || !java.util.Objects.equals(e.getPreviousHash(), previous)
                    || !e.hash.equals(chainHash(serviceInstanceId, e.getSequence(), e.receivedAt, e.getOrigin(), previous, e.payload))) {
                return false;
            }
            previous = e.hash;
            expectedSequence++;
        }
        return true;
    }

    /** Entries older than the retention are pruned; the last pruned hash becomes the anchor of the rest. */
    public int prune(UUID instanceId) {
        synchronized (locks.computeIfAbsent(instanceId, k -> new Object())) {
            return pruneLocked(instanceId);
        }
    }

    private int pruneLocked(UUID instanceId) {
        var retention = properties.getRetention();
        if (retention.isZero()) return 0;
        var cutoff = Instant.now().minus(retention);
        Integer pruned = tx.execute(status -> {
            var all = entries.findByServiceInstanceIdOrderBySequenceAsc(instanceId);
            int keepFrom = Math.max(0, all.size() - properties.getMinEntriesKept());
            ChangeLogEntryEntity lastToPrune = null;
            for (int i = 0; i < keepFrom; i++) {
                if (all.get(i).receivedAt.isBefore(cutoff)) lastToPrune = all.get(i); else break;
            }
            if (lastToPrune == null) return 0;
            int count = entries.deleteUpToSequence(instanceId, lastToPrune.getSequence());
            var anchor = anchors.findById(instanceId).orElseGet(ChangeLogAnchorEntity::new);
            anchor.serviceInstanceId = instanceId;
            anchor.setPrunedCount(anchor.getPrunedCount() + count);
            anchor.setLastPrunedSequence(lastToPrune.getSequence());
            anchor.lastPrunedHash = lastToPrune.hash;
            anchors.save(anchor);
            return count;
        });
        return pruned == null ? 0 : pruned;
    }

    /** Deletes the complete log (and anchor) of an instance, used when its undeployed retention has expired. */
    public void deleteAll(UUID instanceId) {
        tx.executeWithoutResult(s -> {
            entries.deleteAllOf(instanceId);
            anchors.deleteById(instanceId);
        });
        locks.remove(instanceId);
    }

    @Scheduled(cron = "${service-management.change-log.retention-cron:0 30 3 * * *}")
    public void applyRetention() {
        for (var id : entries.findAllServiceInstanceIds()) {
            try {
                int pruned = prune(id);
                if (pruned > 0) {
                    LOG.info("Pruned {} change log entries of service instance {}", pruned, id);
                    appendBySlm(id, new ChangeLogEntry(UUID.randomUUID(), Instant.now(), "LOG_PRUNED",
                            new ChangeLogActor(ChangeLogActorType.POLICY, "slm-retention", null), null, null, null, null,
                            List.of(), List.of(), null, null, null, null, "Pruned " + pruned + " old entries (retention)",
                            java.util.Map.of("prunedCount", String.valueOf(pruned))));
                }
            } catch (RuntimeException e) {
                LOG.warn("Retention of change log {} failed: {}", id, e.getMessage());
            }
        }
    }

    private static ChangeLogEntry normalize(ChangeLogEntry e) {
        return new ChangeLogEntry(e.getEntryId(), e.getOccurredAt().truncatedTo(ChronoUnit.MILLIS), e.getAction(),
                e.getActor(), e.getRequestRef(), e.getChangeRequestId(), e.getModel(), e.getDiffRef(),
                e.getEvidenceRefs(), e.getApprovals().stream().map(a -> new ChangeLogApproval(a.getApproverType(),
                a.getApproverRef(), a.getDecidedAt() == null ? null : a.getDecidedAt().truncatedTo(ChronoUnit.MILLIS),
                a.getDecision())).toList(), e.getJobId(), e.getPolicy(), e.getFromVersion(), e.getToVersion(),
                e.getSummary(), e.getDetails(), e.getOrderId());
    }

    private static String toJson(ChangeLogEntry e) {
        try {
            return MAPPER.writeValueAsString(e);
        } catch (JacksonException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static ChangeLogEntry fromJson(String json) {
        try {
            return MAPPER.readValue(json, ChangeLogEntry.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** The hash covers instance, sequence, receive time and origin as well, not only the payload. */
    private static String chainHash(UUID instanceId, long sequence, Instant receivedAt, String origin, String previousHash, String payload) {
        return sha256(instanceId + "|" + sequence + "|" + receivedAt.toEpochMilli() + "|" + origin + "|"
                + (previousHash == null ? "" : previousHash) + "|" + payload);
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
