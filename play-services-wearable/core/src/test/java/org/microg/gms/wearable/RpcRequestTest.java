/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;
import com.google.android.gms.wearable.ConnectionConfiguration;
import org.junit.*;
import org.junit.runner.RunWith;
import org.microg.gms.common.PackageUtils;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.*;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import okio.ByteString;
import java.io.*;
import java.util.concurrent.*;
import org.robolectric.annotation.LooperMode;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class RpcRequestTest {
    private WearableImpl wearable;
    private Link link;
    private MessageHandler messages;
    private String owner;
    private final BlockingQueue<Result> completed = new LinkedBlockingQueue<>();

    @Before public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        owner = context.getPackageName();
        PackageInfo installed = new PackageInfo();
        installed.packageName = owner;
        installed.signatures = new Signature[]{new Signature("01020304")};
        Shadows.shadowOf(context.getPackageManager()).installPackage(installed);
        wearable = new WearableImpl(context, new NodeDatabaseHelper(context), new ConfigurationDatabaseHelper(context));
        link = new Link();
        messages = new MessageHandler(wearable, new ConnectionConfiguration("test", "address", 1, 0, true),
                "Phone", wearable.getLocalNodeId(), 0L);
        messages.onConnected(link);
        messages.onConnect(new Connect.Builder().id("peer").name("Watch").build());
        link.sent.clear();
    }

    @After public void tearDown() { wearable.stop(); }

    private Request send(int mode) throws Exception {
        wearable.sendRequest(owner, "peer", "/device_info/android_id", new byte[]{3}, mode,
                (status, id, data) -> completed.add(new Result(status, id, data)));
        RootMessage message = link.sent.poll(2, TimeUnit.SECONDS);
        assertNotNull(message);
        assertNull(completed.poll());
        return message.rpcResponse;
    }

    private int id(Request request) { return request.requestId + 31 * (request.generation + 527); }

    private Request reply(Request request, int senderRequestId) {
        return new Request.Builder().requestId(999).generation(91).packageName(owner)
                .signatureDigest(request.signatureDigest).targetNodeId(wearable.getLocalNodeId())
                .sourceNodeId("peer").path(request.path).senderRequestId(senderRequestId)
                .deliveryMode(request.deliveryMode).rawData(ByteString.of((byte) 7, (byte) 8)).build();
    }

    private void receive(Request response) throws Exception {
        // Round-trip the root envelope: field 18 must reach the transport, not MESSAGE_RECEIVED.
        RootMessage packet = new RootMessage.Builder().rpcResponse(response).build();
        messages.onMessage(link, RootMessage.ADAPTER.decode(RootMessage.ADAPTER.encode(packet)));
        drain();
    }

    private void drain() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        wearable.networkHandler.post(done::countDown);
        assertTrue(done.await(2, TimeUnit.SECONDS));
    }

    @Test public void requestUsesStockEnvelopeAndResponseIdNotReplySequence() throws Exception {
        Request request = send(1);
        assertNotNull(request);
        assertEquals(Boolean.TRUE, request.expectsResponse);
        assertEquals(Integer.valueOf(2), request.deliveryMode);
        assertEquals(Integer.valueOf(0), request.unknown5);
        assertEquals(owner, request.packageName);
        assertEquals(PackageUtils.firstSignatureDigest(RuntimeEnvironment.getApplication(), owner), request.signatureDigest);
        assertEquals("peer", request.targetNodeId);
        assertEquals(wearable.getLocalNodeId(), request.sourceNodeId);
        receive(reply(request, id(request)));
        Result result = completed.poll(2, TimeUnit.SECONDS);
        assertNotNull(result);
        assertEquals(0, result.status);
        assertEquals(id(request), result.id);
        assertArrayEquals(new byte[]{7, 8}, result.data);
        receive(reply(request, id(request)));
        assertNull(completed.poll());
    }

    @Test public void unknownWrongPeerPackageAndPathResponsesLeaveRequestPending() throws Exception {
        Request request = send(0);
        receive(reply(request, id(request) + 1));
        receive(reply(request, id(request)).newBuilder().sourceNodeId("other-peer").build());
        receive(reply(request, id(request)).newBuilder().packageName("other.package").build());
        receive(reply(request, id(request)).newBuilder().path("/wrong").build());
        receive(reply(request, id(request)).newBuilder().signatureDigest("wrong").build());
        messages.onMessage(new Link(), new RootMessage.Builder().rpcResponse(reply(request, id(request))).build());
        drain();
        assertNull(completed.poll());
        receive(reply(request, id(request)));
        assertEquals(0, completed.poll(2, TimeUnit.SECONDS).status);
    }

    @Test public void responseCanResetUnorderedModeToOrdered() throws Exception {
        Request request = send(1);
        receive(reply(request, id(request)).newBuilder().deliveryMode(1).build());
        assertEquals(0, completed.poll(2, TimeUnit.SECONDS).status);
    }

    @Test public void overlappingModesGetDistinctIdsAndEachCompletesWithItsOwnReply() throws Exception {
        // Both modes start at generation 2, request 1: the second one would reuse the first's pending reply ID.
        Request ordered = send(0);
        Request unordered = send(1);
        assertEquals(Integer.valueOf(1), ordered.deliveryMode);
        assertEquals(Integer.valueOf(2), unordered.deliveryMode);
        assertNotEquals(id(ordered), id(unordered));
        receive(reply(unordered, id(unordered)).newBuilder().rawData(ByteString.of((byte) 2)).build());
        Result first = completed.poll(2, TimeUnit.SECONDS);
        assertEquals(0, first.status);
        assertEquals(id(unordered), first.id);
        assertArrayEquals(new byte[]{2}, first.data);
        receive(reply(ordered, id(ordered)).newBuilder().rawData(ByteString.of((byte) 1)).build());
        Result second = completed.poll(2, TimeUnit.SECONDS);
        assertEquals(0, second.status);
        assertEquals(id(ordered), second.id);
        assertArrayEquals(new byte[]{1}, second.data);
    }

    @Test public void generationBumpKeepsEachModeContiguousOnTheWire() throws Exception {
        Request ordered1 = send(0);
        receive(reply(ordered1, id(ordered1)));
        assertEquals(0, completed.poll(2, TimeUnit.SECONDS).status);
        Request ordered2 = send(0);
        Request unordered1 = send(1);
        receive(reply(unordered1, id(unordered1)));
        assertEquals(0, completed.poll(2, TimeUnit.SECONDS).status);
        // Generation 2, request 2 would collide with the pending ordered request.
        Request unordered2 = send(1);
        Request unordered3 = send(1);
        Request ordered3 = send(0);
        assertWire(2, 1, ordered1);
        assertWire(2, 2, ordered2);
        assertWire(2, 3, ordered3);
        assertWire(2, 1, unordered1);
        assertWire(3, 1, unordered2);
        assertWire(3, 2, unordered3);
        // The bumped generation is persisted, so a restart moves past it.
        RpcHelper restarted = new RpcHelper(RuntimeEnvironment.getApplication());
        assertEquals(4, restarted.useConnectionState(owner, "peer", "/device_info/android_id", 1).generation);
    }

    private static void assertWire(int generation, int requestId, Request request) {
        assertEquals(Integer.valueOf(generation), request.generation);
        assertEquals(Integer.valueOf(requestId), request.requestId);
    }

    @Test public void lateReplyForTimedOutRequestDoesNotCompleteNewerRequest() throws Exception {
        Handler live = wearable.networkHandler;
        try {
            wearable.networkHandler = new Handler(Looper.getMainLooper());
            wearable.sendRequest(owner, "peer", "/device_info/android_id", null, 0,
                    (status, id, data) -> completed.add(new Result(status, id, data)));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Request expired = link.sent.remove().rpcResponse;
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(60, TimeUnit.SECONDS);
            assertEquals(15, completed.remove().status);
            // The other mode's first request would reuse the timed-out request's reply ID.
            wearable.sendRequest(owner, "peer", "/device_info/android_id", null, 1,
                    (status, id, data) -> completed.add(new Result(status, id, data)));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Request current = link.sent.remove().rpcResponse;
            messages.onMessage(link, new RootMessage.Builder().rpcResponse(reply(expired, id(expired))).build());
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertNull(completed.poll());
            messages.onMessage(link, new RootMessage.Builder().rpcResponse(reply(current, id(current))).build());
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Result result = completed.remove();
            assertEquals(0, result.status);
            assertEquals(id(current), result.id);
        } finally {
            wearable.networkHandler = live;
        }
    }

    @Test public void concurrentRequestsCompleteBySenderIdOutOfOrder() throws Exception {
        Request first = send(1);
        Request second = send(1);
        receive(reply(second, id(second)));
        assertEquals(id(second), completed.poll(2, TimeUnit.SECONDS).id);
        receive(reply(first, id(first)));
        assertEquals(id(first), completed.poll(2, TimeUnit.SECONDS).id);
    }

    @Test public void timeoutCompletesOnceAndLateResponseIsIgnored() throws Exception {
        // Use a controlled looper so the stock 60-second deadline costs no wall-clock wait.
        Handler live = wearable.networkHandler;
        try {
            wearable.networkHandler = new Handler(Looper.getMainLooper());
            wearable.sendRequest(owner, "peer", "/timeout", null, 0,
                    (status, id, data) -> completed.add(new Result(status, id, data)));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Request request = link.sent.remove().rpcResponse;
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(59, TimeUnit.SECONDS);
            assertNull(completed.poll());
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
            Result result = completed.poll();
            assertNotNull(result);
            assertEquals(15, result.status);
            assertEquals(-1, result.id);
            messages.onMessage(link, new RootMessage.Builder().rpcResponse(reply(request, id(request))).build());
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertNull(completed.poll());
        } finally {
            wearable.networkHandler = live;
        }
    }

    @Test public void disconnectFailsPendingOnceAndUnreachableRequestDoesNotWait() throws Exception {
        Request request = send(1);
        wearable.onDisconnectReceived(link, new Connect.Builder().id("peer").build());
        drain();
        assertEquals(4000, completed.poll(2, TimeUnit.SECONDS).status);
        receive(reply(request, id(request)));
        assertNull(completed.poll());
        wearable.sendRequest(owner, "peer", "/missing", null, 1,
                (status, id, data) -> completed.add(new Result(status, id, data)));
        drain();
        assertEquals(4000, completed.poll(2, TimeUnit.SECONDS).status);
    }

    @Test public void replacementLinkFailsOldRequestsAndStaleDisconnectDoesNotFailNewOnes() throws Exception {
        send(1);
        Link old = link;
        link = new Link();
        wearable.onConnectReceived(link, "test", new Connect.Builder().id("peer").name("Watch").build());
        drain();
        assertEquals(4000, completed.poll(2, TimeUnit.SECONDS).status);
        Request current = send(1);
        wearable.onDisconnectReceived(old, new Connect.Builder().id("peer").build());
        drain();
        assertNull(completed.poll());
        messages.onMessage(old, new RootMessage.Builder().rpcResponse(reply(current, id(current))).build());
        drain();
        assertNull(completed.poll());
        receive(reply(current, id(current)));
        assertEquals(0, completed.poll(2, TimeUnit.SECONDS).status);
    }

    @Test public void writeFailureCompletesAndDropsLaterResponse() throws Exception {
        link.failWrites = true;
        wearable.sendRequest(owner, "peer", "/write-failure", null, 0,
                (status, id, data) -> completed.add(new Result(status, id, data)));
        drain();
        assertEquals(8, completed.poll(2, TimeUnit.SECONDS).status);
        drain();
        assertNull(completed.poll());
        assertFalse(wearable.isConnected("peer"));
    }

    private static final class Result {
        final int status, id;
        final byte[] data;
        Result(int status, int id, byte[] data) { this.status = status; this.id = id; this.data = data; }
    }

    private static class Link extends WearableConnection {
        final BlockingQueue<RootMessage> sent = new LinkedBlockingQueue<>();
        boolean failWrites;
        Link() { super(new Listener() {
            public void onConnected(WearableConnection connection) {}
            public void onMessage(WearableConnection connection, RootMessage message) {}
            public void onDisconnected() {}
        }); }
        @Override public synchronized void writeMessage(RootMessage message) throws IOException {
            if (failWrites) throw new IOException("Closed link");
            sent.add(message);
        }
        @Override protected void writeMessagePiece(MessagePiece piece) {}
        @Override protected MessagePiece readMessagePiece() throws IOException { throw new EOFException(); }
        @Override public void close() {}
    }
}
