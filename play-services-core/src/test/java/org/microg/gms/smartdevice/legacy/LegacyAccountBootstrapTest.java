/* SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice.legacy;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import android.util.Base64;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.microg.gms.cryptauth.EnrollmentAccountReceiver;
import org.microg.gms.cryptauth.EnrollmentCrypto;
import org.microg.gms.cryptauth.EnrollmentStore;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class LegacyAccountBootstrapTest {
    private final Account account = new Account("source@example.invalid", "com.google");
    private final String generation = "legacy-test-generation";
    private Context context;
    private KeyPair pair;
    private byte[] publicKey;
    private final byte[] authzen = new byte[32];
    private LegacyAccountBootstrap.SourceSignals signals;

    @Before public void setUp() throws Exception {
        context = RuntimeEnvironment.getApplication();
        AccountManager.get(context).addAccountExplicitly(account, null, null);
        AccountManager.get(context).setUserData(account, EnrollmentAccountReceiver.GENERATION_USERDATA, generation);
        pair = EnrollmentCrypto.generateKeyPair();
        publicKey = EnrollmentCrypto.encodePublicKey(pair.getPublic());
        Arrays.fill(authzen, (byte) 37);
        try (EnrollmentStore store = new EnrollmentStore(context)) {
            store.applySnapshot(id(), Arrays.asList(
                    new EnrollmentStore.Key("PublicKey", new byte[]{1}, 4, pair.getPrivate().getEncoded(), publicKey, null, true, 7, null),
                    new EnrollmentStore.Key("authzen", new byte[]{2}, 2, null, null, authzen, true, 7, null)), null, generation);
        }
        signals = new LegacyAccountBootstrap.SourceSignals(0x1234L, "device", "Model", 28, 123L,
                false, true, -1, -1, null, "", 0);
    }

    @Test public void bootstrapUsesEnrolledPublicKeyAndAssertionIsVerifiableAndDecryptable() throws Exception {
        LegacyAccountBootstrap backend = new LegacyAccountBootstrap(context);
        assertArrayEquals(publicKey, decode(backend.bootstrapInfo(account).getString("userPublicKey")));
        JSONObject request = backend.exchangeAssertions(account, challenge(), signals)
                .getJSONObject("accountBootstrapPayload").getJSONObject("exchangeAssertionsForUserCredentialsRequest");
        assertEquals("1234", request.getString("sourceAndroidDeviceId"));
        JSONObject assertion = request.getJSONArray("assertions").getJSONObject(0);
        byte[] clientData = decode(assertion.getString("clientData"));
        JSONObject client = new JSONObject(new String(clientData, StandardCharsets.UTF_8));
        assertEquals("AQID", client.getString("challenge"));
        assertEquals(account.name, client.getString("account_identifier"));
        Map<Integer, Object> secure = fields(decode(assertion.getString("encryptedUserAssertion")));
        byte[] headerAndBody = (byte[]) secure.get(1);
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(pair.getPublic());
        verifier.update(sha("SecureMessage".getBytes(StandardCharsets.UTF_8)));
        verifier.update(headerAndBody);
        assertTrue(verifier.verify((byte[]) secure.get(2)));
        Map<Integer, Object> envelope = fields(headerAndBody);
        byte[] header = (byte[]) envelope.get(1);
        Map<Integer, Object> headerFields = fields(header);
        assertEquals(2L, headerFields.get(1));
        assertEquals(2L, headerFields.get(2));
        assertArrayEquals(publicKey, (byte[]) headerFields.get(3));
        assertArrayEquals(new byte[]{8, 11, 16, 1}, (byte[]) headerFields.get(6));
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(hkdf(authzen, sha(bytes("SecureMessage")), bytes("ENC:2")), "AES"),
                new IvParameterSpec((byte[]) headerFields.get(5)));
        byte[] clear = cipher.doFinal((byte[]) envelope.get(2));
        assertArrayEquals(Arrays.copyOf(sha(header), 20), Arrays.copyOf(clear, 20));
        Map<Integer, Object> payload = fields(Arrays.copyOfRange(clear, 20, clear.length));
        assertArrayEquals(sha(clientData), (byte[]) payload.get(1));
        assertEquals(1L, payload.get(3));
        byte[] secret = hkdf(authzen, sha(bytes("GoogleOfflineOTP")), bytes("THOTP"));
        long initial = ByteBuffer.wrap(hkdf(secret, sha(bytes("GoogleOfflineOTP")), bytes("THOTP-Counter")))
                .order(ByteOrder.LITTLE_ENDIAN).getLong() & Long.MAX_VALUE;
        assertEquals(initial, payload.get(2));
        try (LegacyOtpStore counters = new LegacyOtpStore(context)) {
            assertEquals(initial + 1, counters.reserve(secret));
        }
        try (EnrollmentStore store = new EnrollmentStore(context)) {
            assertEquals(7, store.enumerate(id()).get(0).counter);
        }
    }

    @Test public void challengeCannotSelectAnotherAccountOrUseReaddedAccountKeys() throws Exception {
        LegacyAccountBootstrap backend = new LegacyAccountBootstrap(context);
        JSONObject other = challenge().put("accountIdentifier", "other@example.invalid");
        try { backend.exchangeAssertions(account, other, signals); fail(); } catch (IOException expected) { }
        AccountManager.get(context).setUserData(account, EnrollmentAccountReceiver.GENERATION_USERDATA, "new-generation");
        try { backend.exchangeAssertions(account, challenge(), signals); fail(); } catch (IOException expected) { }
    }

    @Test public void otpReservationPersistsAndWrapsWithoutUsingFidoCounter() throws Exception {
        byte[] secret = new byte[32];
        long first;
        try (LegacyOtpStore counters = new LegacyOtpStore(context)) { first = counters.reserve(secret); }
        try (LegacyOtpStore counters = new LegacyOtpStore(context)) { assertEquals(first + 1, counters.reserve(secret)); }
        assertEquals(0, LegacyOtpStore.next(Long.MAX_VALUE));
    }

    private String id() { return account.type + ":" + account.name; }
    private JSONObject challenge() throws Exception {
        return new JSONObject().put("accountIdentifier", account.name).put("status", 0)
                .put("challenge", "AQID").put("challengeSessionState", "BAUG");
    }
    private static byte[] decode(String value) { return Base64.decode(value, Base64.DEFAULT); }
    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static byte[] sha(byte[] value) throws Exception { return MessageDigest.getInstance("SHA-256").digest(value); }
    private static byte[] hkdf(byte[] input, byte[] salt, byte[] info) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(input);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(info);
        return mac.doFinal(new byte[]{1});
    }
    private static Map<Integer, Object> fields(byte[] data) {
        ByteBuffer buffer = ByteBuffer.wrap(data);
        Map<Integer, Object> result = new LinkedHashMap<>();
        while (buffer.hasRemaining()) {
            int tag = (int) varint(buffer);
            if ((tag & 7) == 0) result.put(tag >>> 3, varint(buffer));
            else {
                assertEquals(2, tag & 7);
                byte[] field = new byte[(int) varint(buffer)];
                buffer.get(field);
                result.put(tag >>> 3, field);
            }
        }
        return result;
    }
    private static long varint(ByteBuffer buffer) {
        long value = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            int b = buffer.get() & 255;
            value |= (long) (b & 127) << shift;
            if ((b & 128) == 0) return value;
        }
        throw new AssertionError("Invalid varint");
    }
}
