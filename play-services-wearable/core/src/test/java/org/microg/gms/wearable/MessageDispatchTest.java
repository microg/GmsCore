package org.microg.gms.wearable;

import android.content.*;
import android.os.PatternMatcher;
import com.google.android.gms.wearable.internal.*;
import com.google.android.gms.common.data.DataHolder;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class MessageDispatchTest {
    private WearableImpl wearable;
    @Before public void setUp() {
        Context c=RuntimeEnvironment.getApplication();
        android.content.pm.PackageInfo installed = new android.content.pm.PackageInfo();
        installed.packageName = c.getPackageName();
        installed.signatures = new android.content.pm.Signature[]{new android.content.pm.Signature("01020304")};
        org.robolectric.Shadows.shadowOf(c.getPackageManager()).installPackage(installed);
        wearable=new WearableImpl(c,new NodeDatabaseHelper(c),new ConfigurationDatabaseHelper(c));
    }
    @After public void tearDown() { wearable.stop(); }
    @Test public void legacyManifestListenerReceivesMessageWithoutUriFilter() {
        assertManifestDelivery(true, true, true, true);
    }
    @Test public void legacyListenerRejectsWrongSignature() {
        assertManifestDelivery(true, true, false, false);
    }
    @Test public void legacyListenerMustBeExported() {
        assertManifestDelivery(true, false, true, false);
    }
    @Test public void modernListenerWithUnmatchedPathIsNotWoken() {
        assertManifestDelivery(false, true, true, false);
    }
    private void assertManifestDelivery(boolean legacy, boolean exported, boolean matchingSignature, boolean expected) {
        Context c = RuntimeEnvironment.getApplication();
        String owner = "org.example.messenger";
        android.content.pm.PackageInfo installed = new android.content.pm.PackageInfo();
        installed.packageName = owner;
        installed.signatures = new android.content.pm.Signature[]{new android.content.pm.Signature("01020304")};
        org.robolectric.Shadows.shadowOf(c.getPackageManager()).installPackage(installed);
        String digest = org.microg.gms.common.PackageUtils.firstSignatureDigest(c, owner);
        ComponentName component = new ComponentName(owner, owner + ".Listener");
        android.content.pm.ServiceInfo service = new android.content.pm.ServiceInfo();
        service.packageName = owner;
        service.name = component.getClassName();
        service.exported = exported;
        service.enabled = true;
        android.content.pm.ResolveInfo resolved = new android.content.pm.ResolveInfo();
        resolved.serviceInfo = service;
        Intent search = new Intent(legacy ? "com.google.android.gms.wearable.BIND_LISTENER"
                : "com.google.android.gms.wearable.MESSAGE_RECEIVED").setPackage(owner);
        if (!legacy) search.setData(android.net.Uri.parse("wear://watch/different-path"));
        org.robolectric.Shadows.shadowOf(c.getPackageManager()).addResolveInfoForIntent(search, resolved);
        List<MessageEventParcelable> received = new ArrayList<>();
        IWearableListener listener = new IWearableListener.Stub() {
            public void onMessageReceived(MessageEventParcelable e) { received.add(e); }
            public void onDataChanged(DataHolder d) {}
            public void onPeerConnected(NodeParcelable n) {}
            public void onPeerDisconnected(NodeParcelable n) {}
            public void onConnectedNodes(List<NodeParcelable> n) {}
            public void onNotificationReceived(AncsNotificationParcelable n) {}
            public void onChannelEvent(ChannelEventParcelable e) {}
            public void onConnectedCapabilityChanged(CapabilityInfoParcelable i) {}
            public void onEntityUpdate(AmsEntityUpdateParcelable u) {}
            public void onRpcRequest(MessageEventParcelable e, IRpcResponseCallback callback) {}
        };
        Intent bind = new Intent("com.google.android.gms.wearable.BIND_LISTENER")
                .setPackage(owner).setComponent(component);
        org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .setComponentNameAndServiceForBindServiceForIntent(bind, component, listener.asBinder());
        MessageEventParcelable event = new MessageEventParcelable();
        event.path = "/pairing-request";
        event.sourceNodeId = "watch";
        event.data = new byte[]{1, 2, 3};
        wearable.sendMessageReceived(owner, matchingSignature ? digest : "wrong-signature", event);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(expected ? 1 : 0, received.size());
        if (expected) {
            assertSame(event, received.get(0));
            assertArrayEquals(new byte[]{1, 2, 3}, received.get(0).data);
        }
    }
    @Test public void bridgerActionMatchesRegisteredPathAndSourceNode() {
        Context c=RuntimeEnvironment.getApplication();
        IntentFilter f=new IntentFilter("com.google.android.gms.wearable.MESSAGE_RECEIVED");
        f.addDataScheme("wear"); f.addDataAuthority("watch",null); f.addDataPath("/bridger/rpc",PatternMatcher.PATTERN_LITERAL);
        List<MessageEventParcelable> received=new ArrayList<>();
        wearable.addListener(c.getPackageName(),new IWearableListener.Stub() {
            public void onMessageReceived(MessageEventParcelable e) { received.add(e); }
            public void onDataChanged(DataHolder d) {}
            public void onPeerConnected(NodeParcelable n) {}
            public void onPeerDisconnected(NodeParcelable n) {}
            public void onConnectedNodes(List<NodeParcelable> n) {}
            public void onNotificationReceived(AncsNotificationParcelable n) {}
            public void onChannelEvent(ChannelEventParcelable e) {}
            public void onConnectedCapabilityChanged(CapabilityInfoParcelable i) {}
            public void onEntityUpdate(AmsEntityUpdateParcelable u) {}
            public void onRpcRequest(MessageEventParcelable e, IRpcResponseCallback c) {}
        },new IntentFilter[]{f},null);
        MessageEventParcelable e=new MessageEventParcelable();
        e.path="/bridger/rpc"; e.sourceNodeId="watch"; e.data=new byte[]{1,2,3}; e.requestId=7;
        wearable.sendMessageReceived(c.getPackageName(),org.microg.gms.common.PackageUtils.firstSignatureDigest(c,c.getPackageName()),e);
        assertEquals(1,received.size());
        assertArrayEquals(new byte[]{1,2,3},received.get(0).data);
        assertEquals("watch",received.get(0).sourceNodeId);
        e=new MessageEventParcelable(); e.path="/unrelated"; e.sourceNodeId="watch";
        wearable.sendMessageReceived(c.getPackageName(),org.microg.gms.common.PackageUtils.firstSignatureDigest(c,c.getPackageName()),e);
        assertEquals(1,received.size());
    }
}
