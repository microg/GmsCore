/*
 * SPDX-FileCopyrightText: 2015, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.wearable;

import org.microg.wearable.proto.MessagePiece;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class StreamWearableConnection extends WearableConnection {
    private static final int MAX_FRAME_SIZE_BYTES = MAX_PIECE_SIZE_BYTES + 1024;

    private final DataInputStream is;
    private final DataOutputStream os;
    private final Closeable transport;

    public StreamWearableConnection(InputStream inputStream, OutputStream outputStream, Closeable transport, Listener listener) {
        super(listener);
        this.is = new DataInputStream(inputStream);
        this.os = new DataOutputStream(outputStream);
        this.transport = transport;
    }

    @Override
    protected void writeMessagePiece(MessagePiece piece) throws IOException {
        byte[] bytes = MessagePiece.ADAPTER.encode(piece);
        os.writeInt(bytes.length);
        os.write(bytes);
        os.flush();
    }

    @Override
    protected MessagePiece readMessagePiece() throws IOException {
        int len;
        try {
            len = is.readInt();
        } catch (EOFException e) {
            return null;
        }
        if (len <= 0 || len > MAX_FRAME_SIZE_BYTES) {
            throw new IOException("Invalid frame size " + len + " (limit " + MAX_FRAME_SIZE_BYTES + ")");
        }
        byte[] bytes = new byte[len];
        is.readFully(bytes);
        return MessagePiece.ADAPTER.decode(bytes);
    }

    @Override
    public void close() throws IOException {
        IOException firstError = null;
        if (transport != null) {
            try {
                transport.close();
            } catch (IOException e) {
                firstError = e;
            }
        }
        try {
            is.close();
        } catch (IOException e) {
            if (firstError == null) firstError = e;
        }
        try {
            os.close();
        } catch (IOException e) {
            if (firstError == null) firstError = e;
        }
        if (firstError != null) {
            throw firstError;
        }
    }
}
