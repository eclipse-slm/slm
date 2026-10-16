package org.eclipse.slm.ansible_service.service.app.messaging;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.service.app.persistence.OutboxEntryEntity;
import org.eclipse.slm.ansible_service.service.app.persistence.OutboxEntryRepository;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OutboxPublisherTest {

    @Test
    void publishesPendingEntriesAndMarksThemSent() {
        var repo = mock(OutboxEntryRepository.class);
        var entry = new OutboxEntryEntity(UUID.randomUUID(),
                "{\"jobId\":\"" + UUID.randomUUID() + "\",\"status\":\"SUCCESSFUL\",\"artifactData\":{\"a\":\"b\"}}", Instant.now());
        when(repo.findTop100BySentAtIsNullOrderByIdAsc()).thenReturn(List.of(entry));
        var sent = new ArrayList<AnsibleJobEventMessage>();

        new OutboxPublisher(repo, sent::add).publishPending();

        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getArtifactData()).containsEntry("a", "b");
        assertThat(entry.getSentAt()).isNotNull();
        verify(repo).save(entry);
    }

    @Test
    void stopsAtFirstFailureToKeepOrder() {
        var repo = mock(OutboxEntryRepository.class);
        var first = new OutboxEntryEntity(UUID.randomUUID(), "{\"status\":\"RUNNING\"}", Instant.now());
        var second = new OutboxEntryEntity(UUID.randomUUID(), "{\"status\":\"SUCCESSFUL\"}", Instant.now());
        when(repo.findTop100BySentAtIsNullOrderByIdAsc()).thenReturn(List.of(first, second));

        new OutboxPublisher(repo, m -> { throw new RuntimeException("broker down"); }).publishPending();

        assertThat(first.getSentAt()).isNull();
        assertThat(second.getSentAt()).isNull();
        verify(repo, never()).save(any());
    }

    @Test
    void deletesSentEntriesOlderThanSevenDays() {
        var repo = mock(OutboxEntryRepository.class);
        var before = Instant.now();

        new OutboxPublisher(repo, m -> { }).deleteSentEntries();

        var captor = org.mockito.ArgumentCaptor.forClass(Instant.class);
        verify(repo).deleteSentBefore(captor.capture());
        var expected = before.minus(Duration.ofDays(7));
        assertThat(captor.getValue()).isBetween(expected, Instant.now().minus(Duration.ofDays(7)));
    }

    @Test
    void poisonEntryIsSkippedAndFollowingEntriesArePublished() {
        var repo = mock(OutboxEntryRepository.class);
        var poison = new OutboxEntryEntity(UUID.randomUUID(), "{not json", Instant.now());
        var next = new OutboxEntryEntity(UUID.randomUUID(), "{\"status\":\"RUNNING\"}", Instant.now());
        when(repo.findTop100BySentAtIsNullOrderByIdAsc()).thenReturn(List.of(poison, next));
        var sent = new ArrayList<AnsibleJobEventMessage>();

        new OutboxPublisher(repo, sent::add).publishPending();

        assertThat(poison.getSentAt()).isNotNull();
        assertThat(next.getSentAt()).isNotNull();
        assertThat(sent).hasSize(1);
        verify(repo).save(poison);
        verify(repo).save(next);
    }

    @Test
    void failingRepositoryDoesNotEscape() {
        var repo = mock(OutboxEntryRepository.class);
        when(repo.findTop100BySentAtIsNullOrderByIdAsc()).thenThrow(new IllegalStateException("db down"));

        org.assertj.core.api.Assertions.assertThatCode(() -> new OutboxPublisher(repo, m -> { }).publishPending())
                .doesNotThrowAnyException();
    }
}
