package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PreparedContextsTest {

    PreparedContexts contexts = new PreparedContexts();

    private static ResolvedJobContext context(String secret) {
        return new ResolvedJobContext(null, null, null, null, null, null, null, Map.of("p", secret), null, null, null);
    }

    @Test
    void takeReturnsThePutContextOnlyOnce() {
        var id = UUID.randomUUID();
        var ctx = context("pw-12345");
        contexts.put(id, ctx);
        assertThat(contexts.size()).isEqualTo(1);

        assertThat(contexts.take(id)).containsSame(ctx);
        assertThat(contexts.take(id)).isEmpty();
        assertThat(contexts.size()).isZero();
    }

    @Test
    void takeOfUnknownJobIsEmpty() {
        assertThat(contexts.take(UUID.randomUUID())).isEmpty();
    }

    @Test
    void discardRemovesTheContextAndIsIdempotent() {
        var id = UUID.randomUUID();
        contexts.put(id, context("pw-12345"));

        contexts.discard(id);
        contexts.discard(id);

        assertThat(contexts.take(id)).isEmpty();
        assertThat(contexts.size()).isZero();
    }

    @Test
    void contextsOfDifferentJobsAreIndependent() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var ctxB = context("pw-b");
        contexts.put(a, context("pw-a"));
        contexts.put(b, ctxB);

        contexts.discard(a);

        assertThat(contexts.take(b)).containsSame(ctxB);
    }

    @Test
    void secondPutForTheSameJobIsRejectedAndKeepsTheFirstContext() {
        var id = UUID.randomUUID();
        var first = context("pw-1");
        contexts.put(id, first);

        assertThatThrownBy(() -> contexts.put(id, context("pw-2")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("pw-");
        assertThat(contexts.take(id)).containsSame(first);
    }

    @Test
    void nullArgumentsAreRejected() {
        assertThatThrownBy(() -> contexts.put(null, context("x"))).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> contexts.put(UUID.randomUUID(), null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void toStringNeverPrintsContexts() {
        contexts.put(UUID.randomUUID(), context("pw-12345"));

        assertThat(contexts.toString()).doesNotContain("pw-12345").doesNotContain("p=");
    }

    @Test
    void concurrentTakeAndDiscardHandOutEachContextAtMostOnce() throws Exception {
        var pool = Executors.newFixedThreadPool(8);
        try {
            for (var round = 0; round < 200; round++) {
                var id = UUID.randomUUID();
                contexts.put(id, context("pw"));
                var start = new CountDownLatch(1);
                var results = new ArrayList<Future<Boolean>>();
                for (var t = 0; t < 4; t++) {
                    results.add(pool.submit(() -> { start.await(); return contexts.take(id).isPresent(); }));
                    results.add(pool.submit(() -> { start.await(); contexts.discard(id); return false; }));
                }
                start.countDown();
                var taken = 0;
                for (var f : results) {
                    if (f.get(10, TimeUnit.SECONDS)) {
                        taken++;
                    }
                }
                assertThat(taken).isLessThanOrEqualTo(1);
                assertThat(contexts.size()).isZero();
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
