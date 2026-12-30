/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import android.util.Log;

import com.google.android.gms.cast.CastDevice;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

public class SsdpDialDiscovery {
    private static final String TAG = "GmsCastSsdpDial";

    public static final String SSDP_MULTICAST_ADDRESS = "239.255.255.250";
    public static final int SSDP_PORT = 1900;
    public static final String ST_DIAL = "urn:dial-multiscreen-org:service:dial:1";
    public static final String ST_ROKU_ECP = "roku:ecp";

    private static final int SOCKET_READ_WINDOW_MS = 2500;
    private static final int HTTP_TIMEOUT_MS = 3000;
    private static final long RESCAN_INTERVAL_SECONDS = 15L;

    private final CastDeviceRegistry registry;
    private ScheduledExecutorService scheduler;
    private ExecutorService probeExecutor;
    private ScheduledFuture<?> scanTask;
    private volatile boolean running;

    public SsdpDialDiscovery() {
        this(CastDeviceRegistry.getInstance());
    }

    public SsdpDialDiscovery(CastDeviceRegistry registry) {
        this.registry = registry;
    }

    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "CastSsdpDialScanner");
            t.setDaemon(true);
            return t;
        });
        probeExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "CastSsdpDeviceProbe");
            t.setDaemon(true);
            return t;
        });
        scanTask = scheduler.scheduleWithFixedDelay(this::performScanCycle, 0L, RESCAN_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    public synchronized void stop() {
        running = false;
        if (scanTask != null) {
            scanTask.cancel(true);
            scanTask = null;
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        if (probeExecutor != null) {
            probeExecutor.shutdownNow();
            probeExecutor = null;
        }
    }

    private void performScanCycle() {
        if (!running) return;
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(0));
            socket.setSoTimeout(600);

            InetAddress group = InetAddress.getByName(SSDP_MULTICAST_ADDRESS);
            sendMSearch(socket, group, SSDP_PORT, ST_DIAL);
            sendMSearch(socket, group, SSDP_PORT, ST_ROKU_ECP);

            long deadline = System.currentTimeMillis() + SOCKET_READ_WINDOW_MS;
            byte[] buf = new byte[4096];
            while (running && System.currentTimeMillis() < deadline) {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(packet);
                    String rawResponse = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
                    InetAddress sender = packet.getAddress();
                    ExecutorService exec = this.probeExecutor;
                    if (exec != null && !exec.isShutdown()) {
                        exec.execute(() -> handleSsdpPacket(rawResponse, sender));
                    }
                } catch (SocketTimeoutException ignored) {
                    // Continue waiting until the read window closes.
                }
            }
        } catch (Exception e) {
            if (running) {
                Log.d(TAG, "SSDP M-SEARCH cycle failed: " + e.getMessage());
            }
        } finally {
            if (socket != null) {
                socket.close();
            }
        }
    }

    public static String buildMSearchRequest(String hostHeader, String searchTarget) {
        return "M-SEARCH * HTTP/1.1\r\n"
                + "HOST: " + hostHeader + "\r\n"
                + "MAN: \"ssdp:discover\"\r\n"
                + "MX: 2\r\n"
                + "ST: " + searchTarget + "\r\n"
                + "\r\n";
    }

    private void sendMSearch(DatagramSocket socket, InetAddress address, int port, String searchTarget) throws IOException {
        byte[] payload = buildMSearchRequest(SSDP_MULTICAST_ADDRESS + ":" + SSDP_PORT, searchTarget)
                .getBytes(StandardCharsets.UTF_8);
        DatagramPacket packet = new DatagramPacket(payload, payload.length, address, port);
        socket.send(packet);
    }

    public static Map<String, String> parseSsdpHeaders(String rawPacket) {
        if (rawPacket == null || rawPacket.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> headers = new HashMap<>();
        String[] lines = rawPacket.split("\r?\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            int colon = line.indexOf(':');
            if (colon > 0) {
                String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                headers.put(key, value);
            }
        }
        return headers;
    }

    private void handleSsdpPacket(String rawResponse, InetAddress fallbackAddress) {
        Map<String, String> headers = parseSsdpHeaders(rawResponse);
        String location = headers.get("location");
        if (location == null || location.isEmpty()) {
            return;
        }
        String stVal = headers.get("st");
        String st = stVal != null ? stVal : "";
        String usnVal = headers.get("usn");
        String usn = usnVal != null ? usnVal : "";
        String serverVal = headers.get("server");
        String server = serverVal != null ? serverVal : "";

        boolean isRoku = ST_ROKU_ECP.equalsIgnoreCase(st)
                || usn.toLowerCase(Locale.ROOT).contains("roku:ecp")
                || server.toLowerCase(Locale.ROOT).contains("roku");

        CastDeviceRegistry.DiscoveredDevice discovered = probeLocation(location, isRoku, usn, fallbackAddress);
        if (discovered != null) {
            registry.registerDialOrRokuDevice(discovered);
        }
    }

    public static CastDeviceRegistry.DiscoveredDevice probeLocation(
            String locationUrl,
            boolean isRokuHint,
            String usnHeader,
            InetAddress fallbackAddress) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(locationUrl);
            String hostStr = url.getHost();
            InetAddress hostAddr = (hostStr != null && !hostStr.isEmpty())
                    ? InetAddress.getByName(hostStr)
                    : fallbackAddress;
            if (hostAddr == null) {
                return null;
            }
            int port = url.getPort() > 0 ? url.getPort() : (url.getDefaultPort() > 0 ? url.getDefaultPort() : 8060);
            String originUrl = url.getProtocol() + "://" + hostStr + ":" + port;

            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(HTTP_TIMEOUT_MS);
            conn.setReadTimeout(HTTP_TIMEOUT_MS);
            conn.setRequestMethod("GET");

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }
            String appUrlHeader = conn.getHeaderField("Application-URL");
            if (appUrlHeader == null) {
                appUrlHeader = conn.getHeaderField("application-url");
            }
            byte[] xmlBytes = readAllBytes(conn.getInputStream());
            String xml = new String(xmlBytes, StandardCharsets.UTF_8);

            boolean isRoku = isRokuHint || xml.toLowerCase(Locale.ROOT).contains("roku");
            if (isRoku) {
                // If location pointed to UPnP root description rather than /query/device-info, also check /query/device-info
                RokuDeviceInfo info = parseDeviceXml(xml, usnHeader, hostStr);
                if (!locationUrl.contains("/query/device-info")) {
                    RokuDeviceInfo ecpInfo = fetchRokuDeviceInfo(originUrl + "/query/device-info", info);
                    if (ecpInfo != null) {
                        info = ecpInfo;
                    }
                }
                String deviceId = "roku-" + sanitizeId(info.uniqueId);
                CastDevice castDevice = new CastDevice(
                        deviceId,
                        info.friendlyName,
                        hostAddr,
                        port,
                        info.softwareVersion,
                        info.friendlyName,
                        info.modelName,
                        null,
                        0,
                        CastMdnsParser.DEFAULT_CAPABILITIES
                );
                return new CastDeviceRegistry.DiscoveredDevice(
                        deviceId,
                        CastDeviceRegistry.Protocol.ROKU_ECP,
                        castDevice,
                        originUrl,
                        appUrlHeader,
                        locationUrl
                );
            }

            if (appUrlHeader == null || appUrlHeader.trim().isEmpty()) {
                // Standard DIAL servers must expose Application-URL; Samsung Tizen / Smart TVs sometimes serve /ws/apps
                if (xml.contains("dial-multiscreen-org") || xml.toLowerCase(Locale.ROOT).contains("samsung") || xml.toLowerCase(Locale.ROOT).contains("tizen")) {
                    appUrlHeader = originUrl + "/ws/apps";
                } else {
                    return null;
                }
            }

            RokuDeviceInfo dialInfo = parseDeviceXml(xml, usnHeader, hostStr);
            String deviceId = "dial-" + sanitizeId(dialInfo.uniqueId);
            CastDevice castDevice = new CastDevice(
                    deviceId,
                    dialInfo.friendlyName,
                    hostAddr,
                    port,
                    dialInfo.softwareVersion,
                    dialInfo.friendlyName,
                    dialInfo.modelName,
                    null,
                    0,
                    CastMdnsParser.DEFAULT_CAPABILITIES
            );
            return new CastDeviceRegistry.DiscoveredDevice(
                    deviceId,
                    CastDeviceRegistry.Protocol.DIAL,
                    castDevice,
                    null,
                    appUrlHeader,
                    locationUrl
            );
        } catch (Exception e) {
            Log.d(TAG, "Failed probing SSDP location " + locationUrl + ": " + e.getMessage());
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static RokuDeviceInfo fetchRokuDeviceInfo(String queryUrl, RokuDeviceInfo fallback) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(queryUrl).openConnection();
            conn.setConnectTimeout(HTTP_TIMEOUT_MS);
            conn.setReadTimeout(HTTP_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() == 200) {
                String xml = new String(readAllBytes(conn.getInputStream()), StandardCharsets.UTF_8);
                return parseDeviceXml(xml, fallback.uniqueId, fallback.friendlyName);
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return null;
    }

    public static final class RokuDeviceInfo {
        public final String uniqueId;
        public final String friendlyName;
        public final String modelName;
        public final String softwareVersion;

        public RokuDeviceInfo(String uniqueId, String friendlyName, String modelName, String softwareVersion) {
            this.uniqueId = uniqueId;
            this.friendlyName = friendlyName;
            this.modelName = modelName;
            this.softwareVersion = softwareVersion;
        }
    }

    public static RokuDeviceInfo parseDeviceXml(String xml, String usnFallback, String hostFallback) {
        String uid = null;
        String friendlyName = null;
        String modelName = null;
        String version = "1.0";

        if (xml != null && !xml.trim().isEmpty()) {
            try {
                DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
                dbf.setNamespaceAware(false);
                try {
                    dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                } catch (Exception ignored) {
                }
                DocumentBuilder db = dbf.newDocumentBuilder();
                Document doc = db.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
                Element root = doc.getDocumentElement();

                uid = firstTagText(root, "device-id", "serial-number", "UDN", "udn");
                friendlyName = firstTagText(root, "user-device-name", "friendly-device-name", "friendlyName", "default-device-name");
                modelName = firstTagText(root, "model-name", "modelName", "manufacturer");
                String parsedVer = firstTagText(root, "software-version", "softwareVersion");
                if (parsedVer != null && !parsedVer.isEmpty()) {
                    version = parsedVer;
                }
            } catch (Exception e) {
                Log.d(TAG, "XML parse fallback on device descriptor: " + e.getMessage());
            }
        }

        if (uid == null || uid.isEmpty()) {
            if (usnFallback != null && !usnFallback.isEmpty()) {
                uid = usnFallback;
            } else if (hostFallback != null && !hostFallback.isEmpty()) {
                uid = UUID.nameUUIDFromBytes(hostFallback.getBytes(StandardCharsets.UTF_8)).toString();
            } else {
                uid = UUID.randomUUID().toString();
            }
        }
        if (uid.toLowerCase(Locale.ROOT).startsWith("uuid:")) {
            uid = uid.substring(5);
        }
        int doubleColon = uid.indexOf("::");
        if (doubleColon > 0) {
            uid = uid.substring(0, doubleColon);
        }

        if (friendlyName == null || friendlyName.trim().isEmpty()) {
            friendlyName = (modelName != null && !modelName.trim().isEmpty())
                    ? modelName.trim()
                    : ("Smart TV (" + (hostFallback != null ? hostFallback : "LAN") + ")");
        }
        if (modelName == null || modelName.trim().isEmpty()) {
            modelName = "Smart TV";
        }
        return new RokuDeviceInfo(uid.trim(), friendlyName.trim(), modelName.trim(), version.trim());
    }

    private static String firstTagText(Element root, String... tagNames) {
        if (root == null || tagNames == null) return null;
        for (String tag : tagNames) {
            NodeList list = root.getElementsByTagName(tag);
            if (list != null && list.getLength() > 0 && list.item(0) != null) {
                String text = list.item(0).getTextContent();
                if (text != null && !text.trim().isEmpty()) {
                    return text.trim();
                }
            }
        }
        return null;
    }

    private static String sanitizeId(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "unknown";
        }
        return raw.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[2048];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }
}
