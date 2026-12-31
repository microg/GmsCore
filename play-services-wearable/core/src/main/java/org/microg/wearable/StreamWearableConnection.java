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
    private static final int MAX_PIECE_SIZE = 20 * 1024 * 1024;
    private final DataInputStream input;
    private final DataOutputStream output;
    private final Closeable socket;

    public StreamWearableConnection(InputStream input, OutputStream output, Listener listener) {
        this(input, output, listener, null);
    }

    public StreamWearableConnection(InputStream input, OutputStream output, Listener listener, Closeable socket) {
        super(listener);
        this.input = new DataInputStream(input);
        this.output = new DataOutputStream(output);
        this.socket = socket;
    }

    @Override protected void writeMessagePiece(MessagePiece piece) throws IOException {
        byte[] bytes = piece.encode();
        output.writeInt(bytes.length);
        output.write(bytes);
        output.flush();
    }

    @Override protected MessagePiece readMessagePiece() throws IOException {
        int length = input.readInt();
        if (length <= 0 || length > MAX_PIECE_SIZE) throw new IOException("Invalid message piece size: " + length);
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        return MessagePiece.ADAPTER.decode(bytes);
    }

    @Override public void close() throws IOException {
        if (socket != null) {
            socket.close();
        } else {
            try { input.close(); } finally { output.close(); }
        }
    }
}
