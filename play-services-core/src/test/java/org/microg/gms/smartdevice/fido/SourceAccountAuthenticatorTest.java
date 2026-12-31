/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.smartdevice.fido;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import com.upokecenter.cbor.CBORObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.microg.gms.cryptauth.EnrollmentAccountReceiver;
import org.microg.gms.cryptauth.EnrollmentCrypto;
import org.microg.gms.cryptauth.EnrollmentStore;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class SourceAccountAuthenticatorTest {
    private final Account first = new Account("first@example.invalid", "com.google");
    private final Account second = new Account("second@example.invalid", "com.google");
    private Context context;
    private EnrollmentStore store;
    private KeyPair key;
    private SourceAccountAuthenticator authenticator;

    @Before public void setUp() throws Exception {
        context = RuntimeEnvironment.getApplication();
        store = new EnrollmentStore(context);
        key = EnrollmentCrypto.generateKeyPair();
        enroll(first, 1);
        enroll(second, 2);
    }

    @After public void tearDown() throws Exception {
        if (authenticator != null) authenticator.close();
        store.close();
    }

    @Test public void presenceOnlyConsentDoesNotClaimRequestedUvAndSignatureVerifies() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        CBORObject response = success(authenticator.handle(request("google.com", new byte[32], true)));
        byte[] data = response.get(2).GetByteString();
        assertEquals(1, data[32]);
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest("google.com".getBytes(StandardCharsets.UTF_8)), Arrays.copyOf(data, 32));
        assertEquals(1, data[36]);
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(key.getPublic());
        verifier.update(data);
        verifier.update(new byte[32]);
        assertTrue(verifier.verify(response.get(3).GetByteString()));
        assertArrayEquals(first.name.getBytes(StandardCharsets.UTF_8), response.get(4).get("id").GetByteString());
        assertArrayEquals(new byte[]{1}, response.get(1).get("id").GetByteString());
        assertTrue(authenticator.isAssertionSequenceComplete());
        assertEquals(Collections.singletonList(first), authenticator.getAssertedAccounts());
    }

    @Test public void genuinelyVerifiedInputSetsUv() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), true);
        assertEquals(5, success(authenticator.handle(request("google.com", new byte[32], true))).get(2).GetByteString()[32]);
    }

    @Test public void rejectsForeignRpAndMalformedHashWithoutConsumingCounter() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        assertEquals(2, status(authenticator.handle(request("example.invalid", new byte[32], false))));
        assertEquals(2, status(authenticator.handle(request("google.com", new byte[31], false))));
        assertEquals(0, store.enumerate(id(first)).get(0).counter);
    }

    @Test public void assertionsFollowConfirmedAccountOrderAndCannotRepeat() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Arrays.asList(second, first), false);
        CBORObject initial = success(authenticator.handle(request("google.com", new byte[32], false)));
        assertArrayEquals(new byte[]{2}, initial.get(1).get("id").GetByteString());
        assertEquals(2, initial.get(5).AsInt32Value());
        assertEquals(0x30, status(authenticator.handle(request("google.com", new byte[32], false))));
        CBORObject next = success(authenticator.handle(new byte[]{8}));
        assertArrayEquals(new byte[]{1}, next.get(1).get("id").GetByteString());
        assertNull(next.get(5));
        assertEquals(0x2e, status(authenticator.handle(new byte[]{8})));
        assertEquals(2, authenticator.getSuccessfulAssertionCount());
        assertTrue(authenticator.isAssertionSequenceComplete());
    }

    @Test public void requestAllowListCannotSelectUnconfirmedAccount() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        CBORObject body = CBORObject.DecodeFromBytes(Arrays.copyOfRange(request("google.com", new byte[32], false), 1, request("google.com", new byte[32], false).length));
        body.Add(3, CBORObject.NewArray().Add(CBORObject.NewMap().Add("type", "public-key").Add("id", new byte[]{2})));
        assertEquals(0x2e, status(authenticator.handle(command(2, body))));
        assertEquals(0, store.enumerate(id(first)).get(0).counter);
    }

    @Test public void accountReaddInvalidatesAlreadySelectedCredential() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Arrays.asList(first, second), false);
        success(authenticator.handle(request("google.com", new byte[32], false)));
        AccountManager.get(context).setUserData(second, EnrollmentAccountReceiver.GENERATION_USERDATA, "new-generation");
        assertEquals(0x2e, status(authenticator.handle(new byte[]{8})));
        assertEquals(0, store.enumerate(id(second)).get(0).counter);
        assertFalse(authenticator.isAssertionSequenceComplete());
    }

    @Test public void removingAccountInvalidatesSelectedCredential() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        AccountManager.get(context).removeAccountExplicitly(first);
        assertEquals(0x2e, status(authenticator.handle(request("google.com", new byte[32], false))));
        assertEquals(0, store.enumerate(id(first)).get(0).counter);
    }

    @Test public void nextAssertionExpiresAtThirtySeconds() throws Exception {
        long[] now = {100};
        authenticator = new SourceAccountAuthenticator(new EnrolledAccountSigner(context), Arrays.asList(first, second), false, () -> now[0]);
        success(authenticator.handle(request("google.com", new byte[32], false)));
        now[0] += 30000;
        assertEquals(5, status(authenticator.handle(new byte[]{8})));
        assertFalse(authenticator.isAssertionSequenceComplete());
    }

    @Test public void counterReservationPersistsAcrossAuthenticatorSessions() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        success(authenticator.handle(request("google.com", new byte[32], false)));
        authenticator.close();
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        byte[] data = success(authenticator.handle(request("google.com", new byte[32], false))).get(2).GetByteString();
        assertEquals(2, data[36]);
        assertEquals(2, store.enumerate(id(first)).get(0).counter);
    }

    @Test public void getInfoMatchesCapturedSourceAuthenticatorCapabilities() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        CBORObject info = success(authenticator.handle(new byte[]{4}));
        assertEquals("FIDO_2_0", info.get(1).get(0).AsString());
        assertArrayEquals(new byte[]{(byte)0xb9,0x3f,(byte)0xd9,0x61,(byte)0xf2,(byte)0xe6,0x46,0x2f,(byte)0xb1,0x22,(byte)0x82,0,0x22,0x47,(byte)0xde,0x78}, info.get(3).GetByteString());
        assertFalse(info.get(4).get("rk").AsBoolean());
        assertFalse(info.get(4).get("plat").AsBoolean());
        assertFalse(info.get(4).get("clientPin").AsBoolean());
        assertTrue(info.get(4).get("up").AsBoolean());
        assertTrue(info.get(4).get("uv").AsBoolean());
    }

    @Test public void closedSessionCannotSign() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        authenticator.close();
        assertEquals(0x27, status(authenticator.handle(request("google.com", new byte[32], false))));
        assertEquals(0, store.enumerate(id(first)).get(0).counter);
    }

    private void enroll(Account account, int handle) throws Exception {
        AccountManager manager = AccountManager.get(context);
        manager.addAccountExplicitly(account, null, null);
        manager.setUserData(account, EnrollmentAccountReceiver.GENERATION_USERDATA, "generation");
        store.applySnapshot(id(account), Collections.singletonList(new EnrollmentStore.Key("fido:android_software_key", new byte[]{(byte)handle}, 4,
                key.getPrivate().getEncoded(), EnrollmentCrypto.encodePublicKey(key.getPublic()), null, true, 0, null)), null, "generation");
    }

    private static String id(Account account) { return account.type + ":" + account.name; }
    private static byte[] request(String rp, byte[] hash, boolean uv) {
        return command(2, CBORObject.NewMap().Add(1, rp).Add(2, hash).Add(4, CBORObject.NewMap().Add("multiAssertion", true)).Add(5, CBORObject.NewMap().Add("uv", uv)));
    }
    private static byte[] command(int code, CBORObject body) {
        byte[] payload = body.EncodeToBytes();
        byte[] result = new byte[1 + payload.length];
        result[0] = (byte)code;
        System.arraycopy(payload, 0, result, 1, payload.length);
        return result;
    }
    private static int status(byte[] response) { return response[0] & 255; }
    private static CBORObject success(byte[] response) {
        assertEquals(0, status(response));
        return CBORObject.DecodeFromBytes(Arrays.copyOfRange(response, 1, response.length));
    }

    @Test public void inactiveOrUnenrolledAccountsDoNotGenerateReplacementCredentials() throws Exception {
        store.applySnapshot(id(first), Collections.emptyList(), null, "generation");
        EnrollmentStore.Key current = store.enumerate(id(second)).get(0);
        store.applySnapshot(id(second), Collections.singletonList(new EnrollmentStore.Key(current.name, current.handle, current.keyType,
                current.privateKey, current.publicKey, null, false, 0, null)), null, "generation");
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Arrays.asList(first, second), false);
        assertEquals(0x2e, status(authenticator.handle(request("google.com", new byte[32], false))));
        assertTrue(store.enumerate(id(first)).isEmpty());
        assertFalse(store.enumerate(id(second)).get(0).active);
        assertFalse(authenticator.isAssertionSequenceComplete());
    }

    @Test public void deactivationAfterSelectionPreventsSigning() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        EnrollmentStore.Key current = store.enumerate(id(first)).get(0);
        store.applySnapshot(id(first), Collections.singletonList(new EnrollmentStore.Key(current.name, current.handle, current.keyType,
                current.privateKey, current.publicKey, null, false, 0, null)), null, "generation");
        assertEquals(0x2e, status(authenticator.handle(request("google.com", new byte[32], false))));
        assertEquals(0, store.enumerate(id(first)).get(0).counter);
    }

    @Test public void unsignedCounterHighBitIsPreservedOnWire() throws Exception {
        EnrollmentStore.Key current = store.enumerate(id(first)).get(0);
        store.applySnapshot(id(first), Collections.singletonList(new EnrollmentStore.Key(current.name, current.handle, current.keyType,
                current.privateKey, current.publicKey, null, true, 0x7fffffffL, null)), null, "generation");
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        byte[] data = success(authenticator.handle(request("google.com", new byte[32], false))).get(2).GetByteString();
        assertArrayEquals(new byte[]{(byte)0x80, 0, 0, 0}, Arrays.copyOfRange(data, 33, 37));
    }

    @Test public void malformedCborAndWrongOptionTypesReturnProtocolErrors() throws Exception {
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        assertEquals(0x12, status(authenticator.handle(new byte[]{2, (byte)0xff})));
        assertEquals(0x14, status(authenticator.handle(command(2, CBORObject.NewMap().Add(1, "google.com")))));
        assertEquals(0x12, status(authenticator.handle(command(2, CBORObject.NewMap().Add(1, "google.com").Add(2, new byte[32])
                .Add(5, CBORObject.NewMap().Add("uv", "true"))))));
        assertEquals(0, store.enumerate(id(first)).get(0).counter);
    }

    @Test public void exhaustedCounterNeverWrapsOrReturnsAnAssertion() throws Exception {
        EnrollmentStore.Key current = store.enumerate(id(first)).get(0);
        store.applySnapshot(id(first), Collections.singletonList(new EnrollmentStore.Key(current.name, current.handle, current.keyType,
                current.privateKey, current.publicKey, null, true, 0xffffffffL, null)), null, "generation");
        authenticator = SourceAccountAuthenticator.afterUserConfirmation(context, Collections.singletonList(first), false);
        assertEquals(0x7f, status(authenticator.handle(request("google.com", new byte[32], false))));
        assertEquals(0xffffffffL, store.enumerate(id(first)).get(0).counter);
        assertEquals(0, authenticator.getSuccessfulAssertionCount());
    }

    @Test public void emptyAccountConsentIsRejected() throws Exception {
        try {
            SourceAccountAuthenticator.afterUserConfirmation(context, Collections.emptyList(), false);
            fail("Account selection must be explicit");
        } catch (IllegalArgumentException expected) {
            assertEquals(0, store.enumerate(id(first)).get(0).counter);
        }
    }
}
