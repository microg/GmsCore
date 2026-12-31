/*
 * SPDX-FileCopyrightText: 2015, 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.wearable;

import org.microg.wearable.proto.MessagePiece;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class StreamWearableConnection extends WearableConnection {
    public static final int MAX_PIECE_SIZE = 256 * 1024;

    private final DataInputStream input;
    private final DataOutputStream output;
    private final Closeable underlying;
    private final Object writeLock = new Object();
    private volatile boolean closed = false;

    public StreamWearableConnection(InputStream inputStream, OutputStream outputStream, Closeable underlying, Listener listener) {
        super(listener);
        this.input = new DataInputStream(inputStream);
        this.output = new DataOutputStream(outputStream);
        this.underlying = underlying;
    }

    @Override
    protected void writeMessagePiece(MessagePiece piece) throws IOException {
        if (closed) throw new IOException("Connection closed");
        byte[] bytes = piece.encode();
        if (bytes.length > MAX_PIECE_SIZE) {
            throw new IOException("Outbound piece exceeds MAX_PIECE_SIZE: " + bytes.length);
        }
        synchronized (writeLock) {
            output.writeInt(bytes.length);
            output.write(bytes);
            output.flush();
        }
    }

    @Override
    protected MessagePiece readMessagePiece() throws IOException {
        if (closed) throw new IOException("Connection closed");
        int len = input.readInt();
        if (len <= 0 || len > MAX_PIECE_SIZE) {
            throw new IOException("Invalid piece frame length: " + len);
        }
        byte[] buf = new byte[len];
        input.readFully(buf);
        return MessagePiece.ADAPTER.decode(buf);
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        IOException firstError = null;
        try {
            input.close();
        } catch (IOException e) {
            firstError = e;
        }
        try {
            output.close();
        } catch (IOException e) {
            if (firstError == null) firstError = e;
        }
        if (underlying != null) {
            try {
                underlying.close();
            } catch (IOException e) {
                if (firstError == null) firstError = e;
            }
        }
        if (firstError != null) throw firstError;
    }
}
