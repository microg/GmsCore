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
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.ConnectionConfiguration;
import com.google.android.gms.wearable.internal.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.microg.gms.common.PackageUtils;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.*;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import java.io.EOFException;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Predicate;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class WearableImplTest {
    private Context context;
    private WearableImpl wearable;
    private String owner, digest;
    private final List<String> disconnected = new CopyOnWriteArrayList<>();

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        owner = context.getPackageName();
        PackageInfo installed = new PackageInfo();
        installed.packageName = owner;
        installed.signatures = new Signature[]{new Signature("01020304")};
        Shadows.shadowOf(context.getPackageManager()).installPackage(installed);
        digest = PackageUtils.firstSignatureDigest(context, owner);
        wearable = new WearableImpl(context, new NodeDatabaseHelper(context), new ConfigurationDatabaseHelper(context));
        wearable.addListener(owner, new IWearableListener.Stub() {
            public void onMessageReceived(MessageEventParcelable e) {}
            public void onDataChanged(DataHolder d) {}
            public void onPeerConnected(NodeParcelable n) {}
            public void onPeerDisconnected(NodeParcelable n) { disconnected.add(n.getId()); }
            public void onConnectedNodes(List<NodeParcelable> n) {}
            public void onNotificationReceived(AncsNotificationParcelable n) {}
            public void onChannelEvent(ChannelEventParcelable e) {}
            public void onConnectedCapabilityChanged(CapabilityInfoParcelable i) {}
            public void onEntityUpdate(AmsEntityUpdateParcelable u) {}
            public void onRpcRequest(MessageEventParcelable e, IRpcResponseCallback c) {}
        }, null, null);
    }

    @After public void tearDown() { wearable.stop(); }

    @Test public void syncAndGetPreserveAssetsAndFollowingCapabilityItems() throws Exception {
        DataItemInternal item = new DataItemInternal(wearable.getLocalNodeId(), "/asset-item");
        for (String name : new String[]{"first", "second"}) {
            item.addAsset(name, Asset.createFromRef(name));
            try (java.io.FileOutputStream file = new java.io.FileOutputStream(wearable.createAssetFile(name))) {
                file.write(new byte[]{1, 2});
            }
        }
        wearable.putDataItem(owner, digest, wearable.getLocalNodeId(), item);
        new CapabilityManager(context, wearable, owner).add("handle_remote_intent");
        DataItemRecord stored = wearable.getDataItemByUri(item.uri, owner);
        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("first", "second")), stored.dataItem.getAssets().keySet());
        Link peer = new Link();
        wearable.onConnectReceived(peer, "test", connect("peer"));
        wearable.syncToPeer("peer", wearable.getLocalNodeId(), 0);
        java.util.List<SetDataItem> items = new java.util.ArrayList<>();
        for (RootMessage message : peer.sent) if (message.setDataItem != null) items.add(message.setDataItem);
        assertEquals(2, items.size());
        assertEquals("/asset-item", android.net.Uri.parse(items.get(0).uri).getPath());
        assertEquals(2, items.get(0).assets.size());
        assertTrue(items.get(1).uri.endsWith("/handle_remote_intent"));
        assertTrue(items.get(1).assets.isEmpty());
    }

    @Test public void learnedNodeIdNeitherReenablesNorRecreatesConfiguration() {
        ConfigurationDatabaseHelper database = new ConfigurationDatabaseHelper(context);
        wearable.createConnection(new ConnectionConfiguration("watch", "00:11:22:33:44:55", 5, 1, true));
        assertTrue(wearable.getConfigurations()[0].enabled);
        // Both writes land after WearableImpl cached its configuration copy.
        database.setEnabledState("watch", false);
        wearable.onConnectReceived(new Link(), "watch", connect("peer"));
        ConnectionConfiguration stored = database.getConfiguration("watch");
        assertFalse(stored.enabled);
        assertEquals("peer", stored.nodeId);
        database.deleteConfiguration("watch");
        wearable.onConnectReceived(new Link(), "watch", connect("other-peer"));
        assertNull(database.getConfiguration("watch"));
        database.close();
    }

    @Test public void writeFailureOnReplacedConnectionKeepsReplacementActive() throws Exception {
        Link old = new Link();
        old.fails = message -> message.rpcRequest != null;
        wearable.onConnectReceived(old, "test", connect("peer"));
        Thread sender = new Thread(() -> wearable.sendMessage(owner, "peer", "/path", new byte[]{1}));
        sender.start();
        assertTrue(old.writing.await(2, TimeUnit.SECONDS));
        Link current = new Link();
        wearable.onConnectReceived(current, "test", connect("peer"));
        old.release.countDown();
        sender.join(2000);
        assertFalse(sender.isAlive());
        drain();
        assertTrue(old.closed);
        assertFalse(current.closed);
        assertTrue(wearable.isConnected("peer"));
        assertTrue(disconnected.isEmpty());
    }

    @Test public void invalidFrameOnReplacedConnectionClosesOnlyThatConnection() throws Exception {
        Link old = new Link();
        MessageHandler oldMessages = connect(old, "peer");
        Link current = new Link();
        connect(current, "peer");
        oldMessages.onMessage(old, new RootMessage.Builder().channelRequest(new Request.Builder()
                .targetNodeId("another-node").request(new ChannelRequest.Builder().build()).build()).build());
        drain();
        assertTrue(old.closed);
        assertFalse(current.closed);
        assertTrue(wearable.isConnected("peer"));
        assertTrue(disconnected.isEmpty());
    }

    @Test public void incomingChannelOpenDoesNotDeadlockWithFailedAssetFetch() throws Exception {
        DataItemInternal item = new DataItemInternal(wearable.getLocalNodeId(), "/item");
        item.addAsset("asset", Asset.createFromRef("missing-asset"));
        wearable.putDataItem(owner, digest, wearable.getLocalNodeId(), item);
        Link link = new Link();
        link.fails = message -> message.fetchAsset != null;
        MessageHandler messages = handler();
        messages.onConnected(link);
        // Holds the WearableImpl monitor until the asset fetch write fails.
        Thread connecting = new Thread(() -> messages.onConnect(connect("peer")));
        connecting.setDaemon(true);
        connecting.start();
        assertTrue(link.writing.await(2, TimeUnit.SECONDS));
        messages.onMessage(link, channel(new ChannelControlRequest.Builder().type(1).channelId(5L).fromChannelOperator(true)
                .packageName(owner).signatureDigest(digest).path("/incoming").build()));
        Thread network = wearable.networkHandler.getLooper().getThread();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (network.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) Thread.sleep(5);
        assertEquals(Thread.State.BLOCKED, network.getState());
        link.release.countDown();
        connecting.join(5000);
        assertFalse("Connection cleanup deadlocked with channel dispatch", connecting.isAlive());
        drain();
        assertFalse(wearable.isConnected("peer"));
    }

    @Test public void channelsStayBoundToTheirConnection() throws Exception {
        Link old = new Link();
        MessageHandler oldMessages = connect(old, "peer");
        ChannelParcelable stale = open(old, oldMessages).channel;
        Link current = new Link();
        MessageHandler currentMessages = connect(current, "peer");
        drain();
        // Replacing the link closes its channels instead of moving them to the new link.
        assertEquals(13, wearable.closeChannel(owner, stale.token, 0));
        assertNull(nextChannel(current, 0));
        Opened live = open(current, currentMessages);
        // A frame from the replaced link cannot reach a channel of the replacement.
        oldMessages.onMessage(old, channel(new ChannelControlRequest.Builder().type(3).channelId(live.id).fromChannelOperator(false).build()));
        drain();
        assertEquals(0, wearable.closeChannel(owner, live.channel.token, 0));
        assertNotNull(nextChannel(current, 2000).channelControlRequest);
    }

    @Test public void delayedDisconnectCleanupLeavesReplacementChannelOpen() throws Exception {
        Link old = new Link();
        connect(old, "peer");
        drain();
        Handler live = wearable.networkHandler;
        try {
            // Queue cleanup work on a paused looper so the replacement opens a channel before it runs.
            wearable.networkHandler = new Handler(Looper.getMainLooper());
            wearable.onDisconnectReceived(old, connect("peer"));
            Link current = new Link();
            MessageHandler currentMessages = connect(current, "peer");
            BlockingQueue<OpenChannelResponse> responses = new LinkedBlockingQueue<>();
            wearable.openChannel(owner, "peer", "/channel", new BaseWearableCallbacks() {
                @Override public void onOpenChannelResponse(OpenChannelResponse response) { responses.add(response); }
            });
            ChannelControlRequest open = nextChannel(current, 2000).channelControlRequest;
            currentMessages.onMessage(current, channel(new ChannelControlRequest.Builder().type(2).channelId(open.channelId).fromChannelOperator(false).build()));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(0, responses.poll(2, TimeUnit.SECONDS).statusCode);
        } finally {
            wearable.networkHandler = live;
        }
    }

    private static Connect connect(String id) { return new Connect.Builder().id(id).name("Watch").build(); }

    private MessageHandler handler() {
        return new MessageHandler(wearable, new ConnectionConfiguration("test", "address", 1, 0, true), "Phone", wearable.getLocalNodeId(), 0L);
    }

    private MessageHandler connect(Link link, String peer) {
        MessageHandler messages = handler();
        messages.onConnected(link);
        messages.onConnect(connect(peer));
        return messages;
    }

    private RootMessage channel(ChannelControlRequest control) {
        return new RootMessage.Builder().channelRequest(new Request.Builder().packageName(owner).signatureDigest(digest)
                .targetNodeId(wearable.getLocalNodeId()).sourceNodeId("peer")
                .request(new ChannelRequest.Builder().channelControlRequest(control).build()).build()).build();
    }

    private Opened open(Link link, MessageHandler messages) throws Exception {
        BlockingQueue<OpenChannelResponse> responses = new LinkedBlockingQueue<>();
        wearable.openChannel(owner, "peer", "/channel", new BaseWearableCallbacks() {
            @Override public void onOpenChannelResponse(OpenChannelResponse response) { responses.add(response); }
        });
        long id = nextChannel(link, 2000).channelControlRequest.channelId;
        messages.onMessage(link, channel(new ChannelControlRequest.Builder().type(2).channelId(id).fromChannelOperator(false).build()));
        OpenChannelResponse response = responses.poll(2, TimeUnit.SECONDS);
        assertEquals(0, response.statusCode);
        return new Opened(response.channel, id);
    }

    private static ChannelRequest nextChannel(Link link, long millis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + millis;
        while (true) {
            RootMessage message = link.sent.poll(Math.max(0, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
            if (message == null) return null;
            if (message.channelRequest != null) return message.channelRequest.request;
        }
    }

    private void drain() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        wearable.networkHandler.post(done::countDown);
        assertTrue(done.await(2, TimeUnit.SECONDS));
    }

    private static final class Opened {
        final ChannelParcelable channel;
        final long id;
        Opened(ChannelParcelable channel, long id) { this.channel = channel; this.id = id; }
    }

    private static class Link extends WearableConnection {
        final BlockingQueue<RootMessage> sent = new LinkedBlockingQueue<>();
        final CountDownLatch writing = new CountDownLatch(1), release = new CountDownLatch(1);
        volatile Predicate<RootMessage> fails = message -> false;
        volatile boolean closed;
        Link() { super(new Listener() {
            public void onConnected(WearableConnection connection) {}
            public void onMessage(WearableConnection connection, RootMessage message) {}
            public void onDisconnected() {}
        }); }
        // Unsynchronized: a write blocked below must not hold this link's monitor.
        @Override public void writeMessage(RootMessage message) throws IOException {
            if (fails.test(message)) {
                writing.countDown();
                try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                throw new IOException("Closed link");
            }
            sent.add(message);
        }
        @Override protected void writeMessagePiece(MessagePiece piece) {}
        @Override protected MessagePiece readMessagePiece() throws IOException { throw new EOFException(); }
        @Override public void close() { closed = true; }
    }
}
