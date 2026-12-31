/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.app.Notification;
import android.view.KeyEvent;

import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.ConnectionConfiguration;
import com.google.android.gms.wearable.DataMap;

import org.junit.Test;
import org.microg.gms.wearable.databundle.DataBundleUtil;
import org.microg.wearable.ServerMessageListener;
import org.microg.wearable.SocketConnectionThread;
import org.microg.wearable.StreamWearableConnection;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.AckAsset;
import org.microg.wearable.proto.ChannelControlRequest;
import org.microg.wearable.proto.ChannelDataHeader;
import org.microg.wearable.proto.ChannelDataRequest;
import org.microg.wearable.proto.ChannelRequest;
import org.microg.wearable.proto.Connect;
import org.microg.wearable.proto.FetchAsset;
import org.microg.wearable.proto.FilePiece;
import org.microg.wearable.proto.Heartbeat;
import org.microg.wearable.proto.MessagePiece;
import org.microg.wearable.proto.Request;
import org.microg.wearable.proto.RootMessage;
import org.microg.wearable.proto.SetAsset;
import org.microg.wearable.proto.SetDataItem;
import org.microg.wearable.proto.SyncStart;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import okio.ByteString;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class WearableCoreProtocolTest {

    private static class RecordingServerListener extends ServerMessageListener {
        final BlockingQueue<Connect> connects = new LinkedBlockingQueue<Connect>();
        final BlockingQueue<SetDataItem> dataItems = new LinkedBlockingQueue<SetDataItem>();
        final BlockingQueue<Request> rpcRequests = new LinkedBlockingQueue<Request>();
        final BlockingQueue<Request> rpcResponses = new LinkedBlockingQueue<Request>();
        final BlockingQueue<Request> channelRequests = new LinkedBlockingQueue<Request>();

        RecordingServerListener(Connect localConnect) {
            super(localConnect);
        }

        @Override
        public void onConnect(Connect connect) {
            super.onConnect(connect);
            connects.offer(connect);
        }

        @Override
        public void onSetAsset(SetAsset setAsset) {
        }

        @Override
        public void onAckAsset(AckAsset ackAsset) {
        }

        @Override
        public void onFetchAsset(FetchAsset fetchAsset) {
        }

        @Override
        public void onSyncStart(SyncStart syncStart) {
        }

        @Override
        public void onSetDataItem(SetDataItem setDataItem) {
            dataItems.offer(setDataItem);
        }

        @Override
        public void onRpcRequest(Request rpcRequest) {
            rpcRequests.offer(rpcRequest);
        }

        @Override
        public void onRpcResponse(Request rpcResponse) {
            rpcResponses.offer(rpcResponse);
        }

        @Override
        public void onHeartbeat(Heartbeat heartbeat) {
        }

        @Override
        public void onFilePiece(FilePiece filePiece) {
        }

        @Override
        public void onChannelRequest(Request channelRequest) {
            channelRequests.offer(channelRequest);
        }

        @Override
        public void onDisconnected() {
        }
    }

    @Test
    public void testStreamWearableConnectionMultiPieceHandshakeRpcAndChannelFraming() throws Exception {
        PipedOutputStream phoneOut = new PipedOutputStream();
        PipedInputStream watchIn = new PipedInputStream(phoneOut, 256 * 1024);
        PipedOutputStream watchOut = new PipedOutputStream();
        PipedInputStream phoneIn = new PipedInputStream(watchOut, 256 * 1024);

        Connect phoneHello = new Connect.Builder()
                .id("phone-node-aa")
                .name("Pixel 9")
                .peerVersion(2)
                .peerMinimumVersion(1)
                .apiLevel(35)
                .isPhone(true)
                .build();
        Connect watchHello = new Connect.Builder()
                .id("watch-node-bb")
                .name("Pixel Watch 3")
                .peerVersion(2)
                .peerMinimumVersion(1)
                .apiLevel(34)
                .isPhone(false)
                .build();

        RecordingServerListener phoneListener = new RecordingServerListener(phoneHello);
        RecordingServerListener watchListener = new RecordingServerListener(watchHello);

        StreamWearableConnection phoneConn = new StreamWearableConnection(phoneIn, phoneOut, null, phoneListener);
        StreamWearableConnection watchConn = new StreamWearableConnection(watchIn, watchOut, null, watchListener);

        Thread phoneThread = new Thread(phoneConn::run, "TestPhoneStream");
        Thread watchThread = new Thread(watchConn::run, "TestWatchStream");
        phoneThread.start();
        watchThread.start();

        try {
            Connect receivedAtPhone = phoneListener.connects.poll(5, TimeUnit.SECONDS);
            Connect receivedAtWatch = watchListener.connects.poll(5, TimeUnit.SECONDS);
            assertNotNull(receivedAtPhone);
            assertNotNull(receivedAtWatch);
            assertEquals("watch-node-bb", receivedAtPhone.id);
            assertEquals(Boolean.FALSE, receivedAtPhone.isPhone);
            assertEquals("phone-node-aa", receivedAtWatch.id);
            assertEquals(Boolean.TRUE, receivedAtWatch.isPhone);

            // Send a 72 KiB DataItem payload exceeding 16 KiB single-piece threshold (5 pieces)
            byte[] largePayload = new byte[72 * 1024];
            new Random(12345L).nextBytes(largePayload);
            phoneConn.writeMessage(new RootMessage.Builder()
                    .setDataItem(new SetDataItem.Builder()
                            .packageName("com.example.watchapp")
                            .signatureDigest("deadbeef")
                            .uri("wear://phone-node-aa/large/state")
                            .seqId(42L)
                            .deleted(false)
                            .data(ByteString.of(largePayload))
                            .build())
                    .build());

            SetDataItem mirrored = watchListener.dataItems.poll(5, TimeUnit.SECONDS);
            assertNotNull(mirrored);
            assertEquals("wear://phone-node-aa/large/state", mirrored.uri);
            assertArrayEquals(largePayload, mirrored.data.toByteArray());

            // Bidirectional RPC request + response
            phoneConn.writeMessage(new RootMessage.Builder()
                    .rpcRequest(new Request.Builder()
                            .requestId(7)
                            .generation(2)
                            .senderRequestId(16406)
                            .expectsResponse(true)
                            .deliveryMode(1)
                            .packageName("com.example.watchapp")
                            .targetNodeId("watch-node-bb")
                            .sourceNodeId("phone-node-aa")
                            .path("/rpc/ping")
                            .rawData(ByteString.encodeUtf8("hello-watch"))
                            .build())
                    .build());

            Request inboundReq = watchListener.rpcRequests.poll(5, TimeUnit.SECONDS);
            assertNotNull(inboundReq);
            assertEquals(Boolean.TRUE, inboundReq.expectsResponse);
            assertEquals(Integer.valueOf(16406), inboundReq.senderRequestId);
            assertEquals("hello-watch", inboundReq.rawData.utf8());

            watchConn.writeMessage(new RootMessage.Builder()
                    .rpcResponse(new Request.Builder()
                            .requestId(inboundReq.requestId)
                            .generation(inboundReq.generation)
                            .senderRequestId(inboundReq.senderRequestId)
                            .targetNodeId("phone-node-aa")
                            .sourceNodeId("watch-node-bb")
                            .path("/rpc/ping")
                            .rawData(ByteString.encodeUtf8("pong-from-watch"))
                            .build())
                    .build());

            Request inboundResp = phoneListener.rpcResponses.poll(5, TimeUnit.SECONDS);
            assertNotNull(inboundResp);
            assertEquals(Integer.valueOf(16406), inboundResp.senderRequestId);
            assertEquals("pong-from-watch", inboundResp.rawData.utf8());

            // Channel control + data framing
            phoneConn.writeMessage(new RootMessage.Builder()
                    .channelRequest(new Request.Builder()
                            .requestId(1)
                            .packageName("com.example.watchapp")
                            .targetNodeId("watch-node-bb")
                            .sourceNodeId("phone-node-aa")
                            .request(new ChannelRequest.Builder()
                                    .version(0)
                                    .channelControlRequest(new ChannelControlRequest.Builder()
                                            .type(ChannelManager.CONTROL_OPEN)
                                            .channelId(987654321L)
                                            .fromChannelOperator(true)
                                            .packageName("com.example.watchapp")
                                            .path("/audio/stream")
                                            .supportsHalfClose(true)
                                            .build())
                                    .build())
                            .build())
                    .build());

            phoneConn.writeMessage(new RootMessage.Builder()
                    .channelRequest(new Request.Builder()
                            .requestId(2)
                            .packageName("com.example.watchapp")
                            .targetNodeId("watch-node-bb")
                            .sourceNodeId("phone-node-aa")
                            .request(new ChannelRequest.Builder()
                                    .channelDataRequest(new ChannelDataRequest.Builder()
                                            .header(new ChannelDataHeader.Builder()
                                                    .channelId(987654321L)
                                                    .fromChannelOperator(true)
                                                    .requestId(1L)
                                                    .build())
                                            .payload(ByteString.encodeUtf8("opus-frame-1"))
                                            .finalMessage(true)
                                            .build())
                                    .build())
                            .build())
                    .build());

            Request chOpen = watchListener.channelRequests.poll(5, TimeUnit.SECONDS);
            Request chData = watchListener.channelRequests.poll(5, TimeUnit.SECONDS);
            assertNotNull(chOpen);
            assertNotNull(chData);
            assertEquals(Integer.valueOf(ChannelManager.CONTROL_OPEN), chOpen.request.channelControlRequest.type);
            assertEquals("/audio/stream", chOpen.request.channelControlRequest.path);
            assertEquals("opus-frame-1", chData.request.channelDataRequest.payload.utf8());
            assertEquals(Boolean.TRUE, chData.request.channelDataRequest.finalMessage);
        } finally {
            phoneConn.close();
            watchConn.close();
            phoneThread.join(2000);
            watchThread.join(2000);
        }
    }

    @Test
    public void testTamperedMultiPieceDigestIsRejected() throws Exception {
        ByteArrayOutputStream rawFrames = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(rawFrames);

        MessagePiece p1 = new MessagePiece.Builder()
                .data(ByteString.encodeUtf8("part-one-"))
                .digest("invalid_tampered_sha1_digest")
                .thisPiece(1)
                .totalPieces(2)
                .queueId(2)
                .build();
        MessagePiece p2 = new MessagePiece.Builder()
                .data(ByteString.encodeUtf8("part-two"))
                .digest("invalid_tampered_sha1_digest")
                .thisPiece(2)
                .totalPieces(2)
                .queueId(2)
                .build();
        for (MessagePiece piece : new MessagePiece[]{p1, p2}) {
            byte[] encoded = piece.encode();
            dos.writeInt(encoded.length);
            dos.write(encoded);
        }
        dos.flush();

        StreamWearableConnection reader = new StreamWearableConnection(
                new ByteArrayInputStream(rawFrames.toByteArray()),
                new ByteArrayOutputStream(),
                null,
                new WearableConnection.Listener() {
                    @Override
                    public void onConnected(WearableConnection connection) {
                    }

                    @Override
                    public void onMessage(WearableConnection connection, RootMessage message) {
                    }

                    @Override
                    public void onDisconnected() {
                    }
                }
        );
        try {
            reader.readMessage();
            fail("Expected IOException for tampered multi-piece SHA-1 digest");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("SHA-1 digest mismatch"));
        }
    }

    @Test
    public void testLoopbackTcpSocketConnectionThreadHandshake() throws Exception {
        int port;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = probe.getLocalPort();
        }
        RecordingServerListener serverListener = new RecordingServerListener(
                new Connect.Builder().id("tcp-server").name("PhoneEmulator").peerVersion(2).build()
        );
        RecordingServerListener clientListener = new RecordingServerListener(
                new Connect.Builder().id("tcp-client").name("WearEmulator").peerVersion(2).build()
        );
        SocketConnectionThread server = SocketConnectionThread.serverListen(InetAddress.getLoopbackAddress(), port, serverListener);
        SocketConnectionThread client = SocketConnectionThread.clientConnect("127.0.0.1", port, clientListener);
        server.start();
        client.start();
        try {
            Connect clientHello = serverListener.connects.poll(5, TimeUnit.SECONDS);
            Connect serverHello = clientListener.connects.poll(5, TimeUnit.SECONDS);
            assertNotNull(clientHello);
            assertNotNull(serverHello);
            assertEquals("tcp-client", clientHello.id);
            assertEquals("tcp-server", serverHello.id);
        } finally {
            client.close();
            server.close();
            client.join(2000);
            server.join(2000);
        }
    }

    @Test
    public void testNotificationBridgePreservesOriginalActionIndicesAndFiltering() {
        // Reproduces #4079: action[0] has no PendingIntent, action[2] is empty/null, action[1] and action[3] are valid.
        WearNotificationBridgeService.ActionSpec[] raw = new WearNotificationBridgeService.ActionSpec[]{
                new WearNotificationBridgeService.ActionSpec("Broken No-Intent", false, false, false, null, null, null),
                new WearNotificationBridgeService.ActionSpec("Mark as Read", true, false, false, null, null, null),
                null,
                new WearNotificationBridgeService.ActionSpec("Reply", true, true, true, "chat_reply_text", "Type message", new String[]{"Yes", "Thanks"})
        };

        List<WearNotificationBridgeService.IndexedAction> selected = WearNotificationBridgeService.selectMirrorableActions(raw);
        assertEquals(2, selected.size());
        assertEquals(1, selected.get(0).originalIndex);
        assertEquals("Mark as Read", selected.get(0).spec.title);
        assertEquals(3, selected.get(1).originalIndex);
        assertEquals("Reply", selected.get(1).spec.title);

        ArrayList<DataMap> serialized = WearNotificationBridgeService.toActionDataMaps(raw);
        DataMap wrapper = new DataMap();
        wrapper.putDataMapArrayList("actions", serialized);
        DataBundleUtil.AssetAnnotatedDataBundle bundle = DataBundleUtil.createDataBundle(wrapper);
        ArrayList<DataMap> roundTripped = DataBundleUtil.readDataMap(bundle.getData(), bundle.getAssets()).getDataMapArrayList("actions");
        assertNotNull(roundTripped);
        assertEquals(2, roundTripped.size());
        assertEquals(1, roundTripped.get(0).getInt(WearNotificationBridgeService.KEY_ACTION_INDEX));
        assertEquals(3, roundTripped.get(1).getInt(WearNotificationBridgeService.KEY_ACTION_INDEX));
        assertTrue(roundTripped.get(1).getBoolean(WearNotificationBridgeService.KEY_HAS_REMOTE_INPUT));
        assertEquals("chat_reply_text", roundTripped.get(1).getString(WearNotificationBridgeService.KEY_REMOTE_INPUT_KEY));
        assertArrayEquals(new String[]{"Yes", "Thanks"}, roundTripped.get(1).getStringArray(WearNotificationBridgeService.KEY_REMOTE_INPUT_CHOICES));

        // Notification filtering rules
        assertTrue(WearNotificationBridgeService.shouldMirrorNotification("com.google.android.gms", "org.thoughtcrime.securesms", 0, false));
        assertFalse(WearNotificationBridgeService.shouldMirrorNotification("com.google.android.gms", "com.google.android.gms", 0, false));
        assertFalse(WearNotificationBridgeService.shouldMirrorNotification("com.google.android.gms", "com.android.systemui", 0, false));
        assertFalse(WearNotificationBridgeService.shouldMirrorNotification("com.google.android.gms", "com.spotify.music", Notification.FLAG_ONGOING_EVENT, true));
        assertFalse(WearNotificationBridgeService.shouldMirrorNotification("com.google.android.gms", "com.whatsapp", 0x00000200, false)); // FLAG_GROUP_SUMMARY
        assertFalse(WearNotificationBridgeService.shouldMirrorNotification("com.google.android.gms", "com.whatsapp", 0x00000100, false)); // FLAG_LOCAL_ONLY
    }

    @Test
    public void testMediaBridgeCommandNormalizationAndBluetoothConfigGuards() {
        assertEquals(WearMediaBridgeController.CMD_PLAY, WearMediaBridgeController.normalizeCommand("PLAY"));
        assertEquals(WearMediaBridgeController.CMD_PAUSE, WearMediaBridgeController.normalizeCommand(" pause "));
        assertEquals(WearMediaBridgeController.CMD_PLAY_PAUSE, WearMediaBridgeController.normalizeCommand("toggle"));
        assertEquals(WearMediaBridgeController.CMD_NEXT, WearMediaBridgeController.normalizeCommand("skip_next"));
        assertEquals(WearMediaBridgeController.CMD_PREVIOUS, WearMediaBridgeController.normalizeCommand("prev"));
        assertEquals(WearMediaBridgeController.CMD_VOLUME_UP, WearMediaBridgeController.normalizeCommand("vol_up"));
        assertEquals(WearMediaBridgeController.CMD_VOLUME_DOWN, WearMediaBridgeController.normalizeCommand("volume_down"));
        assertEquals(WearMediaBridgeController.CMD_SET_VOLUME, WearMediaBridgeController.normalizeCommand("set_volume"));
        assertNull(WearMediaBridgeController.normalizeCommand("reboot"));

        assertEquals(KeyEvent.KEYCODE_MEDIA_PLAY, WearMediaBridgeController.mediaKeyCodeForCommand(WearMediaBridgeController.CMD_PLAY));
        assertEquals(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, WearMediaBridgeController.mediaKeyCodeForCommand(WearMediaBridgeController.CMD_PLAY_PAUSE));
        assertEquals(KeyEvent.KEYCODE_MEDIA_NEXT, WearMediaBridgeController.mediaKeyCodeForCommand(WearMediaBridgeController.CMD_NEXT));
        assertEquals(KeyEvent.KEYCODE_MEDIA_PREVIOUS, WearMediaBridgeController.mediaKeyCodeForCommand(WearMediaBridgeController.CMD_PREVIOUS));

        // Verify Clockwork RFCOMM Service UUID & config eligibility
        assertEquals("5e8945b0-9525-11e3-a5e2-0800200c9a66", BluetoothConnectionManager.WEARABLE_BT_RFCOMM_UUID.toString());
        ConnectionConfiguration validWear3 = new ConnectionConfiguration(
                "Pixel Watch 3", "AA:BB:CC:11:22:33",
                ConnectionConfiguration.TYPE_WEAR_OS_3_BTC,
                ConnectionConfiguration.ROLE_CLIENT,
                true
        );
        ConnectionConfiguration validBtc = new ConnectionConfiguration(
                "Galaxy Watch", "00:1A:7D:DA:71:13",
                ConnectionConfiguration.TYPE_BLUETOOTH_CLASSIC,
                ConnectionConfiguration.ROLE_CLIENT,
                true
        );
        ConnectionConfiguration tcpServer = new ConnectionConfiguration(
                "server", "127.0.0.1:5601",
                ConnectionConfiguration.TYPE_NETWORK,
                ConnectionConfiguration.ROLE_SERVER,
                true
        );
        ConnectionConfiguration disabledBtc = new ConnectionConfiguration(
                "Disabled Watch", "AA:BB:CC:11:22:33",
                ConnectionConfiguration.TYPE_BLUETOOTH_CLASSIC,
                ConnectionConfiguration.ROLE_CLIENT,
                false
        );
        assertTrue(BluetoothConnectionManager.isEligibleBluetoothClientConfig(validWear3));
        assertTrue(BluetoothConnectionManager.isEligibleBluetoothClientConfig(validBtc));
        assertFalse(BluetoothConnectionManager.isEligibleBluetoothClientConfig(tcpServer));
        assertFalse(BluetoothConnectionManager.isEligibleBluetoothClientConfig(disabledBtc));

        // Path traversal & SQL LIKE escaping safety
        String sanitized = WearableImpl.sanitizePieceFileName("../../etc/passwd");
        assertFalse(sanitized.contains("/"));
        assertFalse(sanitized.contains(".."));
        assertEquals("a\\%b\\_c\\\\d", NodeDatabaseHelper.escapeSqlLike("a%b_c\\d"));
        assertEquals(Asset.createFromBytes(new byte[]{9, 8, 7}).getDigest(), WearableImpl.calculateDigest(new byte[]{9, 8, 7}));
    }
}
