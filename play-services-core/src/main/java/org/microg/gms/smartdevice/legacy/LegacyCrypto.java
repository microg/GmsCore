/* SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice.legacy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Stock audl.e / jxuc / jxua SecureMessage and aoal offline-OTP derivation. */
final class LegacyCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private LegacyCrypto() { }

    static byte[] sha256(byte[] value) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(value);
    }

    static byte[] otpSecret(byte[] authzen) throws GeneralSecurityException {
        return hkdf(authzen, sha256(utf8("GoogleOfflineOTP")), utf8("THOTP"));
    }

    static byte[] hkdf(byte[] input, byte[] salt, byte[] info) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(input);
        try {
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            mac.update(info);
            return mac.doFinal(new byte[]{1});
        } finally {
            Arrays.fill(prk, (byte) 0);
        }
    }

    static byte[] signcrypt(PrivateKey signingKey, byte[] publicKey, byte[] authzen,
                            byte[] clientData, long counter) throws GeneralSecurityException {
        Proto payload = new Proto().bytes(1, sha256(clientData)).number(2, counter).number(3, 1);
        byte[] iv = new byte[16];
        RANDOM.nextBytes(iv);
        // Header: ECDSA_P256_SHA256=2, AES_256_CBC=2, verificationKeyId=GenericPublicKey.
        byte[] header = new Proto().number(1, 2).number(2, 2).bytes(3, publicKey).bytes(5, iv)
                .bytes(6, new Proto().number(1, 11).number(2, 1).build()).build();
        byte[] domain = sha256(utf8("SecureMessage"));
        byte[] encryptionKey = hkdf(authzen, domain, utf8("ENC:2"));
        byte[] clearPayload = payload.build();
        byte[] clear = new byte[20 + clearPayload.length];
        System.arraycopy(sha256(header), 0, clear, 0, 20);
        System.arraycopy(clearPayload, 0, clear, 20, clearPayload.length);
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(encryptionKey, "AES"), new IvParameterSpec(iv), RANDOM);
            byte[] headerAndBody = new Proto().bytes(1, header).bytes(2, cipher.doFinal(clear)).build();
            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initSign(signingKey, RANDOM);
            signature.update(domain);
            signature.update(headerAndBody);
            return new Proto().bytes(1, headerAndBody).bytes(2, signature.sign()).build();
        } finally {
            Arrays.fill(encryptionKey, (byte) 0);
            Arrays.fill(clearPayload, (byte) 0);
            Arrays.fill(clear, (byte) 0);
        }
    }

    static byte[] utf8(String value) { return value.getBytes(StandardCharsets.UTF_8); }

    static final class Proto {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        Proto number(int field, long value) { varint((long) field << 3); varint(value); return this; }
        Proto bytes(int field, byte[] value) {
            varint(((long) field << 3) | 2);
            varint(value.length);
            out.write(value, 0, value.length);
            return this;
        }
        Proto text(int field, String value) { return bytes(field, utf8(value)); }
        byte[] build() { return out.toByteArray(); }
        private void varint(long value) {
            while ((value & ~127L) != 0) {
                out.write(((int) value & 127) | 128);
                value >>>= 7;
            }
            out.write((int) value);
        }
    }
}
