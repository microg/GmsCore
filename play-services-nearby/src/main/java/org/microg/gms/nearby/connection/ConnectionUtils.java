/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.connection;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class ConnectionUtils {
    public static final String MDNS_SERVICE_TYPE = "_FC9F5ED42C8A._tcp.";

    private ConnectionUtils() {
    }

    public static UUID serviceUuid(String serviceId) {
        String id = serviceId == null ? "" : serviceId;
        return UUID.nameUUIDFromBytes(("microg-nearby:" + id).getBytes(StandardCharsets.UTF_8));
    }

    public static String mdnsServiceName(String endpointName, String serviceId) {
        String name = endpointName == null ? "" : endpointName.trim();
        if (name.isEmpty()) name = "microg";
        if (name.length() > 32) name = name.substring(0, 32);
        return name.replace('.', '-') + "." + MDNS_SERVICE_TYPE;
    }
}
