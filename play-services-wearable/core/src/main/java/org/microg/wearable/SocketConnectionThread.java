/*
 * SPDX-FileCopyrightText: 2015, 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.wearable;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

public final class SocketConnectionThread extends Thread {
    private final int port;
    private final WearableConnection.Listener listener;
    private volatile boolean stopped;
    private ServerSocket server;
    private StreamWearableConnection connection;

    private SocketConnectionThread(int port, WearableConnection.Listener listener) {
        super("WearableTcpServer");
        this.port = port;
        this.listener = listener;
    }

    public static SocketConnectionThread serverListen(int port, WearableConnection.Listener listener) {
        return new SocketConnectionThread(port, listener);
    }

    public synchronized WearableConnection getWearableConnection() { return connection; }

    public synchronized void close() {
        stopped = true;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        try { if (connection != null) connection.close(); } catch (IOException ignored) {}
        interrupt();
    }

    @Override public void run() {
        try {
            synchronized (this) {
                if (stopped) return;
                server = new ServerSocket(port, 1, InetAddress.getLoopbackAddress());
            }
            while (!stopped) {
                Socket socket = server.accept();
                synchronized (this) {
                    if (stopped) { socket.close(); break; }
                    connection = new StreamWearableConnection(socket.getInputStream(), socket.getOutputStream(), listener, socket);
                }
                connection.run();
                synchronized (this) { connection = null; }
            }
        } catch (IOException e) {
            // Closing the server interrupts accept().
        } finally {
            close();
        }
    }
}
