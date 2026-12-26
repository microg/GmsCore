/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable;

import android.content.Context;
import android.content.IntentFilter;
import android.os.PatternMatcher;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.ConnectionConfiguration;
import com.google.android.gms.wearable.internal.*;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.Connect;
import org.microg.wearable.proto.MessagePiece;
import org.microg.wearable.proto.Request;
import org.microg.wearable.proto.RootMessage;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import okio.ByteString;

import java.io.EOFException;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class RpcServiceDispatchTest {
    private Context context;
    private WearableImpl wearable;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        wearable = new WearableImpl(context, new NodeDatabaseHelper(context), new ConfigurationDatabaseHelper(context));
    }

    @After public void tearDown() {
        wearable.stop();
    }

    @Test public void registeredRpcServiceReceivesRequestAndRepliesWithMatchingEnvelope() throws Exception {
        IntentFilter filter = new IntentFilter("com.google.android.gms.wearable.REQUEST_RECEIVED");
        filter.addDataScheme("wear");
        filter.addDataAuthority("*", null);
        filter.addDataPath("/lock_screen/rpc", PatternMatcher.PATTERN_PREFIX);

        AtomicReference<MessageEventParcelable> receivedEvent = new AtomicReference<>();
        AtomicReference<IRpcResponseCallback> receivedCallback = new AtomicReference<>();
        wearable.addListener(context.getPackageName(), new IWearableListener.Stub() {
            @Override
            public void onRpcRequest(MessageEventParcelable event, IRpcResponseCallback callback) {
                receivedEvent.set(event);
                receivedCallback.set(callback);
            }
            @Override public void onDataChanged(DataHolder data) {}
            @Override public void onMessageReceived(MessageEventParcelable e) {}
            @Override public void onPeerConnected(NodeParcelable n) {}
            @Override public void onPeerDisconnected(NodeParcelable n) {}
            @Override public void onConnectedNodes(List<NodeParcelable> n) {}
            @Override public void onNotificationReceived(AncsNotificationParcelable n) {}
            @Override public void onChannelEvent(ChannelEventParcelable e) {}
            @Override public void onConnectedCapabilityChanged(CapabilityInfoParcelable i) {}
            @Override public void onEntityUpdate(AmsEntityUpdateParcelable u) {}
        }, new IntentFilter[]{filter}, null);

        Link link = new Link();
        Request request = new Request.Builder()
                .requestId(7)
                .generation(3)
                .packageName("com.google.android.gms")
                .signatureDigest("sig")
                .sourceNodeId("watch")
                .targetNodeId(wearable.getLocalNodeId())
                .path("/lock_screen/rpc/notify_configuration_finished_request")
                .expectsResponse(true)
                .deliveryMode(1)
                .rawData(ByteString.of(new byte[]{1, 2}))
                .build();

        wearable.receiveRpcRequest(link, "watch", request);

        assertNotNull(receivedCallback.get());
        MessageEventParcelable event = receivedEvent.get();
        assertEquals(7 + 31 * (3 + 527), event.requestId);
        assertEquals("watch", event.sourceNodeId);
        assertEquals("/lock_screen/rpc/notify_configuration_finished_request", event.path);
        assertArrayEquals(new byte[]{1, 2}, event.data);

        IRpcResponseCallback callback = receivedCallback.get();
        callback.onResponse(true, new byte[]{3, 4});
        RootMessage sent = link.sent.poll(2, TimeUnit.SECONDS);
        assertNotNull(sent);
        assertNotNull(sent.rpcResponse);
        Request response = sent.rpcResponse;
        assertEquals(Integer.valueOf(7 + 31 * (3 + 527)), response.senderRequestId);
        assertEquals("com.google.android.gms", response.packageName);
        assertEquals("sig", response.signatureDigest);
        assertEquals("watch", response.targetNodeId);
        assertEquals(wearable.getLocalNodeId(), response.sourceNodeId);
        assertEquals("/lock_screen/rpc/notify_configuration_finished_request", response.path);
        assertEquals(Integer.valueOf(1), response.deliveryMode);
        assertArrayEquals(new byte[]{3, 4}, response.rawData.toByteArray());

        callback.onResponse(true, new byte[]{5});
        assertNull(link.sent.poll(100, TimeUnit.MILLISECONDS));
    }

    @Test public void incomingRootRpcRequestIsRoutedThroughMessageHandler() throws Exception {
        IntentFilter filter = new IntentFilter("com.google.android.gms.wearable.REQUEST_RECEIVED");
        filter.addDataScheme("wear");
        filter.addDataAuthority("*", null);
        filter.addDataPath("/lock_screen/rpc", PatternMatcher.PATTERN_PREFIX);

        AtomicReference<MessageEventParcelable> received = new AtomicReference<>();
        wearable.addListener(context.getPackageName(), new IWearableListener.Stub() {
            @Override
            public void onRpcRequest(MessageEventParcelable event, IRpcResponseCallback callback) throws android.os.RemoteException {
                received.set(event);
                callback.onResponse(true, new byte[]{7});
            }
            @Override public void onDataChanged(DataHolder data) {}
            @Override public void onMessageReceived(MessageEventParcelable e) {}
            @Override public void onPeerConnected(NodeParcelable n) {}
            @Override public void onPeerDisconnected(NodeParcelable n) {}
            @Override public void onConnectedNodes(List<NodeParcelable> n) {}
            @Override public void onNotificationReceived(AncsNotificationParcelable n) {}
            @Override public void onChannelEvent(ChannelEventParcelable e) {}
            @Override public void onConnectedCapabilityChanged(CapabilityInfoParcelable i) {}
            @Override public void onEntityUpdate(AmsEntityUpdateParcelable u) {}
        }, new IntentFilter[]{filter}, null);

        Link link = new Link();
        MessageHandler handler = new MessageHandler(wearable,
                new ConnectionConfiguration("test", "address", 1, 0, true),
                "Phone", wearable.getLocalNodeId(), 0L);
        handler.onConnected(link);
        handler.onConnect(new Connect.Builder().id("watch").name("Watch").build());
        link.sent.clear();

        handler.onMessage(link, new RootMessage.Builder().rpcResponse(new Request.Builder()
                .requestId(2).generation(4).sourceNodeId("watch").path("/lock_screen/rpc/notify_configuration_finished_request").build()).build());

        assertNotNull(received.get());
        RootMessage sent = link.sent.poll(2, TimeUnit.SECONDS);
        assertNotNull(sent);
        assertNotNull(sent.rpcResponse);
        assertEquals(Integer.valueOf(2 + 31 * (4 + 527)), sent.rpcResponse.senderRequestId);
        assertArrayEquals(new byte[]{7}, sent.rpcResponse.rawData.toByteArray());
    }

    @Test public void failedRpcResponseIsNotWrittenAndUnmatchedPathIsNotDelivered() throws Exception {
        IntentFilter filter = new IntentFilter("com.google.android.gms.wearable.REQUEST_RECEIVED");
        filter.addDataScheme("wear");
        filter.addDataAuthority("*", null);
        filter.addDataPath("/lock_screen/rpc", PatternMatcher.PATTERN_PREFIX);

        AtomicReference<IRpcResponseCallback> receivedCallback = new AtomicReference<>();
        wearable.addListener(context.getPackageName(), new IWearableListener.Stub() {
            @Override
            public void onRpcRequest(MessageEventParcelable event, IRpcResponseCallback callback) {
                receivedCallback.set(callback);
            }
            @Override public void onDataChanged(DataHolder data) {}
            @Override public void onMessageReceived(MessageEventParcelable e) {}
            @Override public void onPeerConnected(NodeParcelable n) {}
            @Override public void onPeerDisconnected(NodeParcelable n) {}
            @Override public void onConnectedNodes(List<NodeParcelable> n) {}
            @Override public void onNotificationReceived(AncsNotificationParcelable n) {}
            @Override public void onChannelEvent(ChannelEventParcelable e) {}
            @Override public void onConnectedCapabilityChanged(CapabilityInfoParcelable i) {}
            @Override public void onEntityUpdate(AmsEntityUpdateParcelable u) {}
        }, new IntentFilter[]{filter}, null);

        Link link = new Link();
        wearable.receiveRpcRequest(link, "watch", new Request.Builder()
                .requestId(1).generation(1).sourceNodeId("watch")
                .path("/other/rpc").build());
        assertNull(receivedCallback.get());

        wearable.receiveRpcRequest(link, "watch", new Request.Builder()
                .requestId(1).generation(1).sourceNodeId("watch").targetNodeId("another-phone")
                .path("/lock_screen/rpc/notify_configuration_finished_request").build());
        assertNull(receivedCallback.get());

        wearable.receiveRpcRequest(link, "watch", new Request.Builder()
                .requestId(1).generation(1).sourceNodeId("watch")
                .path("/lock_screen/rpc/notify_configuration_finished_request").build());
        assertNotNull(receivedCallback.get());
        receivedCallback.get().onResponse(false, null);
        assertNull(link.sent.poll(100, TimeUnit.MILLISECONDS));

        wearable.receiveRpcRequest(link, "watch", new Request.Builder()
                .requestId(2).generation(1).sourceNodeId("watch").targetNodeId(wearable.getLocalNodeId())
                .path("/lock_screen/rpc/notify_configuration_finished_request").build());
        IRpcResponseCallback expired = receivedCallback.get();
        assertNotNull(expired);
        org.robolectric.Shadows.shadowOf(wearable.networkHandler.getLooper()).idleFor(61, TimeUnit.SECONDS);
        expired.onResponse(true, new byte[]{9});
        assertNull(link.sent.poll(100, TimeUnit.MILLISECONDS));
    }

    private static class Link extends WearableConnection {
        final BlockingQueue<RootMessage> sent = new LinkedBlockingQueue<>();

        Link() {
            super(new Listener() {
                @Override public void onConnected(WearableConnection connection) {}
                @Override public void onMessage(WearableConnection connection, RootMessage message) {}
                @Override public void onDisconnected() {}
            });
        }

        @Override public synchronized void writeMessage(RootMessage message) {
            sent.add(message);
        }
        @Override protected void writeMessagePiece(MessagePiece piece) {}
        @Override protected MessagePiece readMessagePiece() throws IOException { throw new EOFException(); }
        @Override public void close() {}
    }
}
