package org.eclipse.slm.ansible_service.service.app;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Test server that accepts TCP connections, counts them and never answers. */
public final class SilentHttpServer implements AutoCloseable {

    private final ServerSocket server;
    private final AtomicInteger connections = new AtomicInteger();
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();

    public SilentHttpServer() throws IOException {
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        var acceptor = new Thread(() -> {
            while (!this.server.isClosed()) {
                try {
                    var socket = this.server.accept();
                    this.connections.incrementAndGet();
                    this.sockets.add(socket);
                } catch (IOException e) {
                    return;
                }
            }
        }, "silent-http-server");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public String url() {
        return "http://127.0.0.1:" + this.server.getLocalPort();
    }

    public int connections() {
        return this.connections.get();
    }

    @Override
    public void close() throws IOException {
        this.server.close();
        for (var socket : this.sockets) {
            socket.close();
        }
    }
}
