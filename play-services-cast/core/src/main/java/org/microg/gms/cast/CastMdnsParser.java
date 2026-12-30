/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import com.google.android.gms.cast.CastDevice;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

public final class CastMdnsParser {
    public static final int DEFAULT_CAPABILITIES =
            CastDevice.CAPABILITY_VIDEO_OUT | CastDevice.CAPABILITY_AUDIO_OUT;

    private CastMdnsParser() {
    }

    public static CastDevice parse(String serviceName, InetAddress host, int port, Map<String, byte[]> attributes) {
        if (host == null || attributes == null) {
            return null;
        }
        String rawId = readUtf8(attributes.get("id"));
        if (rawId == null || rawId.trim().isEmpty()) {
            if (serviceName == null || serviceName.trim().isEmpty()) {
                return null;
            }
            rawId = serviceName.trim();
        }
        String id = rawId.trim();
        String deviceVersion = readUtf8OrDefault(attributes.get("ve"), "05");
        String friendlyName = readUtf8(attributes.get("fn"));
        if (friendlyName == null || friendlyName.trim().isEmpty()) {
            friendlyName = serviceName != null && !serviceName.trim().isEmpty() ? serviceName.trim() : "Cast Device";
        }
        String modelName = readUtf8OrDefault(attributes.get("md"), "Chromecast");
        String iconPath = readUtf8OrDefault(attributes.get("ic"), "/setup/icon.png");
        int status = parseIntOrDefault(readUtf8(attributes.get("st")), 0);
        int capabilities = parseIntOrDefault(readUtf8(attributes.get("ca")), DEFAULT_CAPABILITIES);
        if (capabilities <= 0) {
            capabilities = DEFAULT_CAPABILITIES;
        }
        String statusText = readUtf8(attributes.get("rs"));
        int resolvedPort = port > 0 ? port : 8009;

        CastDevice device = new CastDevice(
                id,
                serviceName,
                host,
                resolvedPort,
                deviceVersion,
                friendlyName,
                modelName,
                iconPath,
                status,
                capabilities
        );
        if (statusText != null && !statusText.isEmpty()) {
            device.setStatusText(statusText);
        }
        return device;
    }

    private static String readUtf8(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String readUtf8OrDefault(byte[] bytes, String fallback) {
        String val = readUtf8(bytes);
        return (val != null && !val.isEmpty()) ? val : fallback;
    }

    private static int parseIntOrDefault(String value, int fallback) {
        if (value == null || value.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
