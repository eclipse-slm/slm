package org.eclipse.slm.ansible_service.service.app.config;

import com.github.dockerjava.transport.DockerHttpClient;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.SocketException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class StaleConnectionRetryingHttpClientTest {

    /** Same name as the class of the shaded httpclient5 so the check by name is exercised. */
    static class NoHttpResponseException extends IOException {
        NoHttpResponseException() {
            super("The target server failed to respond");
        }
    }

    private static DockerHttpClient failingTimes(int failures, AtomicInteger calls, RuntimeException error) {
        var response = mock(DockerHttpClient.Response.class);
        return new DockerHttpClient() {
            @Override
            public Response execute(Request request) {
                if (calls.incrementAndGet() <= failures) {
                    throw error;
                }
                return response;
            }

            @Override
            public void close() {
            }
        };
    }

    private static DockerHttpClient.Request get() {
        return DockerHttpClient.Request.builder().method(DockerHttpClient.Request.Method.GET).path("/_ping").build();
    }

    @Test
    void repeatsUntilTheStaleConnectionsOfThePoolAreUsedUp() {
        var calls = new AtomicInteger();
        var client = new StaleConnectionRetryingHttpClient(
                failingTimes(7, calls, new RuntimeException(new NoHttpResponseException())), 10);

        assertThat(client.execute(get())).isNotNull();
        assertThat(calls).hasValue(8);
    }

    @Test
    void givesUpAfterTheMaximumNumberOfAttempts() {
        var calls = new AtomicInteger();
        var client = new StaleConnectionRetryingHttpClient(
                failingTimes(100, calls, new RuntimeException(new NoHttpResponseException())), 4);

        assertThatThrownBy(() -> client.execute(get())).isInstanceOf(RuntimeException.class);
        assertThat(calls).hasValue(4);
    }

    @Test
    void doesNotRepeatOtherErrors() {
        var calls = new AtomicInteger();
        var client = new StaleConnectionRetryingHttpClient(
                failingTimes(1, calls, new RuntimeException(new java.net.ConnectException("refused"))), 10);

        assertThatThrownBy(() -> client.execute(get())).isInstanceOf(RuntimeException.class);
        assertThat(calls).hasValue(1);
    }

    @Test
    void repeatsAfterAConnectionReset() {
        var calls = new AtomicInteger();
        var client = new StaleConnectionRetryingHttpClient(
                failingTimes(1, calls, new RuntimeException(new SocketException("Connection reset"))), 10);

        assertThat(client.execute(get())).isNotNull();
        assertThat(calls).hasValue(2);
    }

    @Test
    void doesNotRepeatARequestWithABodyThatCannotBeRewound() {
        var calls = new AtomicInteger();
        var stream = new ByteArrayInputStream(new byte[]{1}) {
            @Override
            public boolean markSupported() {
                return false;
            }
        };
        var request = DockerHttpClient.Request.builder().method(DockerHttpClient.Request.Method.POST).path("/x")
                .body(stream).build();
        var client = new StaleConnectionRetryingHttpClient(
                failingTimes(1, calls, new RuntimeException(new NoHttpResponseException())), 10);

        assertThatThrownBy(() -> client.execute(request)).isInstanceOf(RuntimeException.class);
        assertThat(calls).hasValue(1);
    }

    @Test
    void rewindsABodyBeforeRepeating() {
        var calls = new AtomicInteger();
        var stream = new ByteArrayInputStream(new byte[]{1, 2, 3});
        var request = DockerHttpClient.Request.builder().method(DockerHttpClient.Request.Method.POST).path("/x")
                .body(stream).build();
        // consumption is simulated by the failing delegate below
        var consuming = new DockerHttpClient() {
            @Override
            public Response execute(Request r) {
                try {
                    var bytes = r.body().readAllBytes();
                    if (calls.incrementAndGet() == 1) {
                        throw new RuntimeException(new NoHttpResponseException());
                    }
                    assertThat(bytes).containsExactly(1, 2, 3);
                    return mock(Response.class);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }

            @Override
            public void close() {
            }
        };

        assertThat(new StaleConnectionRetryingHttpClient(consuming, 3).execute(request)).isNotNull();
        assertThat(calls).hasValue(2);
    }
}
