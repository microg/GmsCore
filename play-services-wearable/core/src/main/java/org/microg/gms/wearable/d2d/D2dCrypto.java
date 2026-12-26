/*
 * SPDX-FileCopyrightText: 2020 Google LLC
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 *
 * Protocol/key schedule adapted from google/ukey2 commit
 * 428e5c534a0fbd45fcfa1914f402b7cfd5c872f5: EnrollmentCryptoOps,
 * D2DCryptoOps and securemessage/CryptoOps (Apache-2.0).
 */
package org.microg.gms.wearable.d2d;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class D2dCrypto {
    private D2dCrypto() {
    }

    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static byte[] hash(String algorithm, byte[] bytes) throws GeneralSecurityException {
        return MessageDigest.getInstance(algorithm).digest(bytes);
    }

    static byte[] hmac(byte[] key, byte[] input) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(input);
    }

    /** RFC5869 SHA-256, exactly one 32-byte output block as used by UKEY2. */
    static byte[] hkdf(byte[] input, byte[] salt, byte[] info) throws GeneralSecurityException {
        byte[] extracted = hmac(salt, input);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(extracted, "HmacSHA256"));
            mac.update(info);
            return mac.doFinal(new byte[]{1});
        } finally {
            Arrays.fill(extracted, (byte) 0);
        }
    }

    static byte[] messageKey(byte[] key, String purpose) throws GeneralSecurityException {
        // This salt is NOT SHA256("D2D"); that salt belongs to the directional key schedule.
        return hkdf(key, hash("SHA-256", utf8("SecureMessage")), utf8(purpose));
    }

    static byte[] crypt(boolean encrypt, byte[] key, byte[] iv, byte[] body) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(body);
    }

    static KeyPair generateKeyPair(SecureRandom random) throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"), random);
        return generator.generateKeyPair();
    }

    static byte[] publicKey(PublicKey key) {
        ECPoint point = ((ECPublicKey) key).getW();
        return Proto.message().number(1, 1).bytes(2, Proto.message()
                .bytes(1, point.getAffineX().toByteArray())
                .bytes(2, point.getAffineY().toByteArray()).encode()).encode();
    }

    static PublicKey parsePublicKey(byte[] encoded) throws GeneralSecurityException {
        Proto generic = Proto.parse(encoded, 256);
        if (generic.number(1) != 1 || generic.has(3) || generic.has(4)) {
            throw new GeneralSecurityException("Expected P-256 public key");
        }
        Proto point = Proto.parse(generic.bytes(2), 256);
        BigInteger x = coordinate(point.bytes(1));
        BigInteger y = coordinate(point.bytes(2));
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec spec = parameters.getParameterSpec(ECParameterSpec.class);
        BigInteger prime = ((ECFieldFp) spec.getCurve().getField()).getP();
        if (x.compareTo(prime) >= 0 || y.compareTo(prime) >= 0
                || !y.multiply(y).mod(prime).equals(x.multiply(x).multiply(x)
                .add(spec.getCurve().getA().multiply(x)).add(spec.getCurve().getB()).mod(prime))) {
            throw new GeneralSecurityException("Invalid P-256 public point");
        }
        // P-256 has cofactor one. A finite point on this curve is in the prime-order group.
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), spec));
    }

    private static BigInteger coordinate(byte[] encoded) throws GeneralSecurityException {
        if (encoded.length == 0 || encoded.length > 33) throw new GeneralSecurityException("Invalid coordinate length");
        BigInteger value = new BigInteger(encoded);
        if (value.signum() < 0 || value.bitLength() > 256) throw new GeneralSecurityException("Invalid coordinate");
        return value;
    }

    static byte[] sharedSecret(PrivateKey ours, PublicKey theirs) throws GeneralSecurityException {
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(ours);
        agreement.doPhase(theirs, true);
        byte[] raw = agreement.generateSecret();
        try {
            // EnrollmentCryptoOps.doKeyAgreement hashes the raw ECDH output before HKDF.
            return hash("SHA-256", raw);
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    static byte[] concat(byte[] first, byte[] second) {
        byte[] result = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }
}
