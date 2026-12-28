/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable;

import android.content.Context;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.internal.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.microg.gms.common.Constants;
import org.microg.gms.common.PackageUtils;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CapabilityEventsTest {
    private WearableImpl wearable;
    private String app, digest;
    private final List<Integer> sizes = new ArrayList<>();
    private long sequence;

    @Before public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        app = context.getPackageName();
        PackageInfo installed = new PackageInfo();
        installed.packageName = app;
        installed.signatures = new Signature[]{new Signature("01020304")};
        Shadows.shadowOf(context.getPackageManager()).installPackage(installed);
        digest = PackageUtils.firstSignatureDigest(context, app);
        wearable = new WearableImpl(context, new NodeDatabaseHelper(context), new ConfigurationDatabaseHelper(context));
        IntentFilter filter = new IntentFilter("com.google.android.gms.wearable.CAPABILITY_CHANGED");
        filter.addDataScheme("wear");
        filter.addDataAuthority("*", null);
        filter.addDataPath("/phone_api", android.os.PatternMatcher.PATTERN_LITERAL);
        wearable.addListener(app, new IWearableListener.Stub() {
            public void onConnectedCapabilityChanged(CapabilityInfoParcelable info) { sizes.add(info.getNodes().size()); }
            public void onDataChanged(DataHolder d) {}
            public void onMessageReceived(MessageEventParcelable e) {}
            public void onPeerConnected(NodeParcelable n) {}
            public void onPeerDisconnected(NodeParcelable n) {}
            public void onConnectedNodes(List<NodeParcelable> n) {}
            public void onNotificationReceived(AncsNotificationParcelable n) {}
            public void onChannelEvent(ChannelEventParcelable e) {}
            public void onEntityUpdate(AmsEntityUpdateParcelable e) {}
            public void onRpcRequest(MessageEventParcelable e, IRpcResponseCallback c) {}
        }, new IntentFilter[]{filter}, null);
    }
    @After public void tearDown() { wearable.stop(); }

    private void announce(String owner, String signature, boolean deleted) {
        DataItemRecord record = new DataItemRecord();
        record.packageName = Constants.GMS_PACKAGE_NAME;
        record.signatureDigest = Constants.GMS_PACKAGE_SIGNATURE_SHA1;
        record.source = "watch";
        record.seqId = record.v1SeqId = ++sequence;
        record.deleted = deleted;
        record.dataItem = new DataItemInternal("watch", "/capabilities/" + owner + "/" + signature + "/phone_api");
        wearable.putDataItem(record);
    }

    @Test public void arrivalRemovalAndReachabilityNotifyOnlyOwningApp() {
        wearable.onPeerConnected(new NodeParcelable("watch", "Watch", 0, true));
        announce(app, digest, false);
        assertEquals(Collections.singletonList(1), sizes);
        announce("another.app", digest, false);
        announce(app, "wrong-signature", false);
        assertEquals(Collections.singletonList(1), sizes);
        wearable.onPeerDisconnected(new NodeParcelable("watch", "Watch"));
        assertEquals(Arrays.asList(1, 0), sizes);
        wearable.onPeerConnected(new NodeParcelable("watch", "Watch", 0, true));
        assertEquals(Arrays.asList(1, 0, 1), sizes);
        announce(app, digest, true);
        assertEquals(Arrays.asList(1, 0, 1, 0), sizes);
    }
}
