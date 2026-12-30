/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import android.os.Bundle;
import android.os.IBinder;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.ApplicationStatus;
import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastDeviceStatus;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.JoinOptions;
import com.google.android.gms.cast.LaunchOptions;
import com.google.android.gms.cast.internal.ICastDeviceControllerListener;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class CastDiscoveryAndProtocolTest {

    private ServerSocket serverSocket;
    private ExecutorService serverExecutor;
    private int serverPort;
    private final List<String> receivedHttpRequests = new CopyOnWriteArrayList<>();

    @Before
    public void setUp() throws Exception {
        CastDeviceRegistry.getInstance().clear();
        receivedHttpRequests.clear();

        serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        serverPort = serverSocket.getLocalPort();
        serverExecutor = Executors.newCachedThreadPool();
        serverExecutor.execute(() -> {
            while (!serverSocket.isClosed()) {
                try {
                    Socket client = serverSocket.accept();
                    serverExecutor.execute(() -> handleHttpClient(client));
                } catch (IOException ignored) {
                    break;
                }
            }
        });
    }

    @After
    public void tearDown() {
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
        }
        CastDeviceRegistry.getInstance().clear();
    }

    private void handleHttpClient(Socket socket) {
        try (Socket s = socket;
             BufferedReader reader = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
             OutputStream os = s.getOutputStream()) {

            String requestLine = reader.readLine();
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String uri = parts.length > 1 ? parts[1] : "/";
            String pathOnly = uri.contains("?") ? uri.substring(0, uri.indexOf('?')) : uri;

            int contentLength = 0;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.startsWith("content-length:")) {
                    try {
                        contentLength = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
            }

            String reqBody = "";
            if (contentLength > 0) {
                char[] buf = new char[contentLength];
                int readTotal = 0;
                while (readTotal < contentLength) {
                    int n = reader.read(buf, readTotal, contentLength - readTotal);
                    if (n < 0) break;
                    readTotal += n;
                }
                reqBody = new String(buf, 0, readTotal);
            }

            receivedHttpRequests.add(method + " " + uri + (reqBody.isEmpty() ? "" : " BODY=" + reqBody));

            if (pathOnly.equals("/query/device-info")) {
                String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" ?>"
                        + "<device-info>"
                        + "<udn>29ac0000-6806-1054-800f-d83134123456</udn>"
                        + "<serial-number>YK00AA123456</serial-number>"
                        + "<device-id>S0A1123456</device-id>"
                        + "<model-name>Roku Ultra</model-name>"
                        + "<user-device-name>Living Room Roku</user-device-name>"
                        + "<software-version>13.0.0</software-version>"
                        + "</device-info>";
                writeHttpResponse(os, 200, "OK", "application/xml", xml, null, null);
            } else if (pathOnly.equals("/query/active-app")) {
                String xml = "<active-app><app id=\"837\" type=\"appl\" version=\"2.22\">YouTube</app></active-app>";
                writeHttpResponse(os, 200, "OK", "application/xml", xml, null, null);
            } else if (pathOnly.equals("/query/media-player")) {
                String xml = "<player error=\"false\" state=\"play\"><position>42000 ms</position></player>";
                writeHttpResponse(os, 200, "OK", "application/xml", xml, null, null);
            } else if (pathOnly.startsWith("/launch/") || pathOnly.startsWith("/keypress/")) {
                writeHttpResponse(os, 200, "OK", "text/plain", "", null, null);
            } else if (pathOnly.equals("/dd.xml")) {
                String xml = "<?xml version=\"1.0\"?>"
                        + "<root xmlns=\"urn:schemas-upnp-org:device-1-0\">"
                        + "<device>"
                        + "<friendlyName>Samsung QN90C Tizen TV</friendlyName>"
                        + "<manufacturer>Samsung Electronics</manufacturer>"
                        + "<modelName>QN55QN90CAFXZA</modelName>"
                        + "<UDN>uuid:0f9ec4a0-1122-3344-5566-778899aabbcc</UDN>"
                        + "</device>"
                        + "</root>";
                String appUrl = "http://127.0.0.1:" + serverPort + "/ws/apps";
                writeHttpResponse(os, 200, "OK", "application/xml", xml, "Application-URL", appUrl);
            } else if (pathOnly.startsWith("/ws/apps")) {
                if ("GET".equalsIgnoreCase(method)) {
                    String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                            + "<service xmlns=\"urn:dial-multiscreen-org:schemas:dial\">"
                            + "<name>YouTube</name>"
                            + "<state>running</state>"
                            + "<additionalData><screenId>tizen-screen-9988</screenId></additionalData>"
                            + "</service>";
                    writeHttpResponse(os, 200, "OK", "application/xml", xml, null, null);
                } else if ("POST".equalsIgnoreCase(method)) {
                    String inst = "http://127.0.0.1:" + serverPort + pathOnly + "/run";
                    writeHttpResponse(os, 201, "Created", "text/plain", "", "Location", inst);
                } else if ("DELETE".equalsIgnoreCase(method)) {
                    writeHttpResponse(os, 200, "OK", "text/plain", "", null, null);
                } else {
                    writeHttpResponse(os, 405, "Method Not Allowed", "text/plain", "", null, null);
                }
            } else {
                writeHttpResponse(os, 404, "Not Found", "text/plain", "", null, null);
            }
        } catch (IOException ignored) {
        }
    }

    private static void writeHttpResponse(
            OutputStream os, int status, String reason, String contentType,
            String body, String extraHeaderName, String extraHeaderValue) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        StringBuilder headers = new StringBuilder();
        headers.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
        headers.append("Content-Type: ").append(contentType).append("\r\n");
        headers.append("Content-Length: ").append(bytes.length).append("\r\n");
        headers.append("Connection: close\r\n");
        if (extraHeaderName != null && extraHeaderValue != null) {
            headers.append(extraHeaderName).append(": ").append(extraHeaderValue).append("\r\n");
        }
        headers.append("\r\n");
        os.write(headers.toString().getBytes(StandardCharsets.UTF_8));
        if (bytes.length > 0) {
            os.write(bytes);
        }
        os.flush();
    }

    @Test
    public void testMdnsParserAttributesAndCapabilities() throws Exception {
        Map<String, byte[]> attrs = new HashMap<>();
        attrs.put("id", "aabbccddeeff00112233445566778899".getBytes(StandardCharsets.UTF_8));
        attrs.put("ve", "05".getBytes(StandardCharsets.UTF_8));
        attrs.put("md", "Chromecast with Google TV".getBytes(StandardCharsets.UTF_8));
        attrs.put("fn", "Bedroom TV".getBytes(StandardCharsets.UTF_8));
        attrs.put("ic", "/setup/icon.png".getBytes(StandardCharsets.UTF_8));
        attrs.put("st", "1".getBytes(StandardCharsets.UTF_8));
        attrs.put("ca", "5".getBytes(StandardCharsets.UTF_8));
        attrs.put("rs", "YouTube".getBytes(StandardCharsets.UTF_8));

        InetAddress host = InetAddress.getByName("192.168.1.42");
        CastDevice device = CastMdnsParser.parse("Chromecast-aabbcc", host, 8009, attrs);

        assertNotNull(device);
        assertEquals("aabbccddeeff00112233445566778899", device.getDeviceId());
        assertEquals("Bedroom TV", device.getFriendlyName());
        assertEquals("Chromecast with Google TV", device.getModelName());
        assertEquals("192.168.1.42", device.getAddress());
        assertEquals(8009, device.getServicePort());
        assertEquals("YouTube", device.getStatusText());
        assertTrue(device.hasCapability(CastDevice.CAPABILITY_VIDEO_OUT));
        assertTrue(device.hasCapability(CastDevice.CAPABILITY_AUDIO_OUT));
    }

    @Test
    public void testRegistryDeduplicatesMdnsOverDialOnSameIp() throws Exception {
        CastDeviceRegistry registry = CastDeviceRegistry.getInstance();
        InetAddress ip = InetAddress.getByName("192.168.1.50");

        CastDevice dialDev = new CastDevice("dial-tv50", "TV", ip, 8008, "1.0", "TV", "Chromecast", null, 0, 5);
        registry.registerDialOrRokuDevice(new CastDeviceRegistry.DiscoveredDevice(
                "dial-tv50", CastDeviceRegistry.Protocol.DIAL, dialDev, null, "http://192.168.1.50:8008/apps", null
        ));
        assertEquals(1, registry.getAllDevices().size());

        CastDevice mdnsDev = new CastDevice("cc-native-50", "Chromecast-50", ip, 8009, "05", "TV", "Chromecast", null, 0, 5);
        registry.registerMdnsDevice("Chromecast-50", mdnsDev);

        assertEquals(1, registry.getAllDevices().size());
        assertEquals(CastDeviceRegistry.Protocol.CAST_V2, registry.getAllDevices().get(0).protocol);
        assertEquals("cc-native-50", registry.getAllDevices().get(0).deviceId);
    }

    @Test
    public void testRokuEcpDiscoveryAppLaunchAndMediaBridge() throws Exception {
        String rokuLocation = "http://127.0.0.1:" + serverPort + "/query/device-info";
        CastDeviceRegistry.DiscoveredDevice discovered = SsdpDialDiscovery.probeLocation(
                rokuLocation, true, "uuid:roku:ecp:YK00AA123456", InetAddress.getLoopbackAddress()
        );

        assertNotNull(discovered);
        assertEquals(CastDeviceRegistry.Protocol.ROKU_ECP, discovered.protocol);
        assertEquals("roku-S0A1123456", discovered.deviceId);
        assertEquals("Living Room Roku", discovered.castDevice.getFriendlyName());
        assertEquals("Roku Ultra", discovered.castDevice.getModelName());
        CastDeviceRegistry.getInstance().registerDialOrRokuDevice(discovered);

        CountDownLatch connectedLatch = new CountDownLatch(1);
        CountDownLatch appLaunchedLatch = new CountDownLatch(1);
        CountDownLatch mediaLoadedLatch = new CountDownLatch(1);
        CountDownLatch mediaPausedLatch = new CountDownLatch(1);

        AtomicReference<ApplicationMetadata> launchedMeta = new AtomicReference<>();
        List<JSONObject> mediaStatuses = new ArrayList<>();

        CastReceiverBackend.Callback cb = new CastReceiverBackend.Callback() {
            @Override
            public void onConnected(int statusCode) {
                if (statusCode == CastStatusCodes.SUCCESS) connectedLatch.countDown();
            }

            @Override
            public void onDisconnected(int statusCode) {}

            @Override
            public void onApplicationConnectionSuccess(ApplicationMetadata metadata, String applicationStatus, String sessionId, boolean wasLaunched) {
                launchedMeta.set(metadata);
                appLaunchedLatch.countDown();
            }

            @Override
            public void onApplicationConnectionFailure(int statusCode) {}

            @Override
            public void onApplicationDisconnected(int statusCode) {}

            @Override
            public void onApplicationStatusChanged(ApplicationStatus status) {}

            @Override
            public void onDeviceStatusChanged(CastDeviceStatus status) {}

            @Override
            public void onTextMessageReceived(String namespace, String message) {
                if (CastAppIdMapper.NAMESPACE_MEDIA.equals(namespace)) {
                    try {
                        JSONObject obj = new JSONObject(message);
                        mediaStatuses.add(obj);
                        JSONArray arr = obj.optJSONArray("status");
                        if (arr != null && arr.length() > 0) {
                            String state = arr.getJSONObject(0).optString("playerState");
                            if ("PLAYING".equals(state)) mediaLoadedLatch.countDown();
                            if ("PAUSED".equals(state)) mediaPausedLatch.countDown();
                        }
                    } catch (Exception ignored) {
                    }
                }
            }

            @Override
            public void onBinaryMessageReceived(String namespace, byte[] payload) {}

            @Override
            public void onSendMessageSuccess(String namespace, long requestId) {}

            @Override
            public void onSendMessageFailure(String namespace, long requestId, int statusCode) {}
        };

        RokuDialReceiverBackend backend = new RokuDialReceiverBackend(discovered, "org.microg.test", cb);
        backend.connect();
        assertTrue(connectedLatch.await(3, TimeUnit.SECONDS));

        // Launch Crunchyroll (78575151 -> Roku channel 2595)
        backend.launchApplication("78575151", new LaunchOptions());
        assertTrue(appLaunchedLatch.await(3, TimeUnit.SECONDS));
        assertNotNull(launchedMeta.get());
        assertEquals("Crunchyroll", launchedMeta.get().getName());
        assertTrue(receivedHttpRequests.stream().anyMatch(r -> r.startsWith("POST /launch/2595")));

        // Send Default Media Receiver LOAD command -> launches stream URL & emits MEDIA_STATUS PLAYING
        JSONObject loadCmd = new JSONObject()
                .put("type", "LOAD")
                .put("requestId", 101L)
                .put("autoplay", true)
                .put("media", new JSONObject()
                        .put("contentId", "https://video.example.org/movie.mp4")
                        .put("contentType", "video/mp4"));
        backend.sendMessage(CastAppIdMapper.NAMESPACE_MEDIA, loadCmd.toString(), 101L);
        assertTrue(mediaLoadedLatch.await(3, TimeUnit.SECONDS));

        // Pause -> emits /keypress/Play on Roku ECP & MEDIA_STATUS PAUSED
        JSONObject pauseCmd = new JSONObject()
                .put("type", "PAUSE")
                .put("requestId", 102L)
                .put("mediaSessionId", 1);
        backend.sendMessage(CastAppIdMapper.NAMESPACE_MEDIA, pauseCmd.toString(), 102L);
        assertTrue(mediaPausedLatch.await(3, TimeUnit.SECONDS));
        assertTrue(receivedHttpRequests.stream().anyMatch(r -> r.startsWith("POST /keypress/Play")));

        backend.disconnect();
    }

    @Test
    public void testSamsungTizenDialLaunchMdxScreenIdAndStop() throws Exception {
        String dialLocation = "http://127.0.0.1:" + serverPort + "/dd.xml";
        CastDeviceRegistry.DiscoveredDevice tizen = SsdpDialDiscovery.probeLocation(
                dialLocation, false, "uuid:0f9ec4a0-1122-3344-5566-778899aabbcc", InetAddress.getLoopbackAddress()
        );

        assertNotNull(tizen);
        assertEquals(CastDeviceRegistry.Protocol.DIAL, tizen.protocol);
        assertEquals("Samsung QN90C Tizen TV", tizen.castDevice.getFriendlyName());

        CountDownLatch launchedLatch = new CountDownLatch(1);
        CountDownLatch mdxReplyLatch = new CountDownLatch(1);
        CountDownLatch stoppedLatch = new CountDownLatch(1);
        AtomicReference<String> mdxPayload = new AtomicReference<>();

        RokuDialReceiverBackend backend = new RokuDialReceiverBackend(tizen, "com.google.android.youtube", new CastReceiverBackend.Callback() {
            @Override public void onConnected(int statusCode) {}
            @Override public void onDisconnected(int statusCode) {}
            @Override public void onApplicationConnectionSuccess(ApplicationMetadata metadata, String applicationStatus, String sessionId, boolean wasLaunched) {
                launchedLatch.countDown();
            }
            @Override public void onApplicationConnectionFailure(int statusCode) {}
            @Override public void onApplicationDisconnected(int statusCode) {
                stoppedLatch.countDown();
            }
            @Override public void onApplicationStatusChanged(ApplicationStatus status) {}
            @Override public void onDeviceStatusChanged(CastDeviceStatus status) {}
            @Override public void onTextMessageReceived(String namespace, String message) {
                if (CastAppIdMapper.NAMESPACE_MDX.equals(namespace)) {
                    mdxPayload.set(message);
                    mdxReplyLatch.countDown();
                }
            }
            @Override public void onBinaryMessageReceived(String namespace, byte[] payload) {}
            @Override public void onSendMessageSuccess(String namespace, long requestId) {}
            @Override public void onSendMessageFailure(String namespace, long requestId, int statusCode) {}
        });

        // Launch YouTube (233637DE -> DIAL /ws/apps/YouTube)
        backend.launchApplication("233637DE", new LaunchOptions());
        assertTrue(launchedLatch.await(3, TimeUnit.SECONDS));
        assertTrue(receivedHttpRequests.stream().anyMatch(r -> r.startsWith("POST /ws/apps/YouTube")));

        // Query MDX screenId for YouTube pairing
        backend.sendMessage(CastAppIdMapper.NAMESPACE_MDX, "{\"type\":\"getMdxSessionStatus\"}", 5L);
        assertTrue(mdxReplyLatch.await(3, TimeUnit.SECONDS));
        JSONObject mdxJson = new JSONObject(mdxPayload.get());
        assertEquals("mdxSessionStatus", mdxJson.getString("type"));
        assertEquals("tizen-screen-9988", mdxJson.getJSONObject("data").getString("screenId"));

        // Stop session -> sends DELETE to DIAL instance URL /ws/apps/YouTube/run
        backend.stopApplication(null);
        assertTrue(stoppedLatch.await(3, TimeUnit.SECONDS));
        assertTrue(receivedHttpRequests.stream().anyMatch(r -> r.startsWith("DELETE /ws/apps/YouTube/run")));
        backend.disconnect();
    }

    @Test
    public void testConnectionlessCastDeviceControllerFlow() throws Exception {
        AtomicInteger connectCalls = new AtomicInteger(0);
        AtomicReference<String> lastSentNamespace = new AtomicReference<>();

        Bundle cxlessExtras = new Bundle();
        cxlessExtras.putLong("connectionless_client_record_id", 99L);

        final CastDeviceControllerImpl[] ctrlRef = new CastDeviceControllerImpl[1];
        CastReceiverBackend fakeBackend = new CastReceiverBackend() {
            @Override public void connect() {
                connectCalls.incrementAndGet();
                ctrlRef[0].onConnected(CastStatusCodes.SUCCESS);
            }
            @Override public void disconnect() {}
            @Override public void launchApplication(String applicationId, LaunchOptions launchOptions) {}
            @Override public void joinApplication(String applicationId, String sessionId, JoinOptions joinOptions) {}
            @Override public void leaveApplication() {}
            @Override public void stopApplication(String sessionId) {}
            @Override public void requestStatus() {}
            @Override public void setVolume(double volume) {}
            @Override public void setMute(boolean muted) {}
            @Override public void sendMessage(String namespace, String message, long requestId) {
                lastSentNamespace.set(namespace);
                ctrlRef[0].onSendMessageSuccess(namespace, requestId);
            }
            @Override public void registerNamespace(String namespace) {}
            @Override public void unregisterNamespace(String namespace) {}
        };

        CastDeviceControllerImpl controller = new CastDeviceControllerImpl(null, "com.netflix.mediaclient", cxlessExtras, fakeBackend);
        ctrlRef[0] = controller;

        // Connectionless client must NOT auto-connect before registerListener() + connect()
        assertEquals(0, connectCalls.get());

        AtomicInteger connectedResult = new AtomicInteger(-1);
        AtomicReference<String> ackNamespace = new AtomicReference<>();
        AtomicReference<Long> ackReqId = new AtomicReference<>(0L);

        ICastDeviceControllerListener stubListener = new ICastDeviceControllerListener() {
            @Override public void onDisconnected(int statusCode) {}
            @Override public void onApplicationConnectionSuccess(ApplicationMetadata applicationMetadata, String applicationStatus, String sessionId, boolean wasLaunched) {}
            @Override public void onApplicationConnectionFailure(int statusCode) {}
            @Override public void onStatusReceived(String status, double volume, boolean isMute) {}
            @Override public void onTextMessageReceived(String namespace, String message) {}
            @Override public void onBinaryMessageReceived(String namespace, byte[] data) {}
            @Override public void onApplicationDisconnectFailed(int statusCode) {}
            @Override public void onStopApplicationFailed(int statusCode) {}
            @Override public void onApplicationDisconnected(int statusCode) {}
            @Override public void onSendMessageFailure(String namespace, long requestId, int statusCode) {}
            @Override public void onSendMessageSuccess(String namespace, long requestId) {
                ackNamespace.set(namespace);
                ackReqId.set(requestId);
            }
            @Override public void onApplicationStatusChanged(ApplicationStatus applicationStatus) {}
            @Override public void onDeviceStatusChanged(CastDeviceStatus deviceStatus) {}
            @Override public void onConnectedWithResult(int statusCode) {
                connectedResult.set(statusCode);
            }
            @Override public void onConnectionSuspended(int cause) {}
            @Override public IBinder asBinder() { return null; }
        };

        controller.registerListener(stubListener);
        controller.connect();
        assertEquals(1, connectCalls.get());
        assertEquals(CastStatusCodes.SUCCESS, connectedResult.get());

        controller.sendMessage("urn:x-cast:com.netflix.cast.events", "{\"ping\":1}", 77L);
        assertEquals("urn:x-cast:com.netflix.cast.events", lastSentNamespace.get());
        assertEquals("urn:x-cast:com.netflix.cast.events", ackNamespace.get());
        assertEquals(Long.valueOf(77L), ackReqId.get());
    }
}
