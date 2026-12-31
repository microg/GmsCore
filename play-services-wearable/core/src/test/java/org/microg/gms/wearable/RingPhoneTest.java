/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import android.os.ResultReceiver;
import org.junit.*;
import org.junit.runner.RunWith;
import org.microg.gms.common.Constants;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.*;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import okio.ByteString;
import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class RingPhoneTest {
    private Context context;
    private WearableImpl wearable;
    private NodeDatabaseHelper database;
    private Link link;
    private MessageHandler handler;
    private static final String RING = "com.google.android.gms.mdm.ACTION_RING";
    private static final String CANCEL = "com.google.android.gms.mdm.ACTION_CANCEL_RING";
    private static final String SERVICE = "org.microg.gms.findmydevice.AlarmRingService";

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        PackageInfo app = new PackageInfo();
        app.packageName = Constants.GMS_PACKAGE_NAME;
        ServiceInfo service = new ServiceInfo();
        service.name = SERVICE; service.packageName = app.packageName; service.enabled = true;
        app.services = new ServiceInfo[]{service};
        Shadows.shadowOf(context.getPackageManager()).installPackage(app);
        database = new NodeDatabaseHelper(context);
        wearable = new WearableImpl(context, database, new ConfigurationDatabaseHelper(context));
        link = new Link();
        handler = new MessageHandler(wearable, new com.google.android.gms.wearable.ConnectionConfiguration("test", "address", 1, 0, true), "Phone", wearable.getLocalNodeId(), 0);
        handler.onConnected(link);
        handler.onConnect(new Connect.Builder().id("watch").name("Watch").build());
        link.sent.clear();
    }
    @After public void tearDown() throws Exception {
        Thread network = wearable.networkHandler.getLooper().getThread();
        wearable.stop(); network.join(2000); database.close();
    }
    private Request.Builder request(String path) {
        return new Request.Builder().requestId(1).generation(0).packageName(Constants.GMS_PACKAGE_NAME)
                .signatureDigest(Constants.GMS_PACKAGE_SIGNATURE_SHA1).sourceNodeId("watch")
                .targetNodeId(wearable.getLocalNodeId()).path(path);
    }
    private Intent started() { return Shadows.shadowOf((android.app.Application) context).getNextStartedService(); }

    @Test public void announcesCapabilityAndLegacyAcknowledgementSupport() {
        try (android.database.Cursor c = database.getDataItemsByHostAndPath(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, wearable.getLocalNodeId(), "/capabilities/com.google.android.gms/" + Constants.GMS_PACKAGE_SIGNATURE_SHA1 + "/mdm%2Fringable")) {
            assertTrue(c.moveToFirst());
        }
        try (android.database.Cursor c = database.getDataItemsByHostAndPath(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, wearable.getLocalNodeId(), "com.google.android.gms.mdm.RING_CAPABILITY")) {
            assertTrue(c.moveToFirst());
            assertTrue(com.google.android.gms.wearable.DataMap.fromByteArray(DataItemRecord.fromCursor(c).dataItem.data).getBoolean("sendsRingStarted"));
        }
    }
    @Test public void ringStartsOnlyExplicitInternalServiceAndAcknowledgesActualPlayback() throws Exception {
        handler.onRpcRequest(request(RING).build());
        Intent intent = started();
        assertNotNull(intent); assertEquals(SERVICE, intent.getComponent().getClassName());
        assertEquals(Constants.GMS_PACKAGE_NAME, intent.getComponent().getPackageName());
        assertEquals("alarm_ring_start", intent.getAction());
        assertEquals("watch", intent.getStringExtra("wearableNodeId"));
        link.sent.clear();
        wearable.sendMessage(Constants.GMS_PACKAGE_NAME, "watch", "/before-ring", new byte[0]);
        Request previous = link.sent.take().rpcRequest;
        ResultReceiver receiver = intent.getParcelableExtra("wearableResultReceiver");
        receiver.send(Activity.RESULT_OK, Bundle.EMPTY);
        RootMessage response = link.sent.poll(2, TimeUnit.SECONDS);
        assertNotNull(response); assertEquals("com.google.android.gms.mdm.RING_STARTED", response.rpcRequest.path);
        assertEquals("watch", response.rpcRequest.targetNodeId);
        assertEquals(previous.generation, response.rpcRequest.generation);
        assertEquals(Integer.valueOf(previous.requestId + 1), response.rpcRequest.requestId);
    }
    @Test public void failedPlaybackAndDisconnectedReplyDoNotClaimRinging() throws Exception {
        handler.onRpcRequest(request(RING).build());
        Intent intent = started(); link.sent.clear();
        ResultReceiver receiver = intent.getParcelableExtra("wearableResultReceiver");
        receiver.send(Activity.RESULT_CANCELED, Bundle.EMPTY);
        awaitCallbacks();
        assertNull(link.sent.poll());
        wearable.onDisconnectReceived(link, new Connect.Builder().id("watch").build());
        receiver.send(Activity.RESULT_OK, Bundle.EMPTY);
        awaitCallbacks();
        assertNull(link.sent.poll());
    }
    @Test public void cancellationTargetsOwnerAndNeverAcknowledgesStart() {
        handler.onRpcRequest(request(CANCEL).build());
        Intent intent = started(); assertNotNull(intent);
        assertEquals("alarm_ring_stop", intent.getAction()); assertEquals("watch", intent.getStringExtra("wearableNodeId"));
    }
    @Test public void wrongIdentitySpoofedNodeForeignDestinationAndPayloadCannotRing() {
        handler.onRpcRequest(request(RING).packageName("org.example.untrusted").build());
        handler.onRpcRequest(request(RING).signatureDigest("wrong").build());
        handler.onRpcRequest(request(RING).sourceNodeId("other-watch").build());
        handler.onRpcRequest(request(RING).targetNodeId("other-phone").build());
        handler.onRpcRequest(request(RING).rawData(ByteString.of((byte) 1)).build());
        assertNull(started());
        wearable.onDisconnectReceived(link, new Connect.Builder().id("watch").build());
        handler.onRpcRequest(request(RING).build()); assertNull(started());
    }
    @Test public void reservedRequestBeforeHandshakeIsRejected() {
        MessageHandler unconnected = new MessageHandler(wearable,
                new com.google.android.gms.wearable.ConnectionConfiguration("early", "address", 1, 0, true),
                "Phone", wearable.getLocalNodeId(), 0);
        unconnected.onConnected(new Link());
        unconnected.onRpcRequest(request(RING).build());
        assertNull(started());
    }
    @Test public void rpcReplyOnReservedPathCannotStartAlarm() {
        handler.onRpcRequest(request(RING).senderRequestId(7).build());
        assertNull(started());
    }
    @Test public void alternateRequestEnvelopeUsesSameFinderValidation() {
        handler.onMessage(link, new RootMessage.Builder().rpcResponse(request(RING).build()).build());
        Intent intent = started();
        assertNotNull(intent);
        assertEquals("alarm_ring_start", intent.getAction());
        handler.onMessage(link, new RootMessage.Builder().rpcResponse(request(RING).signatureDigest("wrong").build()).build());
        assertNull(started());
    }

    private void awaitCallbacks() throws Exception {
        java.util.concurrent.CountDownLatch complete = new java.util.concurrent.CountDownLatch(1);
        wearable.networkHandler.post(complete::countDown);
        assertTrue(complete.await(2, TimeUnit.SECONDS));
    }

    private static class Link extends WearableConnection {
        final LinkedBlockingQueue<RootMessage> sent = new LinkedBlockingQueue<>();
        Link() { super(new Listener() {
            public void onConnected(WearableConnection c) {} public void onMessage(WearableConnection c, RootMessage m) {} public void onDisconnected() {}
        }); }
        @Override public synchronized void writeMessage(RootMessage m) { sent.add(m); }
        @Override protected void writeMessagePiece(MessagePiece m) {}
        @Override protected MessagePiece readMessagePiece() throws IOException { throw new IOException(); }
        @Override public void close() {}
    }
}
