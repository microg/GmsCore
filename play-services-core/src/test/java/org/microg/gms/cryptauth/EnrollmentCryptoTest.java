/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.cryptauth;

import org.junit.Test;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;

import static org.junit.Assert.*;

public class EnrollmentCryptoTest {
    // Public mathematical points G and 2G on NIST P-256, not captured device keys.
    private static final String GX = "6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296";
    private static final String GY = "4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5";
    private static final String X2 = "7cf27b188d034f7e8a52380304b51ac3c08969e277f21b35a60b48fc47669978";
    private static final String Y2 = "07775510db8ed040293d9ac69f7430dbba7dade63ce982299e04b79d227873d1";
    private static final byte[] TWO_G = hex("080112440a20" + X2 + "1220" + Y2);
    private static final byte[] SESSION = hex("000102030405060708090a0b0c0d0e0f");

    @Test
    public void encodesGenericPublicKeyWithSignedMinimalCoordinates() throws Exception {
        assertArrayEquals(TWO_G, EnrollmentCrypto.encodePublicKey(point(X2, Y2)));
        // -G has a high-bit Y and therefore needs exactly one sign-protecting zero.
        String negativeY = ((java.security.spec.ECFieldFp) params().getCurve().getField()).getP()
                .subtract(new BigInteger(GY, 16)).toString(16);
        assertArrayEquals(hex("080112450a20" + GX + "122100" + negativeY),
                EnrollmentCrypto.encodePublicKey(point(GX, negativeY)));
    }

    @Test
    public void decodesGenericPublicKeyInMinimalAndPaddedStockForms() throws Exception {
        ECPublicKey key = (ECPublicKey) EnrollmentCrypto.decodePublicKey(TWO_G);
        assertEquals(new BigInteger(X2, 16), key.getW().getAffineX());
        assertEquals(new BigInteger(Y2, 16), key.getW().getAffineY());
        byte[] padded = hex("080112460a2100" + X2 + "122100" + Y2);
        assertEquals(key, EnrollmentCrypto.decodePublicKey(padded));
    }

    @Test
    public void rejectsMalformedAndOffCurveServerKeys() throws Exception {
        assertInvalid(new byte[0]);
        assertInvalid(hex("080212440a20" + X2 + "1220" + Y2)); // Wrong key type.
        assertInvalid(hex("080112040a001200")); // Empty coordinates.
        assertInvalid(hex("080112060a0101120101")); // (1,1) is off curve.
        assertInvalid(hex("080112060a0180120101")); // Negative signed integer.
        assertInvalid(hex("080112440a20" + X2 + "1220" + Y2.substring(0, 62))); // Truncated.
        assertInvalid(hex("0801128000000000")); // Overlong length.
        assertInvalid(hex("080112450a2101" + X2 + "1220" + Y2)); // >256 bits.
        assertInvalid(hex("080112440a20ffffffff00000001000000000000000000000000ffffffffffffffffffffffff1220" + Y2));
    }

    @Test
    public void derivesRaw128AndRaw256WithHashedEcdhAndEnrollmentHkdf() throws Exception {
        // Independently computed with Python hashlib/hmac, directly from stock
        // jxsq.a, ahre.e and jxua.k: SHA256(x(1 * 2G)), HKDF salt Enrollment,
        // UTF-8 key name, counter 01. These are synthetic reference vectors.
        assertArrayEquals(hex("9a4753b49ac1fe7b24e18f539c3ef3e1"),
                EnrollmentCrypto.deriveSymmetricKey(scalarOne(), TWO_G, "authzen", 16));
        assertArrayEquals(hex("9a4753b49ac1fe7b24e18f539c3ef3e1c09f2306cf981b7fc0fc606e92b3923e"),
                EnrollmentCrypto.deriveSymmetricKey(scalarOne(), TWO_G, "authzen", 32));
        assertArrayEquals(hex("dc3ce00d42fdf7d6736c39e5ff740d7b88519cfcfc94d9459592e10f72138f25"),
                EnrollmentCrypto.deriveSymmetricKey(scalarOne(), TWO_G, "reference:é", 32));
    }

