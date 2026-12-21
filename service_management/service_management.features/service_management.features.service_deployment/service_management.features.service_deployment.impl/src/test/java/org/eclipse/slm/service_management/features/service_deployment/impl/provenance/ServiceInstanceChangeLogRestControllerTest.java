package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ServiceInstanceChangeLogRestControllerTest {

    private final ChangeLogService changeLog = mock(ChangeLogService.class);
    private final InstanceProvenanceService provenance = mock(InstanceProvenanceService.class);
    private final KnownInstanceCheck known = mock(KnownInstanceCheck.class);
    private final JwtAuthenticationToken jwt = mock(JwtAuthenticationToken.class);
    private final UUID id = UUID.randomUUID();
    private ServiceInstanceChangeLogRestController controller;

    private static StoredChangeLogEntry stored(long sequence) {
        return new StoredChangeLogEntry(sequence, Instant.now(), "h" + sequence, null,
                new ChangeLogEntry(UUID.randomUUID(), Instant.now(), "X", null, null, null, null, null, List.of(), List.of(),
                        null, null, null, null, null, Map.of()), "SLM");
    }

    @BeforeEach
    void setUp() {
        controller = new ServiceInstanceChangeLogRestController(changeLog, provenance, known);
        when(known.exists(id)).thenReturn(true);
        when(provenance.canRead(eq(id), any())).thenReturn(true);
    }

    private void assertStatus(Runnable call, HttpStatus status) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(status));
    }

    @Test
    void unknownInstanceIsNotFoundEvenForAnAdmin() {
        var unknown = UUID.randomUUID();
        when(provenance.canRead(eq(unknown), any())).thenReturn(true); // admins may read anything
        assertStatus(() -> controller.getEntries(unknown, 10, null, "asc", jwt), HttpStatus.NOT_FOUND);
        assertStatus(() -> controller.verify(unknown, jwt), HttpStatus.NOT_FOUND);
        verifyNoInteractions(changeLog);
    }

    @Test
    void callerWithoutAccessIsNotFound() {
        when(provenance.canRead(eq(id), any())).thenReturn(false);
        assertStatus(() -> controller.getEntries(id, 10, null, "asc", jwt), HttpStatus.NOT_FOUND);
        verifyNoInteractions(changeLog);
    }

    @Test
    void invalidLimitOrOrderIsABadRequest() {
        assertStatus(() -> controller.getEntries(id, 0, null, "asc", jwt), HttpStatus.BAD_REQUEST);
        assertStatus(() -> controller.getEntries(id, ServiceInstanceChangeLogRestController.MAX_LIMIT + 1, null, "asc", jwt), HttpStatus.BAD_REQUEST);
        assertStatus(() -> controller.getEntries(id, 10, null, "sideways", jwt), HttpStatus.BAD_REQUEST);
    }

    @Test
    void pageCarriesTotalCountAndNextCursorOnlyWhenMoreFollow() {
        when(changeLog.count(id)).thenReturn(5L);
        when(changeLog.getPage(id, 0L, 3)).thenReturn(List.of(stored(1), stored(2), stored(3)));
        var last = controller.getEntries(id, 2, null, "asc", jwt);
        assertThat(last.getBody()).extracting(StoredChangeLogEntry::getSequence).containsExactly(1L, 2L);
        assertThat(last.getHeaders().getFirst("X-Next-Cursor")).isEqualTo("2");
        assertThat(last.getHeaders().getFirst("X-Total-Count")).isEqualTo("5");

        when(changeLog.getPage(id, 2L, 3)).thenReturn(List.of(stored(3)));
        var end = controller.getEntries(id, 2, 2L, "asc", jwt);
        assertThat(end.getBody()).hasSize(1);
        assertThat(end.getHeaders().getFirst("X-Next-Cursor")).isNull();
    }

    @Test
    void descendingPageStartsAtTheHead() {
        when(changeLog.getLatest(id, null, 3)).thenReturn(List.of(stored(9), stored(8), stored(7)));
        var response = controller.getEntries(id, 2, null, "DESC", jwt);
        assertThat(response.getBody()).extracting(StoredChangeLogEntry::getSequence).containsExactly(9L, 8L);
        assertThat(response.getHeaders().getFirst("X-Next-Cursor")).isEqualTo("8");
    }
}
