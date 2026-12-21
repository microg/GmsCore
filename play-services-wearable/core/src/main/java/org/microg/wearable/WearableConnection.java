/*
 * SPDX-FileCopyrightText: 2015, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.wearable;

import org.microg.wearable.proto.MessagePiece;
import org.microg.wearable.proto.RootMessage;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import okio.ByteString;

public abstract class WearableConnection implements Runnable {
    private static final String B64ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    public static final int DEFAULT_MAX_OUTBOUND_PIECE_BYTES = 16 * 1024;
    public static final int MAX_PIECE_SIZE_BYTES = 256 * 1024;
    public static final int MAX_MESSAGE_SIZE_BYTES = 16 * 1024 * 1024;
    public static final int MAX_INCOMPLETE_QUEUES = 8;

    private final Map<Integer, PendingQueue> piecesQueues = new HashMap<>();
    private final Listener listener;
    private final Object writeLock = new Object();
    private int maxOutboundPieceBytes = DEFAULT_MAX_OUTBOUND_PIECE_BYTES;
    private int nextQueueId = 1;

    public WearableConnection(Listener listener) {
        this.listener = listener;
    }

    public void setMaxOutboundPieceBytes(int bytes) {
        if (bytes <= 0 || bytes > MAX_PIECE_SIZE_BYTES) {
            throw new IllegalArgumentException("Invalid piece size: " + bytes);
        }
        this.maxOutboundPieceBytes = bytes;
    }

    public static String base64encode(byte[] bytes) {
        int paddingCount = (3 - (bytes.length % 3)) % 3;
        byte[] padded = new byte[bytes.length + paddingCount];
        System.arraycopy(bytes, 0, padded, 0, bytes.length);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bytes.length; i += 3) {
            int j = ((padded[i] & 0xff) << 16) + ((padded[i + 1] & 0xff) << 8) + (padded[i + 2] & 0xff);
            sb.append(B64ALPHABET.charAt((j >> 18) & 0x3f))
                    .append(B64ALPHABET.charAt((j >> 12) & 0x3f))
                    .append(B64ALPHABET.charAt((j >> 6) & 0x3f))
                    .append(B64ALPHABET.charAt(j & 0x3f));
        }
        return sb.substring(0, sb.length() - paddingCount);
    }

    public static String calculateDigest(byte[] bytes) {
        try {
            return base64encode(MessageDigest.getInstance("SHA1").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA1 not supported", e);
        }
    }

    public void writeMessage(RootMessage message) throws IOException {
        byte[] bytes = RootMessage.ADAPTER.encode(message);
        if (bytes.length > MAX_MESSAGE_SIZE_BYTES) {
            throw new IOException("Message size " + bytes.length + " exceeds limit " + MAX_MESSAGE_SIZE_BYTES);
        }
        String digest = calculateDigest(bytes);
        synchronized (writeLock) {
            int chunkSize = maxOutboundPieceBytes;
            if (bytes.length <= chunkSize) {
                writeMessagePiece(new MessagePiece.Builder()
                        .data(ByteString.of(bytes))
                        .digest(digest)
                        .thisPiece(1)
                        .totalPieces(1)
                        .build());
                return;
            }
            int totalPieces = (bytes.length + chunkSize - 1) / chunkSize;
            int queueId = nextQueueId++;
            if (nextQueueId > 0x7fff) nextQueueId = 1;
            for (int pieceIndex = 0; pieceIndex < totalPieces; pieceIndex++) {
                int offset = pieceIndex * chunkSize;
                int len = Math.min(chunkSize, bytes.length - offset);
                writeMessagePiece(new MessagePiece.Builder()
                        .data(ByteString.of(bytes, offset, len))
                        .digest(digest)
                        .thisPiece(pieceIndex + 1)
                        .totalPieces(totalPieces)
                        .queueId(queueId)
                        .build());
            }
        }
    }

    protected abstract void writeMessagePiece(MessagePiece piece) throws IOException;

    protected RootMessage readMessage() throws IOException {
        while (true) {
            MessagePiece piece = readMessagePiece();
            if (piece == null) {
                return null;
            }
            int totalPieces = piece.totalPieces != null ? piece.totalPieces : 1;
            int thisPiece = piece.thisPiece != null ? piece.thisPiece : 1;
            if (totalPieces <= 0 || thisPiece <= 0 || thisPiece > totalPieces) {
                throw new IOException("Invalid message piece numbering: " + thisPiece + "/" + totalPieces);
            }
            byte[] payload = piece.data != null ? piece.data.toByteArray() : new byte[0];
            if (payload.length > MAX_PIECE_SIZE_BYTES) {
                throw new IOException("Piece payload size " + payload.length + " exceeds limit " + MAX_PIECE_SIZE_BYTES);
            }
            if (totalPieces == 1) {
                if (piece.digest != null && !piece.digest.isEmpty() && !calculateDigest(payload).equals(piece.digest)) {
                    throw new IOException("Single-piece message digest mismatch");
                }
                return RootMessage.ADAPTER.decode(payload);
            }

            int queueId = piece.queueId != null ? piece.queueId : 0;
            if (thisPiece == 1) {
                if (!piecesQueues.containsKey(queueId) && piecesQueues.size() >= MAX_INCOMPLETE_QUEUES) {
                    throw new IOException("Too many incomplete message queues (" + piecesQueues.size() + ")");
                }
                PendingQueue existing = piecesQueues.get(queueId);
                if (existing != null) {
                    piecesQueues.remove(queueId);
                    throw new IOException("Queue " + queueId + " reused before message " + existing.digest + " finished");
                }
                PendingQueue queue = new PendingQueue(piece.digest, totalPieces);
                queue.add(payload);
                piecesQueues.put(queueId, queue);
            } else {
                PendingQueue queue = piecesQueues.get(queueId);
                if (queue == null) {
                    throw new IOException("Received piece " + thisPiece + " before piece 1 on queue " + queueId);
                }
                if (queue.digest != null && piece.digest != null && !queue.digest.equals(piece.digest)) {
                    piecesQueues.remove(queueId);
                    throw new IOException("Digest mismatch within queue " + queueId);
                }
                if (queue.pieces.size() + 1 != thisPiece || queue.totalPieces != totalPieces) {
                    piecesQueues.remove(queueId);
                    throw new IOException("Out-of-order piece " + thisPiece + "/" + totalPieces + " on queue " + queueId);
                }
                if (queue.totalBytes + payload.length > MAX_MESSAGE_SIZE_BYTES) {
                    piecesQueues.remove(queueId);
                    throw new IOException("Reassembled message size exceeds limit " + MAX_MESSAGE_SIZE_BYTES);
                }
                queue.add(payload);
                if (thisPiece == totalPieces) {
                    piecesQueues.remove(queueId);
                    byte[] merged = queue.merge();
                    String expectedDigest = piece.digest != null ? piece.digest : queue.digest;
                    if (expectedDigest != null && !expectedDigest.isEmpty() && !calculateDigest(merged).equals(expectedDigest)) {
                        throw new IOException("Merged pieces digest mismatch");
                    }
                    return RootMessage.ADAPTER.decode(merged);
                }
            }
        }
    }

    protected abstract MessagePiece readMessagePiece() throws IOException;

    public abstract void close() throws IOException;

    @Override
    public void run() {
        try {
            listener.onConnected(this);
            RootMessage message;
            while ((message = readMessage()) != null) {
                listener.onMessage(this, message);
            }
        } catch (IOException ignored) {
            // Connection closed or failed
        } finally {
            piecesQueues.clear();
            listener.onDisconnected();
        }
    }

    private static final class PendingQueue {
        final String digest;
        final int totalPieces;
        final List<byte[]> pieces;
        int totalBytes;

        PendingQueue(String digest, int totalPieces) {
            this.digest = digest;
            this.totalPieces = totalPieces;
            this.pieces = new ArrayList<>(Math.min(totalPieces, 64));
        }

        void add(byte[] chunk) {
            pieces.add(chunk);
            totalBytes += chunk.length;
        }

        byte[] merge() {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(totalBytes);
            for (byte[] chunk : pieces) {
                bos.write(chunk, 0, chunk.length);
            }
            return bos.toByteArray();
        }
    }

    public interface Listener {
        void onConnected(WearableConnection connection);

        void onMessage(WearableConnection connection, RootMessage message);

        void onDisconnected();
    }
}
