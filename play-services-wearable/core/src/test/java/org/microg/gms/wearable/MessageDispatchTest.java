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
        wearable=new WearableImpl(c,new NodeDatabaseHelper(c),new ConfigurationDatabaseHelper(c));
    }
    @After public void tearDown() { wearable.stop(); }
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
        wearable.sendMessageReceived(c.getPackageName(),e);
        assertEquals(1,received.size());
        assertArrayEquals(new byte[]{1,2,3},received.get(0).data);
        assertEquals("watch",received.get(0).sourceNodeId);
        e=new MessageEventParcelable(); e.path="/unrelated"; e.sourceNodeId="watch";
        wearable.sendMessageReceived(c.getPackageName(),e);
        assertEquals(1,received.size());
    }
}
