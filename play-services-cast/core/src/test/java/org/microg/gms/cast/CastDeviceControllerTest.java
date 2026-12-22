/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import android.os.Bundle;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.ApplicationStatus;
import com.google.android.gms.cast.CastDeviceStatus;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.internal.IBundleCallback;
import com.google.android.gms.cast.internal.ICastDeviceControllerListener;
import com.google.android.gms.common.Feature;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.api.internal.IStatusCallback;
import com.google.protobuf.ByteString;

import org.junit.Test;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import su.litvak.chromecast.api.v2.Application;
import su.litvak.chromecast.api.v2.ChromeCastRawMessage;
import su.litvak.chromecast.api.v2.ChromeCastSpontaneousEvent;
import su.litvak.chromecast.api.v2.Namespace;
import su.litvak.chromecast.api.v2.Volume;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CastDeviceControllerTest {

    private static final class DirectExecutorService extends AbstractExecutorService {
        private volatile boolean shutdown = false;

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            return Collections.emptyList();
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return shutdown;
        }

        @Override
        public void execute(Runnable command) {
            if (!shutdown) {
                command.run();
            }
        }
    }

    private static final class RecordingListener extends ICastDeviceControllerListener.Stub {
        final List<Integer> connectedResults = new ArrayList<Integer>();
        final List<Integer> disconnectedReasons = new ArrayList<Integer>();
        final List<Integer> appDisconnectedCodes = new ArrayList<Integer>();
        final List<Integer> appConnectionFailures = new ArrayList<Integer>();
        final List<String> sendMessageSuccesses = new ArrayList<String>();
        final List<String> sendMessageFailures = new ArrayList<String>();
        final List<String> textMessages = new ArrayList<String>();
        final List<byte[]> binaryPayloads = new ArrayList<byte[]>();
        final List<String> appStatusTexts = new ArrayList<String>();
        final List<CastDeviceStatus> deviceStatuses = new ArrayList<CastDeviceStatus>();

        @Override
        public void onDisconnected(int reason) {
            disconnectedReasons.add(reason);
        }

        @Override
        public void onApplicationConnectionSuccess(ApplicationMetadata applicationMetadata, String applicationStatus, String sessionId, boolean wasLaunched) {
        }

        @Override
        public void onApplicationConnectionFailure(int statusCode) {
            appConnectionFailures.add(statusCode);
        }

        @Override
        public void onTextMessageReceived(String namespace, String message) {
            textMessages.add(namespace + "|" + message);
        }

        @Override
        public void onBinaryMessageReceived(String namespace, byte[] data) {
            binaryPayloads.add(data);
        }

        @Override
        public void onApplicationDisconnectFailed(int statusCode) {
        }

        @Override
        public void onStopApplicationFailed(int statusCode) {
        }

        @Override
        public void onApplicationDisconnected(int statusCode) {
            appDisconnectedCodes.add(statusCode);
        }

        @Override
        public void onSendMessageFailure(String namespace, long requestId, int statusCode) {
            sendMessageFailures.add(namespace + ":" + requestId + ":" + statusCode);
        }

        @Override
        public void onSendMessageSuccess(String namespace, long requestId) {
            sendMessageSuccesses.add(namespace + ":" + requestId);
        }

        @Override
        public void onApplicationStatusChanged(ApplicationStatus applicationStatus) {
            appStatusTexts.add(applicationStatus != null ? applicationStatus.getApplicationStatus() : null);
        }

        @Override
        public void onDeviceStatusChanged(CastDeviceStatus deviceStatus) {
            deviceStatuses.add(deviceStatus);
        }

        @Override
        public void onConnectedWithResult(int statusCode) {
            connectedResults.add(statusCode);
        }

        @Override
        public void onConnectionSuspended(int cause) {
        }
    }

    private static ChromeCastRawMessage createRawMessage(String namespace, String utf8Payload, byte[] binaryPayload) throws Exception {
        Class<?> msgClass = Class.forName("su.litvak.chromecast.api.v2.CastChannel$CastMessage");
        Class<?> protoVerClass = Class.forName("su.litvak.chromecast.api.v2.CastChannel$CastMessage$ProtocolVersion");
        Class<?> payloadTypeClass = Class.forName("su.litvak.chromecast.api.v2.CastChannel$CastMessage$PayloadType");
        Object builder = msgClass.getMethod("newBuilder").invoke(null);
        Class<?> builderClass = builder.getClass();
        Object castV2 = protoVerClass.getField("CASTV2_1_0").get(null);
        builderClass.getMethod("setProtocolVersion", protoVerClass).invoke(builder, castV2);
        builderClass.getMethod("setSourceId", String.class).invoke(builder, "receiver-0");
        builderClass.getMethod("setDestinationId", String.class).invoke(builder, "sender-0");
        builderClass.getMethod("setNamespace", String.class).invoke(builder, namespace);
        if (utf8Payload != null) {
            Object stringType = payloadTypeClass.getField("STRING").get(null);
            builderClass.getMethod("setPayloadType", payloadTypeClass).invoke(builder, stringType);
            builderClass.getMethod("setPayloadUtf8", String.class).invoke(builder, utf8Payload);
        } else {
            Object binaryType = payloadTypeClass.getField("BINARY").get(null);
            builderClass.getMethod("setPayloadType", payloadTypeClass).invoke(builder, binaryType);
            builderClass.getMethod("setPayloadBinary", ByteString.class).invoke(builder, ByteString.copyFrom(binaryPayload));
        }
        Object msg = builderClass.getMethod("build").invoke(builder);
        Constructor<ChromeCastRawMessage> ctor = ChromeCastRawMessage.class.getConstructor(msgClass);
        return ctor.newInstance(msg);
    }

    private static su.litvak.chromecast.api.v2.Status createStatus(
            Volume volume, List<Application> applications, boolean activeInput, boolean standBy) throws Exception {
        Constructor<su.litvak.chromecast.api.v2.Status> ctor =
                su.litvak.chromecast.api.v2.Status.class.getDeclaredConstructor(
                        Volume.class, List.class, boolean.class, boolean.class);
        ctor.setAccessible(true);
        return ctor.newInstance(volume, applications, activeInput, standBy);
    }

    @Test
    public void castFeaturesAdvertisesAllConnectionlessCapabilities() {
        assertEquals(13, CastFeatures.FEATURES.length);
        Set<String> names = new HashSet<String>();
        for (Feature feature : CastFeatures.FEATURES) {
            names.add(feature.getName());
            assertEquals(1L, feature.getVersion());
        }
        assertTrue(names.contains("cxless_client_minimal"));
        assertTrue(names.contains("cxless_caf_control"));
        assertTrue(names.contains("module_flag_control"));
        assertTrue(names.contains("client_side_logging"));
        assertTrue(names.contains("discovery_hint_supply"));
        assertTrue(names.contains("get_cast_settings"));
        assertTrue(names.contains("get_client_updated_info"));
    }

    @Test
    public void castServiceResolvesFeatureFlagsAndCompletesCallbacks() throws Exception {
        Map<String, Object> flags = CastServiceImpl.resolveFeatureFlags(new String[]{
                CastServiceImpl.FLAG_OUTPUT_SWITCHER_ENABLED,
                CastServiceImpl.FLAG_CLIENT_SESSION_ANALYTICS_ENABLED,
                CastServiceImpl.FLAG_FIRELOG_UPLOAD_MODE,
                "unknown.flag"
        });
        assertEquals(Boolean.TRUE, flags.get(CastServiceImpl.FLAG_OUTPUT_SWITCHER_ENABLED));
        assertEquals(Boolean.FALSE, flags.get(CastServiceImpl.FLAG_CLIENT_SESSION_ANALYTICS_ENABLED));
        assertEquals(Integer.valueOf(0), flags.get(CastServiceImpl.FLAG_FIRELOG_UPLOAD_MODE));
        assertFalse(flags.containsKey("unknown.flag"));
        assertTrue(CastServiceImpl.resolveFeatureFlags(null).isEmpty());

        CastServiceImpl service = new CastServiceImpl(null);
        final List<Status> statuses = new ArrayList<Status>();
        IStatusCallback statusCallback = new IStatusCallback.Stub() {
            @Override
            public void onResult(Status status) {
                statuses.add(status);
            }
        };
        final List<Bundle> bundles = new ArrayList<Bundle>();
        IBundleCallback bundleCallback = new IBundleCallback.Stub() {
            @Override
            public void onBundle(Bundle bundle) {
                bundles.add(bundle);
            }
        };

        service.getCxLessStatus(statusCallback);
        service.broadcastPrecacheMessageLegacy(statusCallback, new String[0], "{}");
        service.broadcastPrecacheMessage(statusCallback, new String[0], "{}", Collections.<com.google.android.gms.cast.RequestItem>emptyList());
        assertEquals(3, statuses.size());
        for (Status status : statuses) {
            assertEquals(Status.SUCCESS, status);
        }

        service.getFeatureFlags(bundleCallback, new String[]{CastServiceImpl.FLAG_OUTPUT_SWITCHER_ENABLED});
        service.getCastStatusCodeDictionary(bundleCallback, new String[0]);
        service.getDeviceStatus(bundleCallback, new String[0]);
        assertEquals(3, bundles.size());
    }

    @Test
    public void clampVolumeHandlesBoundsAndNaN() {
        assertEquals(0.0, CastDeviceControllerImpl.clampVolume(Double.NaN), 0.0001);
        assertEquals(0.0, CastDeviceControllerImpl.clampVolume(-0.5), 0.0001);
        assertEquals(0.45, CastDeviceControllerImpl.clampVolume(0.45), 0.0001);
        assertEquals(1.0, CastDeviceControllerImpl.clampVolume(2.5), 0.0001);
    }

    @Test
    public void metadataAndDeviceStatusConversionIsNullSafe() throws Exception {
        RecordingListener listener = new RecordingListener();
        CastDeviceControllerImpl controller = new CastDeviceControllerImpl(
                null, "com.example.sender", null, null, listener, new DirectExecutorService());

        assertNull(controller.createMetadataFromApplication(null));
        assertNull(controller.createDeviceStatus(null));

        Application appNoNamespaces = new Application("APP1", "App One", "s1", "Playing", false, false, "t1", null);
        ApplicationMetadata metaNoNs = controller.createMetadataFromApplication(appNoNamespaces);
        assertNotNull(metaNoNs);
        assertEquals("APP1", metaNoNs.getApplicationId());
        assertEquals("App One", metaNoNs.getName());
        assertEquals("com.example.sender", metaNoNs.getSenderAppIdentifier());
        assertTrue(metaNoNs.getSupportedNamespaces().isEmpty());
        assertFalse(metaNoNs.isNamespaceSupported("urn:x-cast:com.google.cast.media"));

        Application appWithNs = new Application(
                "CC1AD845",
                "Default Media Receiver",
                "sess-9",
                "Casting Video",
                false,
                false,
                "t9",
                Arrays.asList(new Namespace("urn:x-cast:com.google.cast.media"), null)
        );
        Volume volume = new Volume(0.75f, true, 0.05f, 0.05, "attenuation");
        su.litvak.chromecast.api.v2.Status status = createStatus(volume, Collections.singletonList(appWithNs), true, false);

        CastDeviceStatus deviceStatus = controller.createDeviceStatus(status);
        assertNotNull(deviceStatus);
        assertEquals(0.75, deviceStatus.getVolume(), 0.001);
        assertTrue(deviceStatus.getMuteState());
        assertEquals(1, deviceStatus.getActiveInputState());
        assertEquals(0, deviceStatus.getStandbyState());
        assertEquals(0.05, deviceStatus.getStepInterval(), 0.0001);
        assertNotNull(deviceStatus.getApplicationMetadata());
        assertTrue(deviceStatus.getApplicationMetadata().isNamespaceSupported("urn:x-cast:com.google.cast.media"));

        su.litvak.chromecast.api.v2.Status nullVolStatus = createStatus(null, Collections.<Application>emptyList(), false, true);
        CastDeviceStatus nullVolDeviceStatus = controller.createDeviceStatus(nullVolStatus);
        assertNotNull(nullVolDeviceStatus);
        assertEquals(0.0, nullVolDeviceStatus.getVolume(), 0.0001);
        assertFalse(nullVolDeviceStatus.getMuteState());
        assertEquals(0, nullVolDeviceStatus.getActiveInputState());
        assertEquals(1, nullVolDeviceStatus.getStandbyState());
        assertNull(nullVolDeviceStatus.getApplicationMetadata());
    }

    @Test
    public void findMatchingApplicationRespectsSessionIdAppIdAndIdleScreen() throws Exception {
        Application idleApp = new Application("E8C28D3C", "Backdrop", "idle-sess", "Idle", true, false, "t0", null);
        Application mediaApp = new Application("CC1AD845", "Default Media Receiver", "media-sess", "Playing", false, false, "t1", null);
        su.litvak.chromecast.api.v2.Status status = createStatus(null, Arrays.asList(idleApp, mediaApp), true, false);

        assertEquals("media-sess", CastDeviceControllerImpl.findMatchingApplication(status, "CC1AD845", null).sessionId);
        assertEquals("media-sess", CastDeviceControllerImpl.findMatchingApplication(status, "CC1AD845", "media-sess").sessionId);
        assertEquals("media-sess", CastDeviceControllerImpl.findMatchingApplication(status, null, null).sessionId);
        assertNull(CastDeviceControllerImpl.findMatchingApplication(status, "OTHER_APP", null));
        assertNull(CastDeviceControllerImpl.findMatchingApplication(status, "CC1AD845", "wrong-sess"));

        su.litvak.chromecast.api.v2.Status idleOnlyStatus = createStatus(null, Collections.singletonList(idleApp), false, false);
        assertNull(CastDeviceControllerImpl.findMatchingApplication(idleOnlyStatus, null, null));
    }

    @Test
    public void connectionlessControllerEventsMessagesAndNamespacesWorkCleanly() throws Exception {
        RecordingListener listener = new RecordingListener();
        CastDeviceControllerImpl controller = new CastDeviceControllerImpl(
                null, "com.example.sender", null, null, null, new DirectExecutorService());

        controller.registerListener(listener);
        controller.registerNamespace("urn:x-cast:com.google.cast.media");
        assertTrue(controller.getRegisteredNamespaces().contains("urn:x-cast:com.google.cast.media"));
        controller.unregisterNamespace("urn:x-cast:com.google.cast.media");
        assertTrue(controller.getRegisteredNamespaces().isEmpty());

        // Connecting with no CastDevice fails cleanly with INVALID_REQUEST
        controller.connect();
        assertEquals(Collections.singletonList(CastStatusCodes.INVALID_REQUEST), listener.connectedResults);

        // Invalid message arguments emit onSendMessageFailure without throwing
        controller.sendMessage("", "{}", 7L);
        assertEquals(Collections.singletonList(":7:" + CastStatusCodes.INVALID_REQUEST), listener.sendMessageFailures);

        // Incoming raw text message with requestId delivers onTextMessageReceived ONLY (no bogus onSendMessageSuccess)
        controller.rawMessageReceived(
                createRawMessage("urn:x-cast:com.google.cast.media", "{\"type\":\"MEDIA_STATUS\"}", null), 99L);
        assertEquals(Collections.singletonList("urn:x-cast:com.google.cast.media|{\"type\":\"MEDIA_STATUS\"}"), listener.textMessages);
        assertTrue(listener.sendMessageSuccesses.isEmpty());

        // Incoming binary message delivers binary payload
        byte[] binary = new byte[]{1, 2, 3, 4};
        controller.rawMessageReceived(
                createRawMessage("urn:x-cast:com.example.bin", null, binary), null);
        assertEquals(1, listener.binaryPayloads.size());
        assertArrayEquals(binary, listener.binaryPayloads.get(0));

        // Spontaneous STATUS and CLOSE events
        Application running = new Application("CC1AD845", "Receiver", "s-1", "Now Playing", false, false, "t1", null);
        su.litvak.chromecast.api.v2.Status status = createStatus(new Volume(0.5f, false, null, null, null), Collections.singletonList(running), true, false);
        controller.spontaneousEventReceived(new ChromeCastSpontaneousEvent(ChromeCastSpontaneousEvent.SpontaneousEventType.STATUS, status));
        assertEquals(Collections.singletonList("Now Playing"), listener.appStatusTexts);
        assertEquals(1, listener.deviceStatuses.size());
        assertEquals(0.5, listener.deviceStatuses.get(0).getVolume(), 0.001);

        controller.spontaneousEventReceived(new ChromeCastSpontaneousEvent(ChromeCastSpontaneousEvent.SpontaneousEventType.CLOSE, new Object()));
        controller.leaveApplication();
        assertEquals(Arrays.asList(CastStatusCodes.SUCCESS, CastStatusCodes.SUCCESS), listener.appDisconnectedCodes);

        // Disconnect notifies listener and unregisters cleanly
        controller.disconnect();
        assertEquals(Collections.singletonList(CastStatusCodes.SUCCESS), listener.disconnectedReasons);

        controller.unregisterListener();
        controller.leaveApplication();
        assertEquals(2, listener.appDisconnectedCodes.size());
    }
}
