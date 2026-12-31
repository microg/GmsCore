/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable;

import org.microg.wearable.proto.*;
import okio.ByteString;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.channels.ClosedChannelException;

/** One stop-and-wait byte stream in each direction; no Android dependencies. */
final class ChannelSession {
    interface Sender { void send(ChannelRequest request) throws IOException; }
    interface Events { void closed(int type, int reason, int error); }
    private final long id;
    private final boolean opener;
    private final Sender sender;
    private final Events events;
    private long receiveSequence;
    private long sendSequence;
    private byte[] pending;
    private int offset;
    private boolean pendingFinal;
    private boolean inputClosed;
    private boolean outputClosed;
    private boolean awaitingAck;
    private IOException failure;
    private final Input input = new Input();
    private final Output output = new Output();

    ChannelSession(long id, boolean opener, Sender sender, Events events) {
        this.id = id; this.opener = opener; this.sender = sender; this.events = events;
    }
    InputStream input() { return input; }
    OutputStream output() { return output; }

    private void validate(ChannelDataHeader header) throws IOException {
        if (header == null || header.channelId == null || header.channelId != id
                || header.fromChannelOperator == null || header.fromChannelOperator == opener
                || header.requestId == null || header.requestId < 0) throw new IOException("Invalid channel packet identity");
    }

    synchronized void receive(ChannelDataRequest packet) throws IOException {
        validate(packet.header);
        if (packet.payload == null || packet.payload.size() > 65536) throw new IOException("Invalid channel payload size");
        long sequence = packet.header.requestId;
        if (sequence < receiveSequence) { ack(sequence, inputClosed); return; }
        if (sequence > receiveSequence) throw new IOException("Out-of-order channel data");
        if (inputClosed) { ack(sequence, true); return; }
        if (pending != null) return; // Retransmission before the consumer finishes this packet.
        pending = packet.payload.toByteArray();
        offset = 0;
        pendingFinal = Boolean.TRUE.equals(packet.finalMessage);
        notifyAll();
    }

    synchronized void acknowledge(ChannelDataAckRequest packet) throws IOException {
        validate(packet.header);
        if (packet.header.requestId > sendSequence) throw new IOException("Future channel ACK");
        if (!awaitingAck || packet.header.requestId != sendSequence) return;
        awaitingAck = false;
        sendSequence++;
        if (Boolean.TRUE.equals(packet.finalMessage) && !outputClosed) {
            outputClosed = true;
            events.closed(4, 0, 0);
        }
        notifyAll();
    }

    private void ack(long sequence, boolean last) throws IOException {
        try {
            sender.send(new ChannelRequest.Builder().version(0).origin(0).channelDataAckRequest(
                    new ChannelDataAckRequest(new ChannelDataHeader(id, opener, sequence), last)).build());
        } catch (IOException e) {
            abort(1, 0);
            throw e;
        }
    }

    private void consumed() throws IOException {
        ack(receiveSequence, pendingFinal);
        receiveSequence++;
        pending = null;
        if (pendingFinal) { inputClosed = true; events.closed(3, 0, 0); }
    }

    synchronized void abort(int reason, int error) {
        if (failure != null) return;
        failure = new IOException("Channel closed (reason " + reason + ", error " + error + ")");
        if (!inputClosed) events.closed(3, reason, error);
        if (!outputClosed) events.closed(4, reason, error);
        inputClosed = outputClosed = true;
        pending = null;
        notifyAll();
    }

    private void checkFailure() throws IOException { if (failure != null) throw failure; }
    private void await() throws InterruptedIOException {
        try { wait(); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted channel operation");
        }
    }

    private final class Input extends InputStream {
        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 255;
        }
        @Override public int read(byte[] bytes, int start, int length) throws IOException {
            if (start < 0 || length < 0 || start > bytes.length - length) throw new IndexOutOfBoundsException();
            if (length == 0) return 0;
            synchronized (ChannelSession.this) {
                while (true) {
                    // The previous read returned these bytes to the consumer. ACK only when it asks for more,
                    // after its write/handling completed, matching stock's file-receive ordering.
                    if (pending != null && offset == pending.length) consumed();
                    while (pending == null && !inputClosed && failure == null) await();
                    checkFailure();
                    if (pending == null) return -1;
                    if (offset < pending.length) break;
                }
                int count = Math.min(length, pending.length - offset);
                System.arraycopy(pending, offset, bytes, start, count);
                offset += count;
                return count;
            }
        }
        @Override public void close() throws IOException {
            synchronized (ChannelSession.this) {
                if (pending != null && offset == pending.length) consumed();
                if (inputClosed) return;
                ack(receiveSequence, true);
                inputClosed = true;
                pending = null;
                events.closed(3, 0, 0);
                ChannelSession.this.notifyAll();
            }
        }
    }

    private final class Output extends OutputStream {
        @Override public void write(int value) throws IOException { write(new byte[]{(byte) value}); }
        @Override public synchronized void write(byte[] bytes, int offset, int length) throws IOException {
            if (offset < 0 || length < 0 || offset > bytes.length - length) throw new IndexOutOfBoundsException();
            while (length > 0) {
                int count = Math.min(length, 64000);
                send(ByteString.of(bytes, offset, count), false);
                offset += count; length -= count;
            }
        }
        private void send(ByteString payload, boolean last) throws IOException {
            synchronized (ChannelSession.this) {
                checkFailure();
                // Without a failure, a closed output means the peer closed its input (or this side closed the output).
                if (outputClosed) throw new ClosedChannelException();
                awaitingAck = true;
                try {
                    sender.send(new ChannelRequest.Builder().version(0).origin(0).channelDataRequest(
                            new ChannelDataRequest(new ChannelDataHeader(id, opener, sendSequence), payload, last)).build());
                } catch (IOException e) {
                    abort(1, 0);
                    throw e;
                }
                long deadline = System.nanoTime() + 15_000_000_000L;
                while (awaitingAck && failure == null) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) { abort(1, 0); break; }
                    try { ChannelSession.this.wait(Math.max(1, remaining / 1_000_000)); }
                    catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        abort(1, 0);
                        throw new InterruptedIOException();
                    }
                }
                checkFailure();
            }
        }
        @Override public synchronized void close() throws IOException {
            synchronized (ChannelSession.this) { if (outputClosed) return; }
            send(ByteString.EMPTY, true);
            synchronized (ChannelSession.this) {
                if (!outputClosed) { outputClosed = true; events.closed(4, 0, 0); }
            }
        }
    }
}
