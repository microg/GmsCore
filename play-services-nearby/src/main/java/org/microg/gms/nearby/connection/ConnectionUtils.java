/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.connection;

import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ConnectionUtils {
    public static final String MDNS_SERVICE_TYPE = "_FC9F5ED42C8A._tcp.";
    public static final long DISCOVERY_DEDUP_WINDOW_MS = 3000;

    private ConnectionUtils() {
    }

    public static UUID serviceUuid(String serviceId) {
        String id = serviceId == null ? "" : serviceId;
        return UUID.nameUUIDFromBytes(("microg-nearby:" + id).getBytes(StandardCharsets.UTF_8));
    }

    public static String mdnsServiceName(String endpointName, String serviceId) {
        String name = endpointName == null ? "" : endpointName.trim();
        if (name.isEmpty()) name = "microg";
        String clean = name.replace('.', '-').replaceAll("[^A-Za-z0-9-]", "-");
        if (clean.length() > 24) clean = clean.substring(0, 24);
        String hash = serviceUuid(serviceId).toString().substring(0, 8);
        return clean + "-" + hash + "." + MDNS_SERVICE_TYPE;
    }

    public static byte[] nameBytes(String endpointName) {
        String name = endpointName == null ? "" : endpointName.trim();
        if (name.isEmpty()) name = "microg";
        byte[] raw = name.getBytes(StandardCharsets.UTF_8);
        if (raw.length <= 10) return raw;
        byte[] out = new byte[10];
        System.arraycopy(raw, 0, out, 0, 10);
        return out;
    }

    public static String matchEndpointName(UUID expected, List<UUID> advertised, byte[] serviceData, String deviceName, String address) {
        if (expected == null || advertised == null || !advertised.contains(expected)) return null;
        if (serviceData != null && serviceData.length > 0) return new String(serviceData, StandardCharsets.UTF_8);
        if (deviceName != null) return deviceName;
        return address;
    }

    public static DiscoveredEndpointInfo matchEndpoint(UUID expected, List<UUID> advertised, byte[] serviceData, String deviceName, String serviceId) {
        String name = matchEndpointName(expected, advertised, serviceData, deviceName, null);
        if (name == null) return null;
        return new DiscoveredEndpointInfo(serviceId, name);
    }

    public static boolean shouldDeliver(Map<String, Long> seen, String endpointId, long nowMs) {
        if (endpointId == null) return false;
        Long last = seen.get(endpointId);
        if (last != null && nowMs - last < DISCOVERY_DEDUP_WINDOW_MS) return false;
        seen.put(endpointId, nowMs);
        if (seen.size() > 200) seen.clear();
        return true;
    }
}
