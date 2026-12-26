/*
 * SPDX-FileCopyrightText: 2020 Google LLC
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from google/ukey2 Ukey2Handshake, commit
 * 428e5c534a0fbd45fcfa1914f402b7cfd5c872f5 (Apache-2.0).
 */
package org.microg.gms.wearable.d2d;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.Arrays;

/** Internal shared state machine. Instances are single-session, not thread safe. */
final class Ukey2Handshake {
    static final String NEXT_PROTOCOL = "AES_256_CBC-HMAC_SHA256";
    static final int MAX_MESSAGE_LENGTH = 65536;
    private enum State { START, WAITING, COMPLETE, VERIFICATION, USED, FAILED }

    private final boolean server;
    private final SecureRandom random;
    private KeyPair keys;
    private State state = State.START;
    private byte[] first;
    private byte[] second;
    private byte[] finished;
    private byte[] commitment;
    private byte[] shared;

    Ukey2Handshake(boolean server, SecureRandom random) throws GeneralSecurityException {
        this(server, random, D2dCrypto.generateKeyPair(random));
    }

    Ukey2Handshake(boolean server, SecureRandom random, KeyPair keys) {
        this.server = server;
        this.random = random;
        this.keys = keys;
    }

    byte[] createClientInit() throws GeneralSecurityException {
        require(false, State.START);
        try {
            finished = wrap(4, Proto.message().bytes(1, D2dCrypto.publicKey(keys.getPublic())).encode());
            byte[] offer = Proto.message().number(1, 100)
                    .bytes(2, D2dCrypto.hash("SHA-512", finished)).encode();
            first = wrap(2, Proto.message().number(1, 1).bytes(2, nonce()).bytes(3, offer)
                    .bytes(4, D2dCrypto.utf8(NEXT_PROTOCOL)).encode());
            state = State.WAITING;
            return first.clone();
        } catch (GeneralSecurityException e) {
            fail();
            throw e;
        }
    }

    byte[] acceptClientInit(byte[] message) throws GeneralSecurityException {
        require(true, State.START);
        try {
            Proto init = unwrap(message, 2);
            validateInit(init);
            if (!Arrays.equals(init.bytes(4), D2dCrypto.utf8(NEXT_PROTOCOL))) {
                throw new GeneralSecurityException("Unsupported next protocol");
            }
            for (byte[] encoded : init.repeatedBytes(3)) {
                Proto offer = Proto.parse(encoded, MAX_MESSAGE_LENGTH);
                long cipher = offer.number(1);
                byte[] offeredCommitment = offer.bytes(2);
                if (cipher == 100 && commitment == null) {
                    if (offeredCommitment.length != 64) throw new GeneralSecurityException("Invalid commitment length");
                    commitment = offeredCommitment;
                }
            }
            if (commitment == null) throw new GeneralSecurityException("P-256 commitment required");
            first = message.clone();
            second = wrap(3, Proto.message().number(1, 1).bytes(2, nonce()).number(3, 100)
                    .bytes(4, D2dCrypto.publicKey(keys.getPublic())).encode());
            state = State.WAITING;
            return second.clone();
        } catch (GeneralSecurityException e) {
            fail();
            throw e;
        }
    }

    byte[] acceptServerInit(byte[] message) throws GeneralSecurityException {
        require(false, State.WAITING);
        try {
            Proto init = unwrap(message, 3);
            validateInit(init);
            if (init.number(3) != 100) throw new GeneralSecurityException("Unsupported handshake cipher");
            PublicKey peer = D2dCrypto.parsePublicKey(init.bytes(4));
            second = message.clone();
            shared = D2dCrypto.sharedSecret(keys.getPrivate(), peer);
            keys = null;
            state = State.COMPLETE;
            byte[] result = finished;
            finished = null;
            return result;
        } catch (GeneralSecurityException e) {
            fail();
            throw e;
        }
    }

