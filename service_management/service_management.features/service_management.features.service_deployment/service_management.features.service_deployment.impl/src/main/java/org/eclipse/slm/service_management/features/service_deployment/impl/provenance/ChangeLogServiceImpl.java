package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.TransactionDefinition;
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
import java.util.Locale;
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
    /** Appends: always their own transaction, so that a retry never marks the transaction of a caller rollback-only. */
    private final TransactionTemplate appendTx;
    private final TransactionTemplate tx;
    private final ChangeLogProperties properties;
    private final ObjectProvider<KnownInstanceCheck> knownInstances;
    /** Appends per instance are serialized in this JVM; the unique constraint guards against anything else. */
    private final ConcurrentHashMap<UUID, Object> locks = new ConcurrentHashMap<>();

    public ChangeLogServiceImpl(ChangeLogEntryRepository entries, ChangeLogAnchorRepository anchors,
                                PlatformTransactionManager txManager, ChangeLogProperties properties,
                                ObjectProvider<KnownInstanceCheck> knownInstances) {
        this.entries = entries;
        this.anchors = anchors;
        this.tx = new TransactionTemplate(txManager);
        this.appendTx = new TransactionTemplate(txManager);
        this.appendTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.properties = properties;
        this.knownInstances = knownInstances;
    }

    private static final java.util.Set<String> RESERVED_ACTIONS =
            java.util.Set.of("DEPLOY", "UPDATE", "UNDEPLOY", "ROLLBACK", "VERIFICATION", "LOG_PRUNED", "ACCESS_CHANGED");

    @Override
    public ChangeLogEntryResult append(UUID serviceInstanceId, ChangeLogEntry entry) {
        if (entry.getAction() != null && RESERVED_ACTIONS.contains(entry.getAction().trim().toUpperCase(Locale.ROOT))) {
            throw new ChangeLogReservedActionException(entry.getAction());
        }
        // logs of arbitrary ids would never be deleted by the retention, which only knows real instances
        var known = knownInstances.getIfAvailable();
        if (known != null && !known.exists(serviceInstanceId)) {
            throw new ChangeLogUnknownInstanceException(serviceInstanceId);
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
            for (int attempt = 1; ; attempt++) {
                try {
                    return appendTx.execute(status -> doAppend(serviceInstanceId, normalized, payload, origin));
                } catch (DataIntegrityViolationException e) {
                    // another replica appended at the same time (sequence taken) or the entryId raced: re-read and retry.
                    // Every round at least one writer wins, so the attempts needed are bounded by the writers.
                    if (attempt >= properties.getAppendAttempts()) throw e;
                    backoff(attempt);
                }
            }
        }
    }

    /** A few milliseconds, random and growing, so that competing replicas do not retry in lockstep. */
    private static void backoff(int attempt) {
        try {
            Thread.sleep(java.util.concurrent.ThreadLocalRandom.current().nextLong(1, 5L * Math.min(attempt, 10) + 2));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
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

    private static StoredChangeLogEntry toStored(ChangeLogEntryEntity e) {
        return new StoredChangeLogEntry(e.getSequence(), e.receivedAt, e.hash, e.getPreviousHash(), fromJson(e.payload), e.getOrigin());
    }

    @Override
    public List<StoredChangeLogEntry> getEntries(UUID serviceInstanceId) {
        return entries.findByServiceInstanceIdOrderBySequenceAsc(serviceInstanceId).stream().map(ChangeLogServiceImpl::toStored).toList();
    }

    @Override
    public List<StoredChangeLogEntry> getPage(UUID serviceInstanceId, long afterSequence, int limit) {
        return entries.findByServiceInstanceIdAndSequenceGreaterThanOrderBySequenceAsc(serviceInstanceId, afterSequence,
                PageRequest.of(0, Math.max(1, limit))).stream().map(ChangeLogServiceImpl::toStored).toList();
    }

    @Override
    public List<StoredChangeLogEntry> getLatest(UUID serviceInstanceId, Long beforeSequence, int limit) {
        return entries.findByServiceInstanceIdAndSequenceLessThanOrderBySequenceDesc(serviceInstanceId,
                beforeSequence == null ? Long.MAX_VALUE : beforeSequence, PageRequest.of(0, Math.max(1, limit))).stream()
                .map(ChangeLogServiceImpl::toStored).toList();
    }

    @Override
    public long count(UUID serviceInstanceId) {
        return entries.countByServiceInstanceId(serviceInstanceId);
    }

    /** Streams the chain in chunks, so that a log of 100,000 entries never sits in memory at once. */
    @Override
    public boolean verify(UUID serviceInstanceId) {
        var anchor = anchors.findById(serviceInstanceId);
        String previous = anchor.map(a -> a.lastPrunedHash).orElse(null);
        long expectedSequence = anchor.map(a -> a.getLastPrunedSequence() + 1).orElse(1L);
        long after = expectedSequence - 1;
        var page = PageRequest.of(0, properties.getChunkSize());
        while (true) {
            var chunk = entries.findByServiceInstanceIdAndSequenceGreaterThanOrderBySequenceAsc(serviceInstanceId, after, page);
            if (chunk.isEmpty()) return true;
            for (var e : chunk) {
                if (e.getSequence() != expectedSequence
                        || !java.util.Objects.equals(e.getPreviousHash(), previous)
                        || !e.hash.equals(chainHash(serviceInstanceId, e.getSequence(), e.receivedAt, e.getOrigin(), previous, e.payload))) {
                    return false;
                }
                previous = e.hash;
                expectedSequence++;
            }
            after = chunk.get(chunk.size() - 1).getSequence();
        }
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
            var last = entries.findFirstByServiceInstanceIdOrderBySequenceDesc(instanceId);
            if (last.isEmpty()) return 0;
            // the newest minEntriesKept entries stay, however old
            long maxPrunable = last.get().getSequence() - properties.getMinEntriesKept();
            if (maxPrunable < 1) return 0;
            var upTo = entries.findMaxSequenceReceivedBefore(instanceId, maxPrunable, cutoff);
            if (upTo == null) return 0;
            var lastToPrune = entries.findByServiceInstanceIdAndSequence(instanceId, upTo).orElse(null);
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
