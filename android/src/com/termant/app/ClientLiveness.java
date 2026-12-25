package com.termant.app;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Watches a completed phone-bridge request for a disconnected requester. */
final class ClientLiveness implements AutoCloseable {
    private final AtomicBoolean active = new AtomicBoolean(true);
    private final Thread watcher;

    ClientLiveness(Socket socket, InputStream input, Thread requestThread) throws IOException {
        socket.setSoTimeout(500);
        watcher = new Thread(() -> {
            while (active.get()) {
                try {
                    // No data follows a normal non-file request. EOF or extra data
                    // cancels a pending operation instead of accepting it later.
                    input.read();
                    if (active.getAndSet(false)) requestThread.interrupt();
                    return;
                } catch (SocketTimeoutException e) {
                    // Allows close() to stop the watcher without closing the reply socket.
                } catch (IOException e) {
                    if (active.getAndSet(false)) requestThread.interrupt();
                    return;
                }
            }
        }, "phone-client-watch");
        watcher.setDaemon(true);
        watcher.start();
    }

    @Override public void close() {
        active.set(false);
        watcher.interrupt();
    }
}
