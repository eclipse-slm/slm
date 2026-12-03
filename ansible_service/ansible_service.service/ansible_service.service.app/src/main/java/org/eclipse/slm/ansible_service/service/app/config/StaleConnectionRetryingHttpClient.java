package org.eclipse.slm.ansible_service.service.app.config;

import com.github.dockerjava.transport.DockerHttpClient;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketException;

/**
 * Repeats a request that failed because the pooled connection had been closed by the peer.
 *
 * <p>The Docker socket proxy (HAProxy) closes idle keep-alive connections after a few seconds. The zerodep transport
 * of docker-java never validates pooled connections ({@code validateAfterInactivity} is disabled), so after an idle
 * period the first requests fail with a {@code NoHttpResponseException} - one per stale connection of the pool, and
 * the pool holds as many connections as the jobs used in parallel before. Each failed attempt discards one stale
 * connection, therefore up to {@code maxAttempts} (pool size + 1) attempts are made. Only errors that show a closed
 * connection are repeated; a request whose body cannot be rewound is not repeated.
 */
final class StaleConnectionRetryingHttpClient implements DockerHttpClient {

    private final DockerHttpClient delegate;
    private final int maxAttempts;

    StaleConnectionRetryingHttpClient(DockerHttpClient delegate, int maxAttempts) {
        this.delegate = delegate;
        this.maxAttempts = Math.max(1, maxAttempts);
    }

    @Override
    public Response execute(Request request) {
        var body = request.body();
        var rewindable = body != null && body.markSupported();
        if (rewindable) {
            body.mark(Integer.MAX_VALUE);
        }
        for (var attempt = 1; ; attempt++) {
            try {
                return this.delegate.execute(request);
            } catch (RuntimeException e) {
                var retryable = isClosedConnection(e) && attempt < this.maxAttempts
                        && (body == null || rewindable) && request.hijackedInput() == null;
                if (!retryable) {
                    throw e;
                }
                if (rewindable) {
                    rewind(body, e);
                }
            }
        }
    }

    private static void rewind(InputStream body, RuntimeException cause) {
        try {
            body.reset();
        } catch (IOException ioe) {
            throw cause;
        }
    }

    /** True if the exception (chain) shows that the connection was closed before a response arrived. */
    static boolean isClosedConnection(Throwable error) {
        for (var t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            var name = t.getClass().getName();
            if (name.endsWith("NoHttpResponseException") || name.endsWith("ConnectionClosedException")) {
                return true;
            }
            if (t instanceof SocketException) {
                var message = t.getMessage() == null ? "" : t.getMessage().toLowerCase();
                if (message.contains("connection reset") || message.contains("broken pipe")) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public void close() throws IOException {
        this.delegate.close();
    }
}
