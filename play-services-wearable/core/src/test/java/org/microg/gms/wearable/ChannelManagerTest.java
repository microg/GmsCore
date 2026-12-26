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
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import com.google.android.gms.wearable.internal.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.microg.gms.common.PackageUtils;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.*;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.Shadows;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Implementation;
import org.robolectric.shadows.ShadowParcelFileDescriptor;
import okio.ByteString;
import java.io.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = ChannelManagerTest.PipeDescriptors.class)
public class ChannelManagerTest {
    private WearableImpl wearable;
    private ChannelManager manager;
    private Link link;
    private String owner, digest, node;
    private long channelId;

    @Before public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        owner = context.getPackageName();
        PackageInfo installed = new PackageInfo();
        installed.packageName = owner;
        installed.signatures = new Signature[]{new Signature("01020304")};
        Shadows.shadowOf(context.getPackageManager()).installPackage(installed);
        digest = PackageUtils.firstSignatureDigest(context, owner);
        wearable = new WearableImpl(context, new NodeDatabaseHelper(context), new ConfigurationDatabaseHelper(context));
        node = wearable.getLocalNodeId();
        link = new Link();
        wearable.onConnectReceived(link, "test", new Connect.Builder().id("peer").name("Watch").build());
        manager = new ChannelManager(wearable, new Handler(Looper.getMainLooper()));
    }

    @After public void tearDown() { manager.stop(); wearable.stop(); }

    private ChannelParcelable open() throws Exception {
        final OpenChannelResponse[] result = {null};
        manager.open(owner, "peer", "/setup/channel", new BaseWearableCallbacks() {
            @Override public void onOpenChannelResponse(OpenChannelResponse response) { result[0] = response; }
        });
        ChannelControlRequest control = link.sent.poll(1, TimeUnit.SECONDS).channelRequest.request.channelControlRequest;
        channelId = control.channelId;
        assertNull(result[0]);
        manager.receive(link, "peer", request(new ChannelRequest.Builder().channelControlRequest(new ChannelControlRequest.Builder()
                .type(2).channelId(control.channelId).fromChannelOperator(false).build()).build()));
        assertEquals(0, result[0].statusCode);
        return result[0].channel;
    }

    private Request request(ChannelRequest packet) {
        return new Request.Builder().packageName(owner).signatureDigest(digest).targetNodeId(node).sourceNodeId("peer").request(packet).build();
    }

    @Test public void connectionConfigurationPersistsRemoteNodeAcrossRefreshAndReconnect() {
        ConfigurationDatabaseHelper database = new ConfigurationDatabaseHelper(RuntimeEnvironment.getApplication());
        wearable.createConnection(new com.google.android.gms.wearable.ConnectionConfiguration("watch", "00:11:22:33:44:55", 5, 1, false, node));
        wearable.onConnectReceived(link, "watch", new Connect.Builder().id("peer").name("Watch").build());
        assertEquals("peer", wearable.getConfigurations()[0].nodeId);
        assertEquals("peer", database.getConfiguration("watch").nodeId);
        wearable.disableConnection("watch");
        assertEquals("peer", wearable.getConfigurations()[0].nodeId);
        wearable.onConnectReceived(link, "watch", new Connect.Builder().id("replacement-peer").name("Watch").build());
        assertEquals("replacement-peer", database.getConfiguration("watch").nodeId);
        database.close();
    }

    @Test public void undiscoveredConnectionDoesNotAdvertisePhoneAsWatch() {
        wearable.createConnection(new com.google.android.gms.wearable.ConnectionConfiguration("watch", "00:11:22:33:44:55", 5, 1, false));
        assertNull(wearable.getConfigurations()[0].nodeId);
    }

    @Test public void outputPipeDeliversBytesAndCompletesOnPeerAck() throws Exception {
        ChannelParcelable channel = open();
        ParcelFileDescriptor fd = manager.output(owner, channel.token, null);
        try (OutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(fd)) {
            output.write(new byte[]{1,2,3});
            ChannelDataRequest data = link.sent.poll(2, TimeUnit.SECONDS).channelRequest.request.channelDataRequest;
            assertArrayEquals(new byte[]{1,2,3}, data.payload.toByteArray());
            manager.receive(link, "peer", request(new ChannelRequest.Builder().channelDataAckRequest(new ChannelDataAckRequest(
                    new ChannelDataHeader(data.header.channelId, false, data.header.requestId), false)).build()));
        }
        assertEquals(0, manager.close(owner, channel.token, 0));
    }

    @Test public void inputPipeDeliversRemoteDataAndFinalEof() throws Exception {
        ChannelParcelable channel = open();
        PipeDescriptors.closed = new CountDownLatch(1);
        ParcelFileDescriptor fd = manager.input(owner, channel.token, null);
        manager.receive(link, "peer", request(new ChannelRequest.Builder().channelDataRequest(new ChannelDataRequest(
                new ChannelDataHeader(channelId, false, 0L), ByteString.decodeHex("616263"), true)).build()));
        // Robolectric uses a regular file for createPipe(), so await the writer
        // closing it before reading; real Android pipe reads block instead.
        assertTrue(PipeDescriptors.closed.await(2, TimeUnit.SECONDS));
        try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            byte[] bytes = new byte[3];
            new DataInputStream(input).readFully(bytes);
            assertArrayEquals(new byte[]{'a','b','c'}, bytes);
            assertEquals(-1, input.read());
        }
        manager.close(owner, channel.token, 0);
    }

    @Test public void channelIdNeverUsesSignedHighBitRejectedByStock() throws Exception {
        manager.stop();
        manager = new ChannelManager(wearable, new Handler(Looper.getMainLooper()), new java.security.SecureRandom() {
            @Override public long nextLong() { return Long.MIN_VALUE | 123L; }
        });
        ChannelParcelable channel = open();
        assertEquals(123L, channelId);
        assertEquals(0, manager.close(owner, channel.token, 0));
    }
    @Test public void rejectsCrossPackageTokenAccess() throws Exception {
        ChannelParcelable channel = open();
        assertEquals(13, manager.close("different.package", channel.token, 0));
        assertThrows(IOException.class, () -> manager.input("different.package", channel.token, null));
        assertEquals(0, manager.close(owner, channel.token, 0));
    }

    @Test public void peerInputClosureDuringSendEndsOnlyTheOutput() throws Exception {
        ChannelParcelable channel = open();
        File file = File.createTempFile("channel", ".bin");
        try (OutputStream output = new FileOutputStream(file)) { output.write(new byte[64001]); }
        java.util.Set<Thread> before = Thread.getAllStackTraces().keySet();
        manager.sendFile(owner, channel.token, ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, -1);
        Thread worker = started(before, "WearChannelOutput");
        ChannelDataRequest data = link.sent.poll(2, TimeUnit.SECONDS).channelRequest.request.channelDataRequest;
        assertEquals(64000, data.payload.size());
        // The peer closes its input before the second chunk.
        manager.receive(link, "peer", request(new ChannelRequest.Builder().channelDataAckRequest(new ChannelDataAckRequest(
                new ChannelDataHeader(channelId, false, data.header.requestId), true)).build()));
        worker.join(2000);
        assertFalse(worker.isAlive());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(link.sent.poll());
        PipeDescriptors.closed = new CountDownLatch(1);
        ParcelFileDescriptor fd = manager.input(owner, channel.token, null);
        manager.receive(link, "peer", request(new ChannelRequest.Builder().channelDataRequest(new ChannelDataRequest(
                new ChannelDataHeader(channelId, false, 0L), ByteString.decodeHex("616263"), true)).build()));
        assertTrue(PipeDescriptors.closed.await(2, TimeUnit.SECONDS));
        try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            byte[] bytes = new byte[3];
            new DataInputStream(input).readFully(bytes);
            assertArrayEquals(new byte[]{'a','b','c'}, bytes);
        }
        assertEquals(0, manager.close(owner, channel.token, 0));
    }

    @Test public void receiveFileReportsNormalInputClosureAfterFileIsComplete() throws Exception {
        java.util.List<ChannelEventParcelable> events = listen();
        ChannelParcelable channel = open();
        File file = File.createTempFile("channel", ".bin");
        receiveFile(channel, ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_TRUNCATE));
        try (InputStream input = new FileInputStream(file)) {
            byte[] bytes = new byte[4];
            assertEquals(3, input.read(bytes));
            assertArrayEquals(new byte[]{'a','b','c'}, java.util.Arrays.copyOf(bytes, 3));
        }
        assertEquals(java.util.Collections.singletonList(0), inputClosedReasons(events));
    }

    @Test public void receiveFileWriteFailureIsReportedAsError() throws Exception {
        java.util.List<ChannelEventParcelable> events = listen();
        ChannelParcelable channel = open();
        // Writes to a read-only descriptor fail after the session has consumed the final packet.
        receiveFile(channel, ParcelFileDescriptor.open(File.createTempFile("channel", ".bin"), ParcelFileDescriptor.MODE_READ_ONLY));
        assertEquals(java.util.Collections.singletonList(1), inputClosedReasons(events));
    }

    @Test public void receiveFileWriteFailureLeavesPacketUnacknowledged() throws Exception {
        ChannelParcelable channel = open();
        receiveFile(channel, ParcelFileDescriptor.open(File.createTempFile("channel", ".bin"), ParcelFileDescriptor.MODE_READ_ONLY));
        for (RootMessage message : link.sent) assertNull(message.channelRequest.request.channelDataAckRequest);
    }

    private void receiveFile(ChannelParcelable channel, ParcelFileDescriptor fd) throws Exception {
        java.util.Set<Thread> before = Thread.getAllStackTraces().keySet();
        manager.receiveFile(owner, channel.token, fd);
        Thread worker = started(before, "WearChannelReceiveFile");
        manager.receive(link, "peer", request(new ChannelRequest.Builder().channelDataRequest(new ChannelDataRequest(
                new ChannelDataHeader(channelId, false, 0L), ByteString.decodeHex("616263"), true)).build()));
        worker.join(2000);
        assertFalse(worker.isAlive());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private java.util.List<ChannelEventParcelable> listen() {
        java.util.List<ChannelEventParcelable> events = new CopyOnWriteArrayList<>();
        wearable.addListener(owner, new IWearableListener.Stub() {
            public void onMessageReceived(MessageEventParcelable e) {}
            public void onDataChanged(com.google.android.gms.common.data.DataHolder d) {}
            public void onPeerConnected(NodeParcelable n) {}
            public void onPeerDisconnected(NodeParcelable n) {}
            public void onConnectedNodes(java.util.List<NodeParcelable> n) {}
            public void onNotificationReceived(AncsNotificationParcelable n) {}
            public void onChannelEvent(ChannelEventParcelable e) { events.add(e); }
            public void onConnectedCapabilityChanged(CapabilityInfoParcelable i) {}
            public void onEntityUpdate(AmsEntityUpdateParcelable u) {}
            public void onRpcRequest(MessageEventParcelable e, IRpcResponseCallback c) {}
        }, null, null);
        return events;
    }

    private static java.util.List<Integer> inputClosedReasons(java.util.List<ChannelEventParcelable> events) {
        java.util.List<Integer> reasons = new java.util.ArrayList<>();
        for (ChannelEventParcelable event : events) if (event.eventType == 3) reasons.add(event.closeReason);
        return reasons;
    }

    private static Thread started(java.util.Set<Thread> before, String name) {
        for (Thread thread : Thread.getAllStackTraces().keySet()) if (name.equals(thread.getName()) && !before.contains(thread)) return thread;
        throw new AssertionError("No " + name + " thread");
    }

    @Test public void streamResponseSurvivesParcelRoundTrip() throws Exception {
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        Parcel parcel = Parcel.obtain();
        try {
            new GetChannelInputStreamResponse(0, pipe[0]).writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            GetChannelInputStreamResponse restored = GetChannelInputStreamResponse.CREATOR.createFromParcel(parcel);
            assertEquals(0, restored.statusCode);
            assertNotNull(restored.fileDescriptor);
            restored.fileDescriptor.close();
        } finally { parcel.recycle(); pipe[0].close(); pipe[1].close(); }
    }

    private static class Link extends WearableConnection {
        final BlockingQueue<RootMessage> sent = new LinkedBlockingQueue<>();
        Link() { super(new Listener() {
            public void onConnected(WearableConnection connection) {}
            public void onMessage(WearableConnection connection, RootMessage message) {}
            public void onDisconnected() {}
        }); }
        @Override public synchronized void writeMessage(RootMessage message) { sent.add(message); }
        @Override protected void writeMessagePiece(MessagePiece piece) {}
        @Override protected MessagePiece readMessagePiece() throws IOException { throw new EOFException(); }
        @Override public void close() {}
    }
    @Implements(ParcelFileDescriptor.class)
    public static class PipeDescriptors extends ShadowParcelFileDescriptor {
        static volatile CountDownLatch closed = new CountDownLatch(0);
        @Implementation protected void close() throws IOException {
            super.close();
            closed.countDown();
        }
    }
}
