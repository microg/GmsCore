/*
 * SPDX-FileCopyrightText: 2015, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.wearable;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

public abstract class SocketConnectionThread extends Thread {

    private volatile SocketWearableConnection wearableConnection;
    protected volatile boolean closed = false;

    private SocketConnectionThread() {
        super();
    }

    protected void setWearableConnection(SocketWearableConnection wearableConnection) {
        this.wearableConnection = wearableConnection;
    }

    public SocketWearableConnection getWearableConnection() {
        return wearableConnection;
    }

    public abstract void close();

    public static SocketConnectionThread serverListen(final int port, final WearableConnection.Listener listener) {
        return new SocketConnectionThread() {
            private volatile ServerSocket serverSocket = null;
            private volatile Socket activeSocket = null;

            @Override
            public void close() {
                closed = true;
                Socket sock = activeSocket;
                if (sock != null) {
                    try {
                        sock.close();
                    } catch (IOException ignored) {
                    }
                    activeSocket = null;
                }
                ServerSocket ss = serverSocket;
                if (ss != null) {
                    try {
                        ss.close();
                    } catch (IOException ignored) {
                    }
                    serverSocket = null;
                }
                interrupt();
            }

            @Override
            public void run() {
                try {
                    serverSocket = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"));
                    while (!closed && !Thread.interrupted()) {
                        Socket socket = serverSocket.accept();
                        if (closed) {
                            socket.close();
                            break;
                        }
                        activeSocket = socket;
                        SocketWearableConnection connection = new SocketWearableConnection(socket, listener);
                        setWearableConnection(connection);
                        connection.run();
                        setWearableConnection(null);
                        activeSocket = null;
                    }
                } catch (IOException ignored) {
                    // Closed or failed
                } finally {
                    close();
                }
            }
        };
    }

    public static SocketConnectionThread clientConnect(final int port, final WearableConnection.Listener listener) {
        return new SocketConnectionThread() {
            private volatile Socket socket;

            @Override
            public void close() {
                closed = true;
                Socket s = socket;
                if (s != null) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                    socket = null;
                }
                interrupt();
            }

            @Override
            public void run() {
                try {
                    socket = new Socket("127.0.0.1", port);
                    SocketWearableConnection connection = new SocketWearableConnection(socket, listener);
                    setWearableConnection(connection);
                    connection.run();
                    setWearableConnection(null);
                } catch (IOException ignored) {
                    // Closed or failed
                } finally {
                    close();
                }
            }
        };
    }
}
