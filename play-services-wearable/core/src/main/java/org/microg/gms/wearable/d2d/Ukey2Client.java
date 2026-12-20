/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable.d2d;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;

/**
 * Single-use UKEY2 P256_SHA512 Client peer. Not thread safe.
 * Transport framing and out-of-band authentication belong to the caller.
 */
public final class Ukey2Client {
    private final Ukey2Handshake handshake;

    public Ukey2Client() throws GeneralSecurityException {
        handshake = new Ukey2Handshake(false, new SecureRandom());
    }

    /** Returns message 1, with no stream length prefix. May be called only once. */
    public byte[] createClientInit() throws GeneralSecurityException {
        return handshake.createClientInit();
    }

    /** Accepts message 2 and returns the committed message 3 bytes. */
    public byte[] acceptServerInit(byte[] serverInit) throws GeneralSecurityException {
        return handshake.acceptServerInit(serverInit);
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
}
