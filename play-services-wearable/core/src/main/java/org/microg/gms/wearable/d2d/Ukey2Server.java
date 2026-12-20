/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable.d2d;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;

/**
 * Single-use UKEY2 P256_SHA512 Server peer. Not thread safe.
 * Transport framing and out-of-band authentication belong to the caller.
 */
public final class Ukey2Server {
    private final Ukey2Handshake handshake;

    public Ukey2Server() throws GeneralSecurityException {
        handshake = new Ukey2Handshake(true, new SecureRandom());
    }

    /** Accepts message 1 and returns message 2, with no stream length prefix. */
    public byte[] acceptClientInit(byte[] clientInit) throws GeneralSecurityException {
        return handshake.acceptClientInit(clientInit);
    }

    /** Accepts and commitment-verifies the exact message 3 bytes. */
    public void acceptClientFinished(byte[] clientFinished) throws GeneralSecurityException {
        handshake.acceptClientFinished(clientFinished);
    }

    /** Returns 1..32 authentication bytes to verify using an authenticated out-of-band channel. */
    public byte[] getVerificationString(int length) throws GeneralSecurityException {
        return handshake.getVerificationString(length);
    }

    /**
     * Explicitly attests that the caller verified the authentication string, and consumes this
     * handshake. Merely receiving the peer's handshake-finished marker is not authentication.
     * Requires getVerificationString first. Do not call on rejection or verification failure.
     */
    public D2dConnection completeVerifiedHandshake() throws GeneralSecurityException {
        return handshake.completeVerifiedHandshake();
    }

    /** Stock direct-transfer compatibility only: encryption without peer authentication. */
    public D2dConnection completeUnverifiedHandshake() throws GeneralSecurityException {
        return handshake.completeUnverifiedHandshake();
    }
}
