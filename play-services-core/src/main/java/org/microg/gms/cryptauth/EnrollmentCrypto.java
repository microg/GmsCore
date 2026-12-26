/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.cryptauth;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;

import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Pure JCA implementation of the CryptAuth v2 software-key enrollment primitives. */
public final class EnrollmentCrypto {
    private static final byte[] ENROLLMENT = "CryptAuth Enrollment".getBytes(StandardCharsets.UTF_8);
    private static final byte[] KEY_PROOF = "CryptAuth Key Proof".getBytes(StandardCharsets.UTF_8);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_PUBLIC_KEY_BYTES = 1024;

    private EnrollmentCrypto() {
    }

    public static KeyPair generateKeyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
        return generator.generateKeyPair();
    }

    /** Encodes GenericPublicKey { type: 1, ec_p256_public_key: { x: bytes, y: bytes } }. */
    public static byte[] encodePublicKey(PublicKey key) throws GeneralSecurityException {
        if (!(key instanceof ECPublicKey)) throw new InvalidKeyException("Expected P-256 public key");
        ECPublicKey ecKey = (ECPublicKey) key;
        requireP256(ecKey.getParams());
        validatePoint(ecKey.getW(), ecKey.getParams());
        // Stock enrollment uses jxst.d / jxub.c, not jxst.c: coordinates are
        // BigInteger.toByteArray() (signed, minimal), not fixed-width SEC1 points.
        ByteArrayOutputStream point = new ByteArrayOutputStream(70);
        writeBytes(point, 1, ecKey.getW().getAffineX().toByteArray());
        writeBytes(point, 2, ecKey.getW().getAffineY().toByteArray());
        ByteArrayOutputStream generic = new ByteArrayOutputStream(74);
        generic.write(8);
        generic.write(1);
        writeBytes(generic, 2, point.toByteArray());
        return generic.toByteArray();
    }

    /** Parses only the P-256 GenericPublicKey variant, validating the curve point before ECDH. */
    public static PublicKey decodePublicKey(byte[] encoded) throws GeneralSecurityException {
        if (encoded.length == 0 || encoded.length > MAX_PUBLIC_KEY_BYTES) {
            throw new InvalidKeySpecException("Invalid GenericPublicKey size");
        }
        ProtoReader reader = new ProtoReader(encoded, 0, encoded.length);
        long type = -1;
        ProtoReader point = null;
        while (reader.hasRemaining()) {
            int tag = reader.tag();
            if (tag == 8) type = reader.varint();
            else if (tag == 18) point = reader.message();
            else reader.skip(tag);
        }
        if (type != 1 || point == null) throw new InvalidKeySpecException("Expected P-256 GenericPublicKey");
        byte[] x = null;
        byte[] y = null;
        while (point.hasRemaining()) {
            int tag = point.tag();
            if (tag == 10) x = point.coordinate();
            else if (tag == 18) y = point.coordinate();
            else point.skip(tag);
        }
        if (x == null || y == null) throw new InvalidKeySpecException("Missing P-256 coordinate");
        ECParameterSpec parameters = p256();
        ECPoint coordinates = new ECPoint(new BigInteger(x), new BigInteger(y));
        validatePoint(coordinates, parameters);
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(coordinates, parameters));
    }

    public static PrivateKey decodePrivateKey(byte[] pkcs8) throws GeneralSecurityException {
        PrivateKey key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        requirePrivateP256(key);
        return key;
    }

    /**
     * Stock jxsq.a hashes the raw ECDH secret before ahre.e applies HKDF-SHA256.
     * The returned RAW128/RAW256 bytes are also the enrollment key_material:
     * ahrz.g returns them unchanged and ahrj copies them into the request.
     * There is no additional symmetric-key encryption or envelope at this layer.
     */
    public static byte[] deriveSymmetricKey(PrivateKey privateKey, byte[] serverPublicKey,
                                             String keyName, int bytes) throws GeneralSecurityException {
        requireSymmetricLength(bytes);
        requirePrivateP256(privateKey);
        PublicKey peer = decodePublicKey(serverPublicKey);
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(privateKey);
        agreement.doPhase(peer, true);
        byte[] secret = agreement.generateSecret();
        byte[] digest = null;
        try {
            digest = MessageDigest.getInstance("SHA-256").digest(secret);
            return hkdf(digest, ENROLLMENT, keyName.getBytes(StandardCharsets.UTF_8), bytes);
        } finally {
            Arrays.fill(secret, (byte) 0);
            if (digest != null) Arrays.fill(digest, (byte) 0);
        }
    }

    /** ahsb.a: derive a proof key of the same length as the raw key, then MAC the session. */
    public static byte[] symmetricProof(byte[] key, String keyName, byte[] session) throws GeneralSecurityException {
        requireSymmetricLength(key.length);
        byte[] proofKey = hkdf(key, KEY_PROOF, keyName.getBytes(StandardCharsets.UTF_8), key.length);
        try {
            return hmac(proofKey, session);
        } finally {
            Arrays.fill(proofKey, (byte) 0);
        }
    }

    /** ahsb.d: DER ECDSA/SHA-256 over UTF8("CryptAuth Key Proof") || session. */
    public static byte[] asymmetricProof(PrivateKey key, byte[] session) throws GeneralSecurityException {
        requirePrivateP256(key);
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(key, RANDOM);
        signature.update(KEY_PROOF);
        signature.update(session);
        return signature.sign();
    }

    public static byte[] createHandle(String keyName) {
        return createHandle(keyName, RANDOM);
    }

    static byte[] createHandle(String keyName, SecureRandom random) {
        if ("PublicKey".equals(keyName)) return "device_key".getBytes(StandardCharsets.UTF_8);
        byte[] handle = new byte[32];
        random.nextBytes(handle);
        if ("authzen".equals(keyName)) handle[0] &= 0x7f;
        return handle;
    }

    // All supported key/proof lengths fit in one SHA-256 HKDF expand block.
    private static byte[] hkdf(byte[] input, byte[] salt, byte[] info, int bytes) throws GeneralSecurityException {
        byte[] prk = hmac(salt, input);
        byte[] block = null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            mac.update(info);
            block = mac.doFinal(new byte[]{1});
            return Arrays.copyOf(block, bytes);
        } finally {
            Arrays.fill(prk, (byte) 0);
            if (block != null) Arrays.fill(block, (byte) 0);
        }
    }

    private static byte[] hmac(byte[] key, byte[] input) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(input);
    }

    private static void requireSymmetricLength(int bytes) throws InvalidKeyException {
        if (bytes != 16 && bytes != 32) throw new InvalidKeyException("Expected RAW128 or RAW256 key length");
    }

    private static ECParameterSpec p256() throws GeneralSecurityException {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        return parameters.getParameterSpec(ECParameterSpec.class);
    }

    private static void requirePrivateP256(PrivateKey key) throws GeneralSecurityException {
        if (!(key instanceof ECPrivateKey)) throw new InvalidKeyException("Expected P-256 private key");
        ECPrivateKey ecKey = (ECPrivateKey) key;
        requireP256(ecKey.getParams());
        if (ecKey.getS().signum() <= 0 || ecKey.getS().compareTo(ecKey.getParams().getOrder()) >= 0) {
            throw new InvalidKeyException("Invalid P-256 private scalar");
        }
    }

    private static void requireP256(ECParameterSpec parameters) throws GeneralSecurityException {
        ECParameterSpec expected = p256();
        if (parameters == null || !parameters.getCurve().equals(expected.getCurve())
                || !parameters.getGenerator().equals(expected.getGenerator())
                || !parameters.getOrder().equals(expected.getOrder())
                || parameters.getCofactor() != expected.getCofactor()) {
            throw new InvalidKeyException("Expected NIST P-256 curve");
        }
    }

    private static void validatePoint(ECPoint point, ECParameterSpec parameters) throws InvalidKeySpecException {
        if (ECPoint.POINT_INFINITY.equals(point)) throw new InvalidKeySpecException("Point at infinity");
        BigInteger p = ((ECFieldFp) parameters.getCurve().getField()).getP();
        BigInteger x = point.getAffineX();
        BigInteger y = point.getAffineY();
        if (x.signum() < 0 || y.signum() < 0 || x.compareTo(p) >= 0 || y.compareTo(p) >= 0) {
            throw new InvalidKeySpecException("P-256 point outside field");
        }
        BigInteger rhs = x.multiply(x).add(parameters.getCurve().getA()).multiply(x)
                .add(parameters.getCurve().getB()).mod(p);
        if (!y.multiply(y).mod(p).equals(rhs)) throw new InvalidKeySpecException("Point not on P-256 curve");
    }

    private static void writeBytes(ByteArrayOutputStream output, int field, byte[] bytes) {
        // Only coordinate and point messages are written: their lengths are < 128.
        output.write((field << 3) | 2);
        output.write(bytes.length);
        output.write(bytes, 0, bytes.length);
    }

    /** Bounded protobuf reader for the two-message public key schema, with unknown-field skipping. */
    private static final class ProtoReader {
        private final byte[] data;
        private final int end;
        private int position;

        ProtoReader(byte[] data, int position, int end) {
            this.data = data;
            this.position = position;
            this.end = end;
        }

        boolean hasRemaining() {
            return position < end;
        }

        long varint() throws InvalidKeySpecException {
            long value = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (!hasRemaining()) throw new InvalidKeySpecException("Truncated public key varint");
                int next = data[position++] & 0xff;
                if (shift == 63 && (next & 0xfe) != 0) throw new InvalidKeySpecException("Overflowing public key varint");
                value |= (long) (next & 0x7f) << shift;
                if ((next & 0x80) == 0) return value;
            }
            throw new InvalidKeySpecException("Invalid public key varint");
        }

        int tag() throws InvalidKeySpecException {
            long tag = varint();
            if (tag < 8 || tag > 0xffffffffL) throw new InvalidKeySpecException("Invalid public key tag");
            return (int) tag;
        }

        int length() throws InvalidKeySpecException {
            long length = varint();
            if (length < 0 || length > end - position) throw new InvalidKeySpecException("Invalid public key length");
            return (int) length;
        }

        ProtoReader message() throws InvalidKeySpecException {
            int length = length();
            ProtoReader child = new ProtoReader(data, position, position + length);
            position += length;
            return child;
        }

        byte[] coordinate() throws InvalidKeySpecException {
            int length = length();
            if (length == 0 || length > 33 || (length == 33 && data[position] != 0)) {
                throw new InvalidKeySpecException("Invalid P-256 coordinate encoding");
            }
            byte[] bytes = Arrays.copyOfRange(data, position, position + length);
            position += length;
            return bytes;
        }

        void skip(int tag) throws InvalidKeySpecException {
            int bytes;
            switch (tag & 7) {
                case 0:
                    varint();
                    return;
                case 1:
                    bytes = 8;
                    break;
                case 2:
                    bytes = length();
                    break;
                case 5:
                    bytes = 4;
                    break;
                default:
                    throw new InvalidKeySpecException("Unsupported public key wire type");
            }
            if (bytes > end - position) throw new InvalidKeySpecException("Truncated public key field");
            position += bytes;
        }
    }
}