    void acceptClientFinished(byte[] message) throws GeneralSecurityException {
        require(true, State.WAITING);
        try {
            Proto finish = unwrap(message, 4);
            if (!MessageDigest.isEqual(commitment, D2dCrypto.hash("SHA-512", message))) {
                throw new GeneralSecurityException("Client commitment mismatch");
            }
            PublicKey peer = D2dCrypto.parsePublicKey(finish.bytes(1));
            shared = D2dCrypto.sharedSecret(keys.getPrivate(), peer);
            keys = null;
            commitment = null;
            state = State.COMPLETE;
        } catch (GeneralSecurityException e) {
            fail();
            throw e;
        }
    }

    byte[] getVerificationString(int length) throws GeneralSecurityException {
        if (state != State.COMPLETE && state != State.VERIFICATION) throw new IllegalStateException("Handshake incomplete");
        if (length < 1 || length > 32) throw new IllegalArgumentException("Verification length must be 1..32");
        byte[] full = D2dCrypto.hkdf(shared, D2dCrypto.utf8("UKEY2 v1 auth"), D2dCrypto.concat(first, second));
        state = State.VERIFICATION;
        byte[] result = Arrays.copyOf(full, length);
        Arrays.fill(full, (byte) 0);
        return result;
    }

    D2dConnection completeVerifiedHandshake() throws GeneralSecurityException {
        if (state != State.VERIFICATION) throw new IllegalStateException("Verification string must be checked first");
        return releaseConnection();
    }

    D2dConnection completeUnverifiedHandshake() throws GeneralSecurityException {
        if (state != State.COMPLETE) throw new IllegalStateException("Handshake incomplete");
        return releaseConnection();
    }

    private D2dConnection releaseConnection() throws GeneralSecurityException {
        byte[] next = null;
        byte[] clientKey = null;
        byte[] serverKey = null;
        try {
            next = D2dCrypto.hkdf(shared, D2dCrypto.utf8("UKEY2 v1 next"), D2dCrypto.concat(first, second));
            byte[] salt = D2dCrypto.hash("SHA-256", D2dCrypto.utf8("D2D"));
            clientKey = D2dCrypto.hkdf(next, salt, D2dCrypto.utf8("client"));
            serverKey = D2dCrypto.hkdf(next, salt, D2dCrypto.utf8("server"));
            D2dConnection connection = new D2dConnection(server ? serverKey : clientKey, server ? clientKey : serverKey);
            state = State.USED;
            return connection;
        } catch (GeneralSecurityException e) {
            state = State.FAILED;
            throw e;
        } finally {
            if (next != null) Arrays.fill(next, (byte) 0);
            if (clientKey != null) Arrays.fill(clientKey, (byte) 0);
            if (serverKey != null) Arrays.fill(serverKey, (byte) 0);
            clear();
        }
    }

    private void require(boolean expectedServer, State expected) {
        if (server != expectedServer || state != expected) {
            fail();
            throw new IllegalStateException("Unexpected handshake state");
        }
    }

    private void fail() {
        state = State.FAILED;
        clear();
    }

    private void clear() {
        keys = null;
        if (shared != null) Arrays.fill(shared, (byte) 0);
        shared = null;
        first = null;
        second = null;
        finished = null;
        commitment = null;
    }

    private byte[] nonce() {
        byte[] result = new byte[32];
        random.nextBytes(result);
        return result;
    }

    private static void validateInit(Proto init) throws GeneralSecurityException {
        if (init.number(1) != 1) throw new GeneralSecurityException("Unsupported UKEY2 version");
        if (init.bytes(2).length != 32) throw new GeneralSecurityException("Invalid UKEY2 nonce length");
    }

    private static Proto unwrap(byte[] message, int type) throws GeneralSecurityException {
        Proto wrapper = Proto.parse(message, MAX_MESSAGE_LENGTH);
        if (wrapper.number(1) != type) throw new GeneralSecurityException("Unexpected UKEY2 message type");
        return Proto.parse(wrapper.bytes(2), MAX_MESSAGE_LENGTH);
    }

    static byte[] wrap(int type, byte[] message) {
        return Proto.message().number(1, type).bytes(2, message).encode();
    }
}
