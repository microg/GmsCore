/*
 * SPDX-FileCopyrightText: 2015, 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.wearable;

import com.google.android.gms.wearable.Asset;

import org.microg.wearable.proto.MessagePiece;
import org.microg.wearable.proto.RootMessage;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import okio.ByteString;

public abstract class WearableConnection implements Runnable, Closeable {
    public static final int OUTBOUND_CHUNK_BYTES = 16 * 1024;
    public static final int MAX_MESSAGE_BYTES = 16 * 1024 * 1024;
    private static final int NUM_QUEUES = 8;

    private final Listener listener;
    private final AtomicInteger nextQueue = new AtomicInteger(0);
    private final Map<Integer, InboundAssembly> queues = new HashMap<Integer, InboundAssembly>();

    protected WearableConnection(Listener listener) {
        this.listener = listener;
        if (this.listener instanceof MessageListener) {
            ((MessageListener) this.listener).setConnection(this);
        }
    }

    protected abstract void writeMessagePiece(MessagePiece piece) throws IOException;

    protected abstract MessagePiece readMessagePiece() throws IOException;

    public void writeMessage(RootMessage message) throws IOException {
        if (message == null) throw new IllegalArgumentException("message must not be null");
        byte[] encoded = message.encode();
        String digest = Asset.calculateDigest(encoded);
        if (encoded.length <= OUTBOUND_CHUNK_BYTES) {
            writeMessagePiece(new MessagePiece.Builder()
                    .data(ByteString.of(encoded))
                    .digest(digest)
                    .thisPiece(1)
                    .totalPieces(1)
                    .queueId(1)
                    .build());
            return;
        }
        int queueId = (Math.abs(nextQueue.getAndIncrement()) % NUM_QUEUES) + 1;
        int totalPieces = (encoded.length + OUTBOUND_CHUNK_BYTES - 1) / OUTBOUND_CHUNK_BYTES;
        for (int idx = 0; idx < totalPieces; idx++) {
            int offset = idx * OUTBOUND_CHUNK_BYTES;
            int len = Math.min(OUTBOUND_CHUNK_BYTES, encoded.length - offset);
            writeMessagePiece(new MessagePiece.Builder()
                    .data(ByteString.of(encoded, offset, len))
                    .digest(digest)
                    .thisPiece(idx + 1)
                    .totalPieces(totalPieces)
                    .queueId(queueId)
                    .build());
        }
    }

    public RootMessage readMessage() throws IOException {
        while (true) {
            MessagePiece piece = readMessagePiece();
            if (piece == null) {
                throw new EOFException("End of wearable piece stream");
            }
            int total = piece.totalPieces != null ? piece.totalPieces : 1;
            int current = piece.thisPiece != null ? piece.thisPiece : 1;
            byte[] payload = piece.data != null ? piece.data.toByteArray() : new byte[0];
            if (total <= 0 || current <= 0 || current > total) {
                throw new IOException("Invalid MessagePiece bounds: " + current + "/" + total);
            }
            if (total == 1) {
                verifyDigest(payload, piece.digest);
                return RootMessage.ADAPTER.decode(payload);
            }
            int queueKey = piece.queueId != null ? piece.queueId : 0;
            InboundAssembly assembly = queues.get(queueKey);
            if (current == 1) {
                assembly = new InboundAssembly(piece.digest, total);
                queues.put(queueKey, assembly);
            } else if (assembly == null || assembly.expectedPiece != current || !equalsNullable(assembly.digest, piece.digest) || assembly.totalPieces != total) {
                queues.remove(queueKey);
                throw new IOException("Out-of-sequence MessagePiece on queue " + queueKey + ": piece " + current + "/" + total);
            }
            if (assembly.buffer.size() + payload.length > MAX_MESSAGE_BYTES) {
                queues.remove(queueKey);
                throw new IOException("Inbound Wearable message exceeds MAX_MESSAGE_BYTES");
            }
            assembly.buffer.write(payload);
            assembly.expectedPiece = current + 1;
            if (current == total) {
                queues.remove(queueKey);
                byte[] fullBytes = assembly.buffer.toByteArray();
                verifyDigest(fullBytes, assembly.digest);
                return RootMessage.ADAPTER.decode(fullBytes);
            }
        }
    }

    private static void verifyDigest(byte[] bytes, String expectedDigest) throws IOException {
        if (expectedDigest != null && !expectedDigest.isEmpty()) {
            String actual = Asset.calculateDigest(bytes);
            if (!expectedDigest.equals(actual)) {
                throw new IOException("MessagePiece SHA-1 digest mismatch: expected " + expectedDigest + ", got " + actual);
            }
        }
    }

    private static boolean equalsNullable(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    @Override
    public void run() {
        try {
            if (listener != null) {
                listener.onConnected(this);
            }
            while (!Thread.currentThread().isInterrupted()) {
                RootMessage message = readMessage();
                if (listener != null && message != null) {
                    listener.onMessage(this, message);
                }
            }
        } catch (IOException ignored) {
        } finally {
            try {
                close();
            } catch (IOException ignored) {
            }
            if (listener != null) {
                listener.onDisconnected();
            }
        }
    }

    private static final class InboundAssembly {
        final String digest;
        final int totalPieces;
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int expectedPiece = 1;

        InboundAssembly(String digest, int totalPieces) {
            this.digest = digest;
            this.totalPieces = totalPieces;
        }
    }

    public interface Listener {
        void onConnected(WearableConnection connection);

        void onMessage(WearableConnection connection, RootMessage message);

        void onDisconnected();
    }
}
