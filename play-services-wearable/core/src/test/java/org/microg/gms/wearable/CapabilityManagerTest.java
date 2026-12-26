/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;
import org.junit.*;
import org.junit.runner.RunWith;
import org.microg.gms.common.Constants;
import org.microg.gms.common.PackageUtils;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.*;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CapabilityManagerTest {
    private WearableImpl wearable;
    private CapabilityManager manager;
    private String app, digest;

    @Before public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        app = context.getPackageName();
        PackageInfo installed = new PackageInfo();
        installed.packageName = app;
        installed.signatures = new Signature[]{new Signature("01020304")};
        Shadows.shadowOf(context.getPackageManager()).installPackage(installed);
        digest = PackageUtils.firstSignatureDigest(context, app);
        wearable = new WearableImpl(context, new NodeDatabaseHelper(context), new ConfigurationDatabaseHelper(context));
        manager = new CapabilityManager(context, wearable, app);
    }

    @After public void tearDown() { wearable.stop(); }

    private long peerSeqId;

    /** Peer capability items arrive owned by GmsCore, with the declaring app only in the path (stock wire format). */
    private void peerCapability(String host, String capability) {
        DataItemRecord record = new DataItemRecord();
        record.dataItem = new DataItemInternal(host, "/capabilities/" + app + "/" + digest + "/" + android.net.Uri.encode(capability));
        record.packageName = Constants.GMS_PACKAGE_NAME;
        record.signatureDigest = Constants.GMS_PACKAGE_SIGNATURE_SHA1;
        record.source = host;
        record.seqId = record.v1SeqId = ++peerSeqId;
        wearable.putDataItem(record);
    }

    /** Capability items as stored for sync: GmsCore-owned, keyed wear://host/capabilities/app/digest/capability. */
    private List<String> announced(String capability) {
        List<String> items = new ArrayList<>();
        try (android.database.Cursor cursor = wearable.getCapabilityItems(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, "/capabilities/" + app + "/" + digest + "/" + android.net.Uri.encode(capability))) {
            while (cursor.moveToNext()) items.add(cursor.getString(cursor.getColumnIndexOrThrow("path")));
        }
        return items;
    }

    private static Set<String> ids(CapabilityInfoParcelable info) {
        Set<String> ids = new HashSet<>();
        for (com.google.android.gms.wearable.Node node : info.getNodes()) ids.add(node.getId());
        return ids;
    }

    @Test public void peerCapabilityStoredUnderGmsOwnerIsFound() {
        peerCapability("watch", "ticwatch_wear_connect");
        peerCapability("old", "ticwatch_wear_connect");
        wearable.onConnectReceived(new Link(), "watch", new Connect.Builder().id("watch").name("TicWatch").build());

        CapabilityInfoParcelable all = manager.getCapability("ticwatch_wear_connect", CapabilityManager.FILTER_ALL);
        assertEquals(new HashSet<>(Arrays.asList("watch", "old")), ids(all));
        CapabilityInfoParcelable reachable = manager.getCapability("ticwatch_wear_connect", CapabilityManager.FILTER_REACHABLE);
        assertEquals(Collections.singleton("watch"), ids(reachable));
        assertEquals("TicWatch", reachable.getNodes().iterator().next().getDisplayName());
        // Companion apps show a directly linked watch as connected only when its node is nearby.
        assertTrue(reachable.getNodes().iterator().next().isNearby());
        assertTrue(wearable.getConnectedNodesParcelableList().get(0).isNearby());
    }

    @Test public void encodedCapabilityNamesRoundTripThroughGetAll() {
        peerCapability("watch", "/account/capability/watch/account_apis");
        peerCapability("watch", "battery_api_v2");
        Map<String, Set<String>> found = new HashMap<>();
        for (CapabilityInfoParcelable info : manager.getAllCapabilities(CapabilityManager.FILTER_ALL)) found.put(info.getName(), ids(info));
        assertEquals(Collections.singleton("watch"), found.get("/account/capability/watch/account_apis"));
        assertEquals(Collections.singleton("watch"), found.get("battery_api_v2"));
        assertEquals(2, found.size());
    }

    @Test public void localCapabilityIsAnnouncedInStockFormatAndRemovable() {
        assertEquals(0, manager.add("phone_provider"));
        assertEquals(Collections.singletonList("wear://" + wearable.getLocalNodeId() + "/capabilities/" + app + "/" + digest
                + "/phone_provider"), announced("phone_provider"));
        // CapabilityClient never returns the local node, even for its own announced capability.
        assertTrue(manager.getCapability("phone_provider", CapabilityManager.FILTER_ALL).getNodes().isEmpty());
        assertEquals(0, manager.remove("phone_provider"));
        assertTrue(announced("phone_provider").isEmpty());
    }

    @Test public void localNodeIsNeverReturnedUnderEitherFilter() {
        peerCapability("watch", "phone_provider");
        wearable.onConnectReceived(new Link(), "watch", new Connect.Builder().id("watch").name("TicWatch").build());
        assertEquals(0, manager.add("phone_provider"));
        assertEquals(0, manager.add("local_only"));

        for (int filter : new int[]{CapabilityManager.FILTER_ALL, CapabilityManager.FILTER_REACHABLE}) {
            assertEquals(Collections.singleton("watch"), ids(manager.getCapability("phone_provider", filter)));
            assertTrue(manager.getCapability("local_only", filter).getNodes().isEmpty());
            Map<String, Set<String>> found = new HashMap<>();
            for (CapabilityInfoParcelable info : manager.getAllCapabilities(filter)) found.put(info.getName(), ids(info));
            assertEquals(Collections.singletonMap("phone_provider", Collections.singleton("watch")), found);
        }
    }

    /** Client libraries register node listeners with a NODE_CHANGED wear:// filter; connect events must match it. */
    @Test public void connectedNodesListenerWithNodeChangedFilterIsNotified() {
        android.content.IntentFilter filter = new android.content.IntentFilter("com.google.android.gms.wearable.NODE_CHANGED");
        filter.addDataScheme("wear");
        filter.addDataAuthority("*", null);
        final List<String> events = new ArrayList<>();
        wearable.addListener(app, new com.google.android.gms.wearable.internal.IWearableListener.Stub() {
            public void onDataChanged(com.google.android.gms.common.data.DataHolder data) {}
            public void onMessageReceived(com.google.android.gms.wearable.internal.MessageEventParcelable event) {}
            public void onPeerConnected(NodeParcelable node) { events.add("connected " + node.getId() + " nearby=" + node.isNearby()); }
            public void onPeerDisconnected(NodeParcelable node) { events.add("disconnected " + node.getId()); }
            public void onConnectedNodes(List<NodeParcelable> nodes) { events.add("nodes " + nodes.size()); }
            public void onNotificationReceived(com.google.android.gms.wearable.internal.AncsNotificationParcelable n) {}
            public void onChannelEvent(com.google.android.gms.wearable.internal.ChannelEventParcelable e) {}
            public void onConnectedCapabilityChanged(CapabilityInfoParcelable info) {}
            public void onEntityUpdate(com.google.android.gms.wearable.internal.AmsEntityUpdateParcelable u) {}
            public void onRpcRequest(com.google.android.gms.wearable.internal.MessageEventParcelable e, com.google.android.gms.wearable.internal.IRpcResponseCallback c) {}
        }, new android.content.IntentFilter[]{filter}, null);

        Link link = new Link();
        wearable.onConnectReceived(link, "watch", new Connect.Builder().id("watch").name("TicWatch").build());
        wearable.onDisconnectReceived(link, new Connect.Builder().id("watch").name("TicWatch").build());

        assertEquals(Arrays.asList("connected watch nearby=true", "nodes 1", "disconnected watch", "nodes 0"), events);
    }

    private static class Link extends WearableConnection {
        Link() { super(null); }
        @Override protected void writeMessagePiece(MessagePiece piece) { }
        @Override protected MessagePiece readMessagePiece() { throw new UnsupportedOperationException(); }
        @Override public void close() { }
    }
}
