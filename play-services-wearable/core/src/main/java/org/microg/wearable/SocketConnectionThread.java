/*
 * SPDX-FileCopyrightText: 2015, 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.wearable;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

public abstract class SocketConnectionThread extends Thread implements Closeable {
    private volatile WearableConnection wearableConnection;

    protected void setWearableConnection(WearableConnection wearableConnection) {
        this.wearableConnection = wearableConnection;
    }

    public WearableConnection getWearableConnection() {
        return wearableConnection;
    }

    @Override
    public abstract void close();

    public static SocketConnectionThread serverListen(final int port, final WearableConnection.Listener listener) {
        return serverListen(null, port, listener);
    }

    public static SocketConnectionThread serverListen(final InetAddress bindAddr, final int port, final WearableConnection.Listener listener) {
        return new SocketConnectionThread() {
            private volatile ServerSocket serverSocket;
            private volatile boolean closed = false;

            @Override
            public void run() {
                try {
                    serverSocket = bindAddr != null ? new ServerSocket(port, 8, bindAddr) : new ServerSocket(port);
                    while (!closed && !isInterrupted()) {
                        Socket accepted = serverSocket.accept();
                        SocketWearableConnection conn = new SocketWearableConnection(accepted, listener);
                        setWearableConnection(conn);
                        conn.run();
                    }
                } catch (IOException ignored) {
                } finally {
                    close();
                }
            }

            @Override
            public void close() {
                closed = true;
                WearableConnection conn = getWearableConnection();
                if (conn != null) {
                    try {
                        conn.close();
                    } catch (IOException ignored) {
                    }
                }
                ServerSocket ss = serverSocket;
                if (ss != null) {
                    try {
                        ss.close();
                    } catch (IOException ignored) {
                    }
                }
                interrupt();
            }
        };
    }

    public static SocketConnectionThread clientConnect(final int port, final WearableConnection.Listener listener) {
        return clientConnect("127.0.0.1", port, listener);
    }

    public static SocketConnectionThread clientConnect(final String host, final int port, final WearableConnection.Listener listener) {
        return new SocketConnectionThread() {
            private volatile Socket socket;
            private volatile boolean closed = false;

            @Override
            public void run() {
                while (!closed && !isInterrupted()) {
                    try {
                        Socket s = new Socket();
                        this.socket = s;
                        s.connect(new InetSocketAddress(host, port), 10000);
                        SocketWearableConnection conn = new SocketWearableConnection(s, listener);
                        setWearableConnection(conn);
                        conn.run();
                    } catch (IOException ignored) {
                    }
                    if (!closed && !isInterrupted()) {
                        try {
                            Thread.sleep(5000);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            }

            @Override
            public void close() {
                closed = true;
                WearableConnection conn = getWearableConnection();
                if (conn != null) {
                    try {
                        conn.close();
                    } catch (IOException ignored) {
                    }
                }
                Socket s = socket;
                if (s != null) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                }
                interrupt();
            }
        };
    }
}
