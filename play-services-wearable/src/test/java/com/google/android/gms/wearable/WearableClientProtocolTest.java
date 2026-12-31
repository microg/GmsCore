/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import com.google.android.gms.wearable.internal.IChannelStreamCallbacks;
import com.google.android.gms.wearable.internal.IRpcResponseCallback;
import com.google.android.gms.wearable.internal.IWearableCallbacks;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.IWearableService;
import com.google.android.gms.wearable.internal.NodeParcelable;

import org.junit.Test;
import org.microg.gms.wearable.CapabilityApiImpl;
import org.microg.gms.wearable.ChannelImpl;
import org.microg.gms.wearable.databundle.DataBundleUtil;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class WearableClientProtocolTest {

    private static int readTransactionId(Class<?> stubClass, String fieldName) throws Exception {
        Field field = stubClass.getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.getInt(null);
    }

    @Test
    public void testOfficialGms18_2_0BinderTransactionIds() throws Exception {
        // IWearableService (= N maps to FIRST_CALL_TRANSACTION + N = 1 + N)
        assertEquals(6, readTransactionId(IWearableService.Stub.class, "TRANSACTION_putData"));
        assertEquals(12, readTransactionId(IWearableService.Stub.class, "TRANSACTION_sendMessage"));
        assertEquals(13, readTransactionId(IWearableService.Stub.class, "TRANSACTION_getFdForAsset"));
        assertEquals(14, readTransactionId(IWearableService.Stub.class, "TRANSACTION_getLocalNode"));
        assertEquals(15, readTransactionId(IWearableService.Stub.class, "TRANSACTION_getConnectedNodes"));
        assertEquals(31, readTransactionId(IWearableService.Stub.class, "TRANSACTION_openChannel"));
        assertEquals(32, readTransactionId(IWearableService.Stub.class, "TRANSACTION_closeChannel"));
        assertEquals(33, readTransactionId(IWearableService.Stub.class, "TRANSACTION_closeChannelWithError"));
        assertEquals(42, readTransactionId(IWearableService.Stub.class, "TRANSACTION_getConnectedCapability"));
        assertEquals(43, readTransactionId(IWearableService.Stub.class, "TRANSACTION_getAllCapabilities"));
        assertEquals(46, readTransactionId(IWearableService.Stub.class, "TRANSACTION_addLocalCapability"));
        assertEquals(47, readTransactionId(IWearableService.Stub.class, "TRANSACTION_removeLocalCapability"));
        assertEquals(58, readTransactionId(IWearableService.Stub.class, "TRANSACTION_sendRequest"));
        assertEquals(59, readTransactionId(IWearableService.Stub.class, "TRANSACTION_sendMessageWithOptions"));
        assertEquals(63, readTransactionId(IWearableService.Stub.class, "TRANSACTION_getCompanionPackageForNode"));
        assertEquals(67, readTransactionId(IWearableService.Stub.class, "TRANSACTION_getNodeId"));

        // IWearableCallbacks
        assertEquals(14, readTransactionId(IWearableCallbacks.Stub.class, "TRANSACTION_onOpenChannelResponse"));
        assertEquals(15, readTransactionId(IWearableCallbacks.Stub.class, "TRANSACTION_onCloseChannelResponse"));
        assertEquals(16, readTransactionId(IWearableCallbacks.Stub.class, "TRANSACTION_onCloseChannelWithErrorResponse"));
        assertEquals(17, readTransactionId(IWearableCallbacks.Stub.class, "TRANSACTION_onGetChannelInputStreamResponse"));
        assertEquals(18, readTransactionId(IWearableCallbacks.Stub.class, "TRANSACTION_onGetChannelOutputStreamResponse"));
        assertEquals(34, readTransactionId(IWearableCallbacks.Stub.class, "TRANSACTION_onSendRequestResponse"));
        assertEquals(37, readTransactionId(IWearableCallbacks.Stub.class, "TRANSACTION_onGetCompanionPackageForNodeResponse"));
        assertEquals(39, readTransactionId(IWearableCallbacks.Stub.class, "TRANSACTION_onGetNodeIdResponse"));

        // IWearableListener, IRpcResponseCallback, IChannelStreamCallbacks
        assertEquals(7, readTransactionId(IWearableListener.Stub.class, "TRANSACTION_onChannelEvent"));
        assertEquals(8, readTransactionId(IWearableListener.Stub.class, "TRANSACTION_onConnectedCapabilityChanged"));
        assertEquals(13, readTransactionId(IWearableListener.Stub.class, "TRANSACTION_onRequestReceived"));
        assertEquals(1, readTransactionId(IRpcResponseCallback.Stub.class, "TRANSACTION_onResponse"));
        assertEquals(2, readTransactionId(IChannelStreamCallbacks.Stub.class, "TRANSACTION_onChannelUnexpectedlyClosed"));
    }

    @Test
    public void testDataBundleWithNestedDataMapsAndAssetsRoundTrip() {
        Asset avatar = Asset.createFromBytes("avatar-png-bytes".getBytes(StandardCharsets.UTF_8));
        Asset audio = Asset.createFromBytes("voice-note-opus".getBytes(StandardCharsets.UTF_8));

        DataMap root = new DataMap();
        root.putString("headline", "Watch Sync Ready");
        root.putInt("unread_count", 7);
        root.putLong("timestamp_ms", 1767190000123L);
        root.putBoolean("muted", false);
        root.putByteArray("raw_hmac", new byte[]{1, 2, 3, 4, 5});
        root.putStringArray("quick_replies", new String[]{"OK", "On my way", "Call later"});
        root.putAsset("avatar", avatar);

        DataMap nested = new DataMap();
        nested.putString("sender", "Rishabh");
        nested.putAsset("voice_attachment", audio);
        root.putDataMap("meta", nested);

        ArrayList<DataMap> actions = new ArrayList<DataMap>();
        DataMap action1 = new DataMap();
        action1.putInt("action_index", 1);
        action1.putString("title", "Archive");
        DataMap action3 = new DataMap();
        action3.putInt("action_index", 3);
        action3.putString("title", "Reply");
        actions.add(action1);
        actions.add(action3);
        root.putDataMapArrayList("actions", actions);

        DataBundleUtil.AssetAnnotatedDataBundle encoded = DataBundleUtil.createDataBundle(root);
        assertEquals(2, encoded.getAssets().size());
        byte[] wireBytes = encoded.getData();
        assertTrue(wireBytes.length > 0);

        DataMap decoded = DataBundleUtil.readDataMap(wireBytes, encoded.getAssets());
        assertEquals("Watch Sync Ready", decoded.getString("headline"));
        assertEquals(7, decoded.getInt("unread_count"));
        assertEquals(1767190000123L, decoded.getLong("timestamp_ms"));
        assertFalse(decoded.getBoolean("muted"));
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5}, decoded.getByteArray("raw_hmac"));
        assertArrayEquals(new String[]{"OK", "On my way", "Call later"}, decoded.getStringArray("quick_replies"));
        assertEquals(avatar.getDigest(), decoded.getAsset("avatar").getDigest());

        DataMap decodedMeta = decoded.getDataMap("meta");
        assertNotNull(decodedMeta);
        assertEquals("Rishabh", decodedMeta.getString("sender"));
        assertEquals(audio.getDigest(), decodedMeta.getAsset("voice_attachment").getDigest());

        ArrayList<DataMap> decodedActions = decoded.getDataMapArrayList("actions");
        assertNotNull(decodedActions);
        assertEquals(2, decodedActions.size());
        assertEquals(1, decodedActions.get(0).getInt("action_index"));
        assertEquals("Archive", decodedActions.get(0).getString("title"));
        assertEquals(3, decodedActions.get(1).getInt("action_index"));
        assertEquals("Reply", decodedActions.get(1).getString("title"));
    }

    @Test
    public void testAssetDigestMatchesUnpaddedBase64UrlSha1() {
        // SHA-1("") == da39a3ee5e6b4b0d3255bfef95601890afd80709 -> base64url unpadded "2jmj7l5rSw0yVb_vlWAYkK_YBwk"
        Asset empty = Asset.createFromBytes(new byte[0]);
        assertEquals("2jmj7l5rSw0yVb_vlWAYkK_YBwk", empty.getDigest());
        assertFalse(empty.getDigest().contains("="));
        assertFalse(empty.getDigest().contains("+"));
        assertFalse(empty.getDigest().contains("/"));

        Asset sample = Asset.createFromBytes("wearos-clockwork".getBytes(StandardCharsets.UTF_8));
        assertEquals(27, sample.getDigest().length());
        assertEquals(sample, Asset.createFromBytes("wearos-clockwork".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void testWearableStatusCodesAndMessageOptions() {
        assertEquals("TARGET_NODE_NOT_CONNECTED", WearableStatusCodes.getStatusCodeString(WearableStatusCodes.TARGET_NODE_NOT_CONNECTED));
        assertEquals("DUPLICATE_LISTENER", WearableStatusCodes.getStatusCodeString(WearableStatusCodes.DUPLICATE_LISTENER));
        assertEquals("UNKNOWN_LISTENER", WearableStatusCodes.getStatusCodeString(WearableStatusCodes.UNKNOWN_LISTENER));
        assertEquals("DATA_ITEM_TOO_LARGE", WearableStatusCodes.getStatusCodeString(WearableStatusCodes.DATA_ITEM_TOO_LARGE));
        assertEquals("INVALID_TARGET_NODE", WearableStatusCodes.getStatusCodeString(WearableStatusCodes.INVALID_TARGET_NODE));
        assertEquals("ASSET_UNAVAILABLE", WearableStatusCodes.getStatusCodeString(WearableStatusCodes.ASSET_UNAVAILABLE));
        assertEquals("DUPLICATE_CAPABILITY", WearableStatusCodes.getStatusCodeString(WearableStatusCodes.DUPLICATE_CAPABILITY));
        assertEquals("UNKNOWN_CAPABILITY", WearableStatusCodes.getStatusCodeString(WearableStatusCodes.UNKNOWN_CAPABILITY));
        assertEquals("WIFI_CREDENTIAL_SYNC_NO_CREDENTIAL_FETCHED", WearableStatusCodes.getStatusCodeString(WearableStatusCodes.WIFI_CREDENTIAL_SYNC_NO_CREDENTIAL_FETCHED));
        assertEquals("UNSUPPORTED_BY_TARGET_NODE", WearableStatusCodes.getStatusCodeString(WearableStatusCodes.UNSUPPORTED_BY_TARGET_NODE));

        MessageOptions high = new MessageOptions(MessageOptions.MESSAGE_PRIORITY_HIGH);
        MessageOptions low = new MessageOptions(MessageOptions.MESSAGE_PRIORITY_LOW);
        assertEquals(1, high.getPriority());
        assertEquals(0, low.getPriority());
        assertEquals(high, new MessageOptions(1));
    }

    @Test
    public void testChannelStreamsPropagateChannelIOExceptionOnUnexpectedClose() throws Exception {
        ChannelImpl.StreamStateHolder inputState = new ChannelImpl.StreamStateHolder();
        ChannelImpl.ChannelInputStream in = new ChannelImpl.ChannelInputStream(new ByteArrayInputStream(new byte[]{42}), inputState);
        assertEquals(42, in.read());
        inputState.onChannelUnexpectedlyClosed(ChannelApi.ChannelListener.CLOSE_REASON_REMOTE_CLOSE, 99);
        try {
            in.read();
            fail("Expected ChannelIOException on unexpected stream close");
        } catch (ChannelIOException expected) {
            assertEquals(ChannelApi.ChannelListener.CLOSE_REASON_REMOTE_CLOSE, expected.getCloseReason());
            assertEquals(99, expected.getAppSpecificErrorCode());
        }

        ChannelImpl.StreamStateHolder normalState = new ChannelImpl.StreamStateHolder();
        normalState.onChannelUnexpectedlyClosed(ChannelApi.ChannelListener.CLOSE_REASON_NORMAL, 0);
        ChannelImpl.ChannelInputStream cleanIn = new ChannelImpl.ChannelInputStream(new ByteArrayInputStream(new byte[0]), normalState);
        assertEquals(-1, cleanIn.read());

        ChannelImpl.StreamStateHolder outState = new ChannelImpl.StreamStateHolder();
        outState.onChannelUnexpectedlyClosed(ChannelApi.ChannelListener.CLOSE_REASON_DISCONNECTED, 7);
        OutputStream brokenPipe = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("Broken pipe");
            }
        };
        ChannelImpl.ChannelOutputStream out = new ChannelImpl.ChannelOutputStream(brokenPipe, outState);
        try {
            out.write(1);
            fail("Expected ChannelIOException on write after unexpected close");
        } catch (ChannelIOException expected) {
            assertEquals(ChannelApi.ChannelListener.CLOSE_REASON_DISCONNECTED, expected.getCloseReason());
            assertEquals(7, expected.getAppSpecificErrorCode());
        }

        // Verify CapabilityApiImpl map conversion helper
        NodeParcelable watchNode = new NodeParcelable("watch-node-1", "Pixel Watch 3", 1, true);
        com.google.android.gms.wearable.internal.CapabilityInfoParcelable capInfo =
                new com.google.android.gms.wearable.internal.CapabilityInfoParcelable("voice_transcription", Collections.singletonList(watchNode));
        Map<String, CapabilityInfo> map = CapabilityApiImpl.toCapabilityMap(Arrays.asList(capInfo));
        assertEquals(1, map.size());
        assertTrue(map.get("voice_transcription").getNodes().contains(watchNode));
        ByteArrayOutputStream dummy = new ByteArrayOutputStream();
        dummy.close();
    }
}
