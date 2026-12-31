/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable;

import org.junit.Test;
import org.microg.wearable.proto.*;
import okio.ByteString;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class ChannelSessionTest {
    @Test public void inputAcknowledgesPacketOnlyWhenReaderReturnsAfterHandlingIt() throws Exception {
        BlockingQueue<ChannelRequest> sent = new LinkedBlockingQueue<>();
        ChannelSession session = new ChannelSession(9, false, sent::add, (type, reason, error) -> {});
        ChannelDataRequest packet = new ChannelDataRequest(new ChannelDataHeader(9L, true, 0L), ByteString.decodeHex("616263"), false);
        session.receive(packet);
        session.receive(packet);
        assertEquals('a', session.input().read());
        byte[] remaining = new byte[2];
        assertEquals(2, session.input().read(remaining));
        assertArrayEquals(new byte[]{'b','c'}, remaining);
        // Like stock, the ACK waits until the consumer has written the bytes and asks for more.
        session.receive(packet);
        assertTrue(sent.isEmpty());
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> eof = worker.submit(() -> session.input().read());
            ChannelDataAckRequest first = sent.poll(1, TimeUnit.SECONDS).channelDataAckRequest;
            assertEquals(Long.valueOf(0), first.header.requestId);
            assertEquals(Boolean.FALSE, first.finalMessage);
            session.receive(new ChannelDataRequest(new ChannelDataHeader(9L, true, 1L), ByteString.EMPTY, true));
            assertEquals(Integer.valueOf(-1), eof.get(1, TimeUnit.SECONDS));
            ChannelDataAckRequest last = sent.poll(1, TimeUnit.SECONDS).channelDataAckRequest;
            assertEquals(Long.valueOf(1), last.header.requestId);
            assertEquals(Boolean.TRUE, last.finalMessage);
        } finally { worker.shutdownNow(); }
        session.receive(packet);
        assertEquals(Long.valueOf(0), sent.poll(1, TimeUnit.SECONDS).channelDataAckRequest.header.requestId);
    }

    @Test public void emptyPacketWaitsForReaderBeforeAcknowledgement() throws Exception {
        BlockingQueue<ChannelRequest> sent = new LinkedBlockingQueue<>();
        ChannelSession session = new ChannelSession(9, false, sent::add, (type, reason, error) -> {});
        session.receive(new ChannelDataRequest(new ChannelDataHeader(9L, true, 0L), ByteString.EMPTY, true));
        assertTrue(sent.isEmpty());
        assertEquals(-1, session.input().read());
        assertEquals(Boolean.TRUE, sent.poll().channelDataAckRequest.finalMessage);
    }

    @Test public void closingInputAcknowledgesPromptlyAndKeepsOutputOpen() throws Exception {
        BlockingQueue<ChannelRequest> sent = new LinkedBlockingQueue<>();
        ChannelSession session = new ChannelSession(9, false, sent::add, (type, reason, error) -> {});
        session.receive(new ChannelDataRequest(new ChannelDataHeader(9L, true, 0L), ByteString.decodeHex("616263"), false));
        assertEquals('a', session.input().read()); // Application closes with two bytes still outstanding.
        session.input().close();
        ChannelDataAckRequest ack = sent.poll(1, TimeUnit.SECONDS).channelDataAckRequest;
        assertEquals(Long.valueOf(0), ack.header.requestId);
        assertEquals(Boolean.TRUE, ack.finalMessage);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<?> write = worker.submit(() -> { session.output().write(new byte[]{7}); return null; });
            ChannelDataRequest data = sent.poll(1, TimeUnit.SECONDS).channelDataRequest;
            assertArrayEquals(new byte[]{7}, data.payload.toByteArray());
            session.acknowledge(new ChannelDataAckRequest(new ChannelDataHeader(9L, true, 0L), false));
            write.get(1, TimeUnit.SECONDS);
        } finally { session.abort(1, 0); worker.shutdownNow(); }
    }

    @Test public void outputWaitsForMatchingAckAndPreservesDirection() throws Exception {
        BlockingQueue<ChannelRequest> sent = new LinkedBlockingQueue<>();
        ChannelSession session = new ChannelSession(9, true, sent::add, (type, reason, error) -> {});
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<?> result = worker.submit(() -> { session.output().write(new byte[]{1,2,3}); return null; });
            ChannelDataRequest packet = sent.poll(1, TimeUnit.SECONDS).channelDataRequest;
            assertEquals(Boolean.TRUE, packet.header.fromChannelOperator);
            assertEquals(Long.valueOf(0), packet.header.requestId);
            assertFalse(result.isDone());
            session.acknowledge(new ChannelDataAckRequest(new ChannelDataHeader(9L, false, 0L), false));
            result.get(1, TimeUnit.SECONDS);
        } finally { session.abort(1, 0); worker.shutdownNow(); }
    }

    @Test public void disconnectUnblocksReaderAndWriterWithFailure() throws Exception {
        BlockingQueue<ChannelRequest> sent = new LinkedBlockingQueue<>();
        ChannelSession session = new ChannelSession(9, true, sent::add, (type, reason, error) -> {});
        ExecutorService worker = Executors.newFixedThreadPool(2);
        try {
            Future<?> read = worker.submit(() -> { assertThrows(IOException.class, () -> session.input().read()); return null; });
            Future<?> write = worker.submit(() -> { assertThrows(IOException.class, () -> session.output().write(1)); return null; });
            assertNotNull(sent.poll(1, TimeUnit.SECONDS));
            session.abort(1, 0);
            read.get(1, TimeUnit.SECONDS);
            write.get(1, TimeUnit.SECONDS);
        } finally { session.abort(1, 0); worker.shutdownNow(); }
    }

    @Test public void rejectsWrongDirectionAndOutOfOrderOrOversizedPackets() throws Exception {
        ChannelSession session = new ChannelSession(9, true, request -> {}, (type, reason, error) -> {});
        assertThrows(IOException.class, () -> session.receive(new ChannelDataRequest(new ChannelDataHeader(9L, true, 0L), ByteString.EMPTY, false)));
        assertThrows(IOException.class, () -> session.receive(new ChannelDataRequest(new ChannelDataHeader(9L, false, 1L), ByteString.EMPTY, false)));
        assertThrows(IOException.class, () -> session.receive(new ChannelDataRequest(new ChannelDataHeader(9L, false, 0L), ByteString.of(new byte[65537]), false)));
    }

    @Test public void failedSendTerminatesBothStreams() throws Exception {
        ChannelSession session = new ChannelSession(9, true, request -> { throw new IOException("link closed"); }, (type, reason, error) -> {});
        assertThrows(IOException.class, () -> session.output().write(1));
        assertThrows(IOException.class, () -> session.output().write(2));
        assertThrows(IOException.class, () -> session.input().read());
    }

    @Test public void failedAckAfterReadAbortsSessionWithError() throws Exception {
        List<int[]> closed = new CopyOnWriteArrayList<>();
        boolean[] linkDown = {false};
        ChannelSession session = new ChannelSession(9, false, request -> { if (linkDown[0]) throw new IOException("link closed"); },
                (type, reason, error) -> closed.add(new int[]{type, reason, error}));
        session.receive(new ChannelDataRequest(new ChannelDataHeader(9L, true, 0L), ByteString.decodeHex("616263"), false));
        linkDown[0] = true;
        byte[] bytes = new byte[3];
        assertEquals(3, session.input().read(bytes));
        // The next read acknowledges the handled packet; its ACK write fails.
        assertThrows(IOException.class, () -> session.input().read(bytes));
        linkDown[0] = false;
        // The consumed packet must not be re-acknowledged as a zero-length read.
        assertThrows(IOException.class, () -> session.input().read(bytes));
        assertArrayEquals(new int[]{3, 1, 0}, closed.get(0));
        assertArrayEquals(new int[]{4, 1, 0}, closed.get(1));
    }

    @Test public void failedCloseAckWakesBlockedReaderWithError() throws Exception {
        List<int[]> closed = new CopyOnWriteArrayList<>();
        ChannelSession session = new ChannelSession(9, false, request -> { throw new IOException("link closed"); },
                (type, reason, error) -> closed.add(new int[]{type, reason, error}));
        BlockingQueue<Object> result = new LinkedBlockingQueue<>();
        Thread reader = new Thread(() -> {
            try { result.add(session.input().read()); } catch (IOException e) { result.add(e); }
        });
        reader.setDaemon(true);
        reader.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (reader.getState() != Thread.State.WAITING && System.nanoTime() < deadline) Thread.sleep(5);
        assertEquals(Thread.State.WAITING, reader.getState());
        assertThrows(IOException.class, () -> session.input().close());
        assertTrue(result.poll(1, TimeUnit.SECONDS) instanceof IOException);
        assertArrayEquals(new int[]{3, 1, 0}, closed.get(0));
    }

    @Test public void splitsLargeWritesAtPeerBufferLimit() throws Exception {
        BlockingQueue<ChannelRequest> sent = new LinkedBlockingQueue<>();
        ChannelSession session = new ChannelSession(9, true, sent::add, (type, reason, error) -> {});
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<?> result = worker.submit(() -> { session.output().write(new byte[64001]); return null; });
            ChannelDataRequest first = sent.poll(1, TimeUnit.SECONDS).channelDataRequest;
            assertEquals(64000, first.payload.size());
            session.acknowledge(new ChannelDataAckRequest(new ChannelDataHeader(9L, false, 0L), false));
            ChannelDataRequest second = sent.poll(1, TimeUnit.SECONDS).channelDataRequest;
            assertEquals(1, second.payload.size());
            assertEquals(Long.valueOf(1), second.header.requestId);
            session.acknowledge(new ChannelDataAckRequest(new ChannelDataHeader(9L, false, 1L), false));
            result.get(1, TimeUnit.SECONDS);
        } finally { session.abort(1, 0); worker.shutdownNow(); }
    }
}
