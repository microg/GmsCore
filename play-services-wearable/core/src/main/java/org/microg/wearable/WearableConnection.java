/*
 * SPDX-FileCopyrightText: 2015, 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.wearable;

import org.microg.wearable.proto.MessagePiece;
import org.microg.wearable.proto.RootMessage;
import okio.ByteString;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;

public abstract class WearableConnection implements Runnable {
    private static final int MAX_MESSAGE_SIZE = 20 * 1024 * 1024;
    private static final int MAX_PENDING_MESSAGES = 16;
    private final Listener listener;
    private final Map<Integer, Pieces> queues = new HashMap<>();
    private int bufferedBytes;

    protected WearableConnection(Listener listener) { this.listener = listener; }

    public static String calculateDigest(byte[] bytes) {
        try {
            return ByteString.of(MessageDigest.getInstance("SHA-1").digest(bytes)).base64Url().replace("=", "");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    public synchronized void writeMessage(RootMessage message) throws IOException {
        byte[] bytes = message.encode();
        if (bytes.length > MAX_MESSAGE_SIZE) throw new IOException("Message exceeds size limit");
        writeMessagePiece(new MessagePiece.Builder().data(ByteString.of(bytes))
                .digest(calculateDigest(bytes)).thisPiece(1).totalPieces(1).build());
    }

    protected abstract void writeMessagePiece(MessagePiece piece) throws IOException;
    protected abstract MessagePiece readMessagePiece() throws IOException;
    public abstract void close() throws IOException;

    protected RootMessage readMessage() throws IOException {
        while (true) {
            MessagePiece piece = readMessagePiece();
            if (piece.data == null || piece.thisPiece == null || piece.totalPieces == null
                    || piece.thisPiece < 1 || piece.totalPieces < piece.thisPiece
                    || piece.totalPieces > MAX_MESSAGE_SIZE) throw new IOException("Invalid message piece");
            if (piece.totalPieces == 1) return decode(piece.data.toByteArray(), piece.digest);
            if (piece.queueId == null || piece.digest == null) throw new IOException("Missing piece identity");
            Pieces pending = queues.get(piece.queueId);
            if (piece.thisPiece == 1) {
                if (pending != null || queues.size() >= MAX_PENDING_MESSAGES) throw new IOException("Too many pending messages");
                pending = new Pieces(piece.digest, piece.totalPieces);
                queues.put(piece.queueId, pending);
            }
            if (pending == null || pending.next != piece.thisPiece || pending.total != piece.totalPieces
                    || !pending.digest.equals(piece.digest)) throw new IOException("Out-of-order message piece");
            if (piece.data.size() > MAX_MESSAGE_SIZE - bufferedBytes) throw new IOException("Buffered messages exceed size limit");
            piece.data.write(pending.bytes);
            bufferedBytes += piece.data.size();
            pending.next++;
            if (piece.thisPiece.equals(piece.totalPieces)) {
                queues.remove(piece.queueId);
                bufferedBytes -= pending.bytes.size();
                return decode(pending.bytes.toByteArray(), pending.digest);
            }
        }
    }

    private RootMessage decode(byte[] bytes, String digest) throws IOException {
        if (digest == null || !calculateDigest(bytes).equals(digest)) throw new IOException("Message digest mismatch");
        return RootMessage.ADAPTER.decode(bytes);
    }

    @Override public void run() {
        try {
            listener.onConnected(this);
            while (!Thread.currentThread().isInterrupted()) listener.onMessage(this, readMessage());
        } catch (IOException e) {
            // EOF and malformed messages both terminate this link.
        } finally {
            try { close(); } catch (IOException ignored) {}
            queues.clear();
            listener.onDisconnected();
        }
    }

    private static class Pieces {
        final String digest;
        final int total;
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int next = 1;
        Pieces(String digest, int total) { this.digest = digest; this.total = total; }
    }

    public interface Listener {
        void onConnected(WearableConnection connection);
        void onMessage(WearableConnection connection, RootMessage message);
        void onDisconnected();
    }
}
