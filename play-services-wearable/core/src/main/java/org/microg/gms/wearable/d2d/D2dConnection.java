/*
 * SPDX-FileCopyrightText: 2020 Google LLC
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 *
 * Wire protocol adapted from google/ukey2 D2DCryptoOps/D2DConnectionContextV1,
 * commit 428e5c534a0fbd45fcfa1914f402b7cfd5c872f5 (Apache-2.0).
 */
package org.microg.gms.wearable.d2d;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Full-duplex D2D v1 SecureMessage records. Does not include a transport length prefix.
 * Each direction begins at sequence 1. Failed records do not advance receive state.
 * Callers must close the underlying transport on decoding failure, not skip arbitrary records.
 */
public final class D2dConnection implements AutoCloseable {
    public static final int MAX_PAYLOAD_LENGTH = 1024 * 1024;
    public static final int MAX_RECORD_LENGTH = MAX_PAYLOAD_LENGTH + 1024;

    private final byte[] encodeEncryption;
    private final byte[] encodeSignature;
    private final byte[] decodeEncryption;
    private final byte[] decodeSignature;
    private final SecureRandom random;
    private int encodeSequence;
    private int decodeSequence;
    private boolean closed;

    D2dConnection(byte[] encodeKey, byte[] decodeKey) throws GeneralSecurityException {
        this(encodeKey, decodeKey, new SecureRandom());
    }

    D2dConnection(byte[] encodeKey, byte[] decodeKey, SecureRandom random) throws GeneralSecurityException {
        this.random = random;
        if (encodeKey.length != 32 || decodeKey.length != 32) throw new IllegalArgumentException("Keys must be 32 bytes");
        encodeEncryption = D2dCrypto.messageKey(encodeKey, "ENC:2");
        encodeSignature = D2dCrypto.messageKey(encodeKey, "SIG:1");
        decodeEncryption = D2dCrypto.messageKey(decodeKey, "ENC:2");
        decodeSignature = D2dCrypto.messageKey(decodeKey, "SIG:1");
    }

    /** Encrypts and authenticates one application payload. Returns one serialized SecureMessage. */
    public synchronized byte[] encode(byte[] payload) throws GeneralSecurityException {
        requireOpen();
        if (payload == null || payload.length > MAX_PAYLOAD_LENGTH) throw new GeneralSecurityException("Payload too large");
        if (encodeSequence == Integer.MAX_VALUE) throw new GeneralSecurityException("Rekey required");
        int next = encodeSequence + 1;
        byte[] plain = Proto.message().bytes(1, payload).number(2, next).encode();
        byte[] iv = new byte[16];
        random.nextBytes(iv);
        byte[] body;
        try {
            body = D2dCrypto.crypt(true, encodeEncryption, iv, plain);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
        byte[] metadata = Proto.message().number(1, 13).number(2, 1).encode();
        byte[] header = Proto.message().number(1, 1).number(2, 2).bytes(5, iv).bytes(6, metadata).encode();
        byte[] signed = Proto.message().bytes(1, header).bytes(2, body).encode();
        byte[] message = Proto.message().bytes(1, signed).bytes(2, D2dCrypto.hmac(encodeSignature, signed)).encode();
        encodeSequence = next;
        return message;
    }

    /** Verifies the original signed bytes before decrypting or inspecting authenticated fields. */
    public synchronized byte[] decode(byte[] record) throws GeneralSecurityException {
        requireOpen();
        if (decodeSequence == Integer.MAX_VALUE) throw new GeneralSecurityException("Rekey required");
        Proto message = Proto.parse(record, MAX_RECORD_LENGTH);
        byte[] signed = message.bytes(1);
        byte[] signature = message.bytes(2);
        if (signature.length != 32 || !MessageDigest.isEqual(signature, D2dCrypto.hmac(decodeSignature, signed))) {
            throw new GeneralSecurityException("SecureMessage authentication failed");
        }
        Proto headerAndBody = Proto.parse(signed, MAX_RECORD_LENGTH);
        Proto header = Proto.parse(headerAndBody.bytes(1), 1024);
        if (header.number(1) != 1 || header.number(2) != 2 || header.numberOr(7, 0) != 0) {
            throw new GeneralSecurityException("Unsupported SecureMessage header");
        }
        // D2D v1 does not negotiate key IDs or external associated data.
        if ((header.has(3) && header.bytes(3).length != 0) || (header.has(4) && header.bytes(4).length != 0)) {
            throw new GeneralSecurityException("Unexpected key identifier");
        }
        Proto metadata = Proto.parse(header.bytes(6), 1024);
        long version = metadata.numberOr(2, 0);
        if (metadata.number(1) != 13 || version < 0 || version > 1) {
            throw new GeneralSecurityException("Unsupported D2D metadata");
        }
        byte[] iv = header.bytes(5);
        byte[] ciphertext = headerAndBody.bytes(2);
        if (iv.length != 16 || ciphertext.length == 0 || ciphertext.length % 16 != 0) {
            throw new GeneralSecurityException("Invalid ciphertext length");
        }
        byte[] plain = D2dCrypto.crypt(false, decodeEncryption, iv, ciphertext);
        try {
            Proto payload = Proto.parse(plain, MAX_PAYLOAD_LENGTH + 32);
            if (payload.number(2) != decodeSequence + 1L) throw new GeneralSecurityException("Unexpected D2D sequence");
            byte[] result = payload.bytes(1);
            if (result.length > MAX_PAYLOAD_LENGTH) throw new GeneralSecurityException("Payload too large");
            decodeSequence++;
            return result;
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Connection closed");
    }

    /** Erases the cached symmetric keys. The caller owns and closes the underlying transport. */
    @Override
    public synchronized void close() {
        closed = true;
        Arrays.fill(encodeEncryption, (byte) 0);
        Arrays.fill(encodeSignature, (byte) 0);
        Arrays.fill(decodeEncryption, (byte) 0);
        Arrays.fill(decodeSignature, (byte) 0);
    }
}
