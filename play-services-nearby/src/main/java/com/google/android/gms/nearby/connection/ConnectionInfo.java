/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public class ConnectionInfo {
    private final String endpointName;
    private final String authenticationToken;
    private final byte[] endpointInfo;
    private final boolean isIncomingConnection;

    @Deprecated
    public ConnectionInfo(String endpointName, String authenticationToken, boolean isIncomingConnection) {
        this.endpointName = endpointName == null ? "" : endpointName;
        this.authenticationToken = authenticationToken == null ? "" : authenticationToken;
        this.endpointInfo = this.endpointName.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        this.isIncomingConnection = isIncomingConnection;
    }

    public String getEndpointName() {
        return endpointName;
    }

    @Deprecated
    public String getAuthenticationToken() {
        return authenticationToken;
    }

    public String getAuthenticationDigits() {
        if (authenticationToken.length() >= 4) return authenticationToken.substring(0, 4);
        return authenticationToken;
    }

    public int getAuthenticationStatus() {
        return 0;
    }

    public byte[] getEndpointInfo() {
        return endpointInfo.clone();
    }

    public byte[] getRawAuthenticationToken() {
        return authenticationToken.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Deprecated
    public boolean isConnectionVerified() {
        return false;
    }

    public boolean isIncomingConnection() {
        return isIncomingConnection;
    }
}
