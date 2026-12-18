/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import androidx.annotation.NonNull;

import java.nio.charset.StandardCharsets;

public final class ConnectionInfo {
    private final String endpointName;
    private final String authenticationDigits;
    private final String authenticationToken;
    private final byte[] rawAuthenticationToken;
    private final boolean isIncomingConnection;
    private final boolean isConnectionVerified;
    private final byte[] endpointInfo;

    public ConnectionInfo(
            @NonNull String endpointName,
            @NonNull String authenticationDigits,
            @NonNull String authenticationToken,
            @NonNull byte[] rawAuthenticationToken,
            boolean isIncomingConnection,
            boolean isConnectionVerified,
            @NonNull byte[] endpointInfo
    ) {
        this.endpointName = endpointName;
        this.authenticationDigits = authenticationDigits;
        this.authenticationToken = authenticationToken;
        this.rawAuthenticationToken = rawAuthenticationToken.clone();
        this.isIncomingConnection = isIncomingConnection;
        this.isConnectionVerified = isConnectionVerified;
        this.endpointInfo = endpointInfo.clone();
    }

    public ConnectionInfo(
            @NonNull String endpointName,
            @NonNull String authenticationToken,
            boolean isIncomingConnection
    ) {
        this(
                endpointName,
                authenticationToken,
                authenticationToken,
                authenticationToken.getBytes(StandardCharsets.UTF_8),
                isIncomingConnection,
                false,
                endpointName.getBytes(StandardCharsets.UTF_8)
        );
    }

    @NonNull
    public String getEndpointName() {
        return endpointName;
    }

    @NonNull
    public String getAuthenticationDigits() {
        return authenticationDigits;
    }

    @NonNull
    public String getAuthenticationToken() {
        return authenticationToken;
    }

    @NonNull
    public byte[] getRawAuthenticationToken() {
        return rawAuthenticationToken.clone();
    }

    public boolean isIncomingConnection() {
        return isIncomingConnection;
    }

    public boolean isConnectionVerified() {
        return isConnectionVerified;
    }

    @NonNull
    public byte[] getEndpointInfo() {
        return endpointInfo.clone();
    }
}
