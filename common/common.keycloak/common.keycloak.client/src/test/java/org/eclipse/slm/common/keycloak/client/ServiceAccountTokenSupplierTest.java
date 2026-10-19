package org.eclipse.slm.common.keycloak.client;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceAccountTokenSupplierTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    static class MutableClock extends Clock {
        volatile Instant now = NOW;
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }

    private static JwtAuthenticationToken jwt(String value, Instant exp) {
        return new JwtAuthenticationToken(Jwt.withTokenValue(value)
                .header("alg", "none").claim("sub", "svc")
                .issuedAt(NOW).expiresAt(exp).build());
    }

    @Test
    void returnsRawTokenAndServesSecondCallFromCache() {
        var calls = new AtomicInteger();
        var clock = new MutableClock();
        var supplier = new ServiceAccountTokenSupplier(
                () -> { calls.incrementAndGet(); return jwt("tok-" + calls.get(), NOW.plusSeconds(300)); }, clock);

        assertThat(supplier.get()).isEqualTo("tok-1");
        clock.now = NOW.plusSeconds(100);
        assertThat(supplier.get()).isEqualTo("tok-1");
        assertThat(calls).hasValue(1);
    }

    @Test
    void refreshesThirtySecondsBeforeExpiry() {
        var calls = new AtomicInteger();
        var clock = new MutableClock();
        var supplier = new ServiceAccountTokenSupplier(
                () -> { calls.incrementAndGet(); return jwt("tok-" + calls.get(), NOW.plusSeconds(300)); }, clock);

        supplier.get();
        clock.now = NOW.plusSeconds(269);
        assertThat(supplier.get()).isEqualTo("tok-1");
        clock.now = NOW.plusSeconds(270);
        assertThat(supplier.get()).isEqualTo("tok-2");
        assertThat(calls).hasValue(2);
    }

    @Test
    void failureIsNotCachedAndNextCallRetries() {
        var calls = new AtomicInteger();
        var supplier = new ServiceAccountTokenSupplier(() -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("boom");
            return jwt("ok", NOW.plusSeconds(300));
        }, new MutableClock());

        assertThatThrownBy(supplier::get).isInstanceOf(RuntimeException.class);
        assertThat(supplier.get()).isEqualTo("ok");
        assertThat(calls).hasValue(2);
    }

    @Test
    void exceptionsDoNotLeakSecrets() {
        var supplier = new ServiceAccountTokenSupplier(() -> {
            throw new IllegalStateException("client_secret=TOPSECRET token=eyJabc");
        }, new MutableClock());

        assertThatThrownBy(supplier::get).satisfies(e -> {
            for (Throwable t = e; t != null; t = t.getCause()) {
                assertThat(String.valueOf(t.getMessage())).doesNotContain("TOPSECRET").doesNotContain("eyJabc");
            }
        });
    }

    @Test
    void nullTokenFromSourceFails() {
        var supplier = new ServiceAccountTokenSupplier(() -> null, new MutableClock());
        assertThatThrownBy(supplier::get).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void parallelCallsFetchOnlyOnce() throws Exception {
        var calls = new AtomicInteger();
        var inFetch = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Supplier<JwtAuthenticationToken> source = () -> {
            calls.incrementAndGet();
            inFetch.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new RuntimeException(e); }
            return jwt("shared", NOW.plusSeconds(300));
        };
        var supplier = new ServiceAccountTokenSupplier(source, new MutableClock());
        var pool = Executors.newFixedThreadPool(8);
        try {
            var futures = new java.util.ArrayList<Future<String>>();
            futures.add(pool.submit(supplier::get));
            assertThat(inFetch.await(5, TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < 7; i++) futures.add(pool.submit(supplier::get));
            Thread.sleep(200);
            release.countDown();
            for (var f : futures) assertThat(f.get(5, TimeUnit.SECONDS)).isEqualTo("shared");
            assertThat(calls).hasValue(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentCallersGetTheStillValidTokenWhileOneThreadRefreshes() throws Exception {
        var calls = new AtomicInteger();
        var inRefresh = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var clock = new MutableClock();
        var supplier = new ServiceAccountTokenSupplier(() -> {
            if (calls.incrementAndGet() == 2) {
                inRefresh.countDown();
                try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new RuntimeException(e); }
            }
            return jwt("tok-" + calls.get(), clock.now.plusSeconds(300));
        }, clock);
        assertThat(supplier.get()).isEqualTo("tok-1");
        clock.now = NOW.plusSeconds(280); // past exp - 30 s, before exp
        var pool = Executors.newFixedThreadPool(4);
        try {
            var refresher = pool.submit(supplier::get);
            assertThat(inRefresh.await(5, TimeUnit.SECONDS)).isTrue();

            // does not block on the running refresh
            for (int i = 0; i < 3; i++) {
                assertThat(pool.submit(supplier::get).get(1, TimeUnit.SECONDS)).isEqualTo("tok-1");
            }
            assertThat(refresher.isDone()).isFalse();

            release.countDown();
            assertThat(refresher.get(5, TimeUnit.SECONDS)).isEqualTo("tok-2");
            assertThat(supplier.get()).isEqualTo("tok-2");
            assertThat(calls).hasValue(2);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void callersWaitForTheRefreshIfTheCachedTokenHasExpired() throws Exception {
        var calls = new AtomicInteger();
        var inRefresh = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var clock = new MutableClock();
        var supplier = new ServiceAccountTokenSupplier(() -> {
            if (calls.incrementAndGet() == 2) {
                inRefresh.countDown();
                try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new RuntimeException(e); }
            }
            return jwt("tok-" + calls.get(), clock.now.plusSeconds(300));
        }, clock);
        supplier.get();
        clock.now = NOW.plusSeconds(300); // expired
        var pool = Executors.newFixedThreadPool(4);
        try {
            var refresher = pool.submit(supplier::get);
            assertThat(inRefresh.await(5, TimeUnit.SECONDS)).isTrue();
            var waiter = pool.submit(supplier::get);
            Thread.sleep(200);
            assertThat(waiter.isDone()).as("no expired token is handed out").isFalse();

            release.countDown();
            assertThat(refresher.get(5, TimeUnit.SECONDS)).isEqualTo("tok-2");
            assertThat(waiter.get(5, TimeUnit.SECONDS)).isEqualTo("tok-2");
            assertThat(calls).hasValue(2);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void failedRefreshFallsBackToTheStillValidToken() {
        var calls = new AtomicInteger();
        var clock = new MutableClock();
        var supplier = new ServiceAccountTokenSupplier(() -> {
            if (calls.incrementAndGet() == 2) throw new IllegalStateException("keycloak down");
            return jwt("tok-" + calls.get(), clock.now.plusSeconds(300));
        }, clock);
        supplier.get();
        clock.now = NOW.plusSeconds(280);

        assertThat(supplier.get()).isEqualTo("tok-1");
        assertThat(supplier.get()).isEqualTo("tok-3"); // failure not cached: next call refreshes again
        assertThat(calls).hasValue(3);
    }

    @Test
    void failedRefreshOfAnExpiredTokenFails() {
        var calls = new AtomicInteger();
        var clock = new MutableClock();
        var supplier = new ServiceAccountTokenSupplier(() -> {
            if (calls.incrementAndGet() == 2) throw new IllegalStateException("keycloak down");
            return jwt("tok-" + calls.get(), clock.now.plusSeconds(300));
        }, clock);
        supplier.get();
        clock.now = NOW.plusSeconds(300);

        assertThatThrownBy(supplier::get).isInstanceOf(IllegalStateException.class);
    }
}