    @Test
    public void symmetricProofMatchesIndependentVectorsAndBindsSessionAndName() throws Exception {
        byte[] raw128 = hex("9a4753b49ac1fe7b24e18f539c3ef3e1");
        byte[] raw256 = hex("9a4753b49ac1fe7b24e18f539c3ef3e1c09f2306cf981b7fc0fc606e92b3923e");
        byte[] expected = hex("c5b2b39f9d34cda9281f7915c39012b015ab8a5fef8fb96b822e0f824fa92be6");
        assertArrayEquals(hex("fa04e2aeb3219bbda83c70f9320a77bb3ebd0967e1f5b7602c74370c563e7d8d"),
                EnrollmentCrypto.symmetricProof(raw128, "authzen", SESSION));
        assertArrayEquals(expected, EnrollmentCrypto.symmetricProof(raw256, "authzen", SESSION));
        byte[] changedSession = SESSION.clone();
        changedSession[0] ^= 1;
        assertFalse(Arrays.equals(expected, EnrollmentCrypto.symmetricProof(raw256, "authzen", changedSession)));
        assertFalse(Arrays.equals(expected, EnrollmentCrypto.symmetricProof(raw256, "other", SESSION)));
    }

    @Test
    public void asymmetricProofSignsDomainSeparatedSessionInDerFormat() throws Exception {
        byte[] proof = EnrollmentCrypto.asymmetricProof(scalarOne(), SESSION);
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(point(GX, GY));
        verifier.update("CryptAuth Key Proof".getBytes(StandardCharsets.UTF_8));
        verifier.update(SESSION);
        assertTrue(verifier.verify(proof));
        verifier.initVerify(point(GX, GY));
        verifier.update(SESSION);
        assertFalse(verifier.verify(proof));
        verifier.initVerify(point(GX, GY));
        verifier.update("CryptAuth Key Proof".getBytes(StandardCharsets.UTF_8));
        byte[] changed = SESSION.clone();
        changed[0] ^= 1;
        verifier.update(changed);
        assertFalse(verifier.verify(proof));
    }

    @Test
    public void generatesP256KeysAndReloadsPkcs8ForSigning() throws Exception {
        KeyPair pair = EnrollmentCrypto.generateKeyPair();
        assertEquals(params().getOrder(), ((ECPublicKey) pair.getPublic()).getParams().getOrder());
        PrivateKey restored = EnrollmentCrypto.decodePrivateKey(pair.getPrivate().getEncoded());
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(pair.getPublic());
        verifier.update("CryptAuth Key Proof".getBytes(StandardCharsets.UTF_8));
        verifier.update(SESSION);
        assertTrue(verifier.verify(EnrollmentCrypto.asymmetricProof(restored, SESSION)));
    }

    @Test
    public void createsStockHandlesWithoutModifyingEntropyForOtherKeys() {
        SecureRandom allOnes = new SecureRandom() {
            @Override public void nextBytes(byte[] bytes) { Arrays.fill(bytes, (byte) 0xff); }
        };
        assertArrayEquals("device_key".getBytes(StandardCharsets.UTF_8),
                EnrollmentCrypto.createHandle("PublicKey", allOnes));
        byte[] expected = new byte[32];
        Arrays.fill(expected, (byte) 0xff);
        assertArrayEquals(expected, EnrollmentCrypto.createHandle("DeviceSync:BetterTogether", allOnes));
        expected[0] = 0x7f;
        assertArrayEquals(expected, EnrollmentCrypto.createHandle("authzen", allOnes));
    }

    @Test(expected = GeneralSecurityException.class)
    public void refusesUnsupportedSymmetricLength() throws Exception {
        EnrollmentCrypto.deriveSymmetricKey(scalarOne(), TWO_G, "authzen", 24);
    }

    @Test(expected = GeneralSecurityException.class)
    public void refusesUnsupportedProofKeyLength() throws Exception {
        EnrollmentCrypto.symmetricProof(new byte[24], "authzen", SESSION);
    }

    private static void assertInvalid(byte[] encoded) throws Exception {
        try {
            EnrollmentCrypto.decodePublicKey(encoded);
            fail("Accepted invalid server P-256 key");
        } catch (GeneralSecurityException expected) {
            // The external server key must not reach ECDH.
        }
    }

    private static ECParameterSpec params() throws Exception {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        return parameters.getParameterSpec(ECParameterSpec.class);
    }

    private static PrivateKey scalarOne() throws Exception {
        return KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(BigInteger.ONE, params()));
    }

    private static PublicKey point(String x, String y) throws Exception {
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(
                new ECPoint(new BigInteger(x, 16), new BigInteger(y, 16)), params()));
    }

    private static byte[] hex(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }
}
