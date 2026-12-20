/* SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice.legacy;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONStringer;
import org.microg.gms.auth.AuthConstants;
import org.microg.gms.cryptauth.EnrollmentAccountReceiver;
import org.microg.gms.cryptauth.EnrollmentCrypto;
import org.microg.gms.cryptauth.EnrollmentStore;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.util.Arrays;
import java.util.List;

/** Private, IO-worker Wear2 backend. The caller owns user selection, consent and fallback UI. */
public final class LegacyAccountBootstrap {
    private static final String CLIENT_ID = "1070009224336-sdh77n7uot3oc99ais00jmuft6sk2fg9.apps.googleusercontent.com";
    private final Context context;

    public LegacyAccountBootstrap(Context context) { this.context = context.getApplicationContext(); }

    /** Trusted source measurements, never populated from the target's JSON. Durations are seconds. */
    public static final class SourceSignals {
        public final long androidId;
        public final String device;
        public final String model;
        public final int sdk;
        public final long gmsVersion;
        public final boolean secureScreenLock;
        public final boolean userConfirmed;
        public final long lastUnlockSeconds;
        public final long lockScreenSetupSeconds;
        /** Actual challenge-bound DroidGuard response, or null when not requested/available. */
        public final String droidGuard;
        public final String backupAccountId;
        public final int platformVariant;

        public SourceSignals(long androidId, String device, String model, int sdk, long gmsVersion,
                             boolean secureScreenLock, boolean userConfirmed, long lastUnlockSeconds,
                             long lockScreenSetupSeconds, String droidGuard, String backupAccountId,
                             int platformVariant) {
            this.androidId = androidId;
            this.device = device;
            this.model = model;
            this.sdk = sdk;
            this.gmsVersion = gmsVersion;
            this.secureScreenLock = secureScreenLock;
            this.userConfirmed = userConfirmed;
            this.lastUnlockSeconds = lastUnlockSeconds;
            this.lockScreenSetupSeconds = lockScreenSetupSeconds;
            this.droidGuard = droidGuard;
            this.backupAccountId = backupAccountId;
            this.platformVariant = platformVariant;
        }

        byte[] encode() {
            // grep.s / iyum / iyve. Insecure devices explicitly carry -1 timing values.
            byte[] screenlock = new LegacyCrypto.Proto().number(1, secureScreenLock ? 1 : 0)
                    .number(2, userConfirmed ? 1 : 0).number(3, secureScreenLock ? 2 : 1)
                    .number(4, secureScreenLock ? lastUnlockSeconds : -1)
                    .number(5, secureScreenLock ? lockScreenSetupSeconds : -1).build();
            LegacyCrypto.Proto signals = new LegacyCrypto.Proto().text(1, Long.toHexString(androidId))
                    .text(2, device).text(3, model).text(4, Integer.toString(sdk))
                    .text(5, Long.toString(gmsVersion));
            if (droidGuard != null) signals.text(6, droidGuard);
            return signals.bytes(7, screenlock).build();
        }
    }

    /** Returns one userBootstrapInfos entry with the existing enrolled GenericPublicKey. */
    public JSONObject bootstrapInfo(Account selected) throws IOException, GeneralSecurityException, JSONException {
        String accountId = id(selected);
        try (EnrollmentStore store = new EnrollmentStore(context);
             EnrollmentStore.AccountLock ignored = store.lockAccount(accountId)) {
            String generation = requireCurrent(selected, store);
            List<EnrollmentStore.Key> keys = store.enumerate(accountId);
            try {
                EnrollmentStore.Key key = key(keys, "PublicKey", 4);
                // Validate the enrolled encoding rather than accepting arbitrary opaque database bytes.
                byte[] publicKey = EnrollmentCrypto.encodePublicKey(EnrollmentCrypto.decodePublicKey(key.publicKey));
                requireGeneration(selected, store, generation);
                return new JSONObject().put("accountIdentifier", selected.name).put("userPublicKey", wireBase64(publicKey));
            } finally { eraseSecrets(keys); }
        }
    }

    /**
     * Returns the complete accountBootstrapPayload wrapper for one trusted selected account.
     * Each call consumes an OTP counter durably even if subsequent signing or transmission fails.
     */
    public JSONObject exchangeAssertions(Account selected, JSONObject challenge, SourceSignals signals)
            throws IOException, GeneralSecurityException, JSONException {
        if (!selected.name.equals(challenge.getString("accountIdentifier")))
            throw new IOException("Challenge does not match selected account");
        if (challenge.getInt("status") != 0) throw new IOException("Challenge status is not OK");
        byte[] challengeBytes = decode(challenge.getString("challenge"));
        byte[] session = decode(challenge.getString("challengeSessionState"));
        if (challengeBytes.length == 0 || session.length == 0) throw new IOException("Empty account challenge");
        byte[] clientData = LegacyCrypto.utf8(new JSONStringer().object()
                .key("typ").value("navigator.id.getAssertion")
                .key("challenge").value(urlBase64(challengeBytes))
                .key("source_device_signals").value(urlBase64(signals.encode()))
                .key("account_identifier").value(selected.name).endObject().toString());
        String accountId = id(selected);
        byte[] encrypted;
        try (EnrollmentStore store = new EnrollmentStore(context);
             EnrollmentStore.AccountLock ignored = store.lockAccount(accountId)) {
            String generation = requireCurrent(selected, store);
            List<EnrollmentStore.Key> keys = store.enumerate(accountId);
            try {
                EnrollmentStore.Key signing = key(keys, "PublicKey", 4);
                EnrollmentStore.Key encryption = key(keys, "authzen", 2);
                PrivateKey privateKey = EnrollmentCrypto.decodePrivateKey(signing.privateKey);
                byte[] publicKey = EnrollmentCrypto.encodePublicKey(EnrollmentCrypto.decodePublicKey(signing.publicKey));
                if (encryption.symmetricKey == null || encryption.symmetricKey.length != 32)
                    throw new IOException("Invalid enrolled authzen key");
                byte[] secret = LegacyCrypto.otpSecret(encryption.symmetricKey);
                try (LegacyOtpStore counters = new LegacyOtpStore(context)) {
                    requireGeneration(selected, store, generation);
                    long counter = counters.reserve(secret);
                    encrypted = LegacyCrypto.signcrypt(privateKey, publicKey, encryption.symmetricKey, clientData, counter);
                    requireGeneration(selected, store, generation);
                } finally { Arrays.fill(secret, (byte) 0); }
            } finally { eraseSecrets(keys); }
        }
        JSONObject assertion = new JSONObject().put("accountIdentifier", selected.name)
                .put("clientData", wireBase64(clientData)).put("encryptedUserAssertion", wireBase64(encrypted))
                .put("challengeSessionState", wireBase64(session)).put("challenge", wireBase64(challengeBytes))
                .put("assertionType", 1);
        JSONObject request = new JSONObject().put("assertions", new JSONArray().put(assertion))
                .put("targetDeviceSignals", JSONObject.NULL).put("credentialType", 3).put("clientId", CLIENT_ID)
                .put("locale", JSONObject.NULL).put("sourceBackupAccountId", signals.backupAccountId)
                .put("sourceAndroidDeviceId", Long.toHexString(signals.androidId))
                .put("deferCredentialsAfterFallback", false).put("platformVariant", signals.platformVariant);
        return new JSONObject().put("accountBootstrapPayload", new JSONObject()
                .put("exchangeAssertionsForUserCredentialsRequest", request));
    }

    private String requireCurrent(Account account, EnrollmentStore store) throws IOException {
        if (!AuthConstants.DEFAULT_ACCOUNT_TYPE.equals(account.type) && !AuthConstants.WORK_ACCOUNT_TYPE.equals(account.type))
            throw new IOException("Unsupported enrollment account type");
        boolean present = false;
        AccountManager manager = AccountManager.get(context);
        for (Account candidate : manager.getAccountsByType(account.type)) if (candidate.equals(account)) { present = true; break; }
        String generation = present ? manager.getUserData(account, EnrollmentAccountReceiver.GENERATION_USERDATA) : null;
        if (generation == null || !generation.equals(store.getGeneration(id(account))))
            throw new IOException("Selected account enrollment is no longer current");
        return generation;
    }

    private void requireGeneration(Account account, EnrollmentStore store, String expected) throws IOException {
        if (!expected.equals(requireCurrent(account, store))) throw new IOException("Enrollment account changed");
    }

    private static EnrollmentStore.Key key(List<EnrollmentStore.Key> keys, String name, int type) throws IOException {
        EnrollmentStore.Key found = null;
        for (EnrollmentStore.Key candidate : keys) {
            if (candidate.active && candidate.name.equals(name) && candidate.keyType == type) {
                if (found != null) throw new IOException("Ambiguous active enrollment key");
                found = candidate;
            }
        }
        if (found == null) throw new IOException("Required account key is not enrolled");
        return found;
    }

    private static String id(Account account) { return account.type + ":" + account.name; }
    private static String wireBase64(byte[] value) { return Base64.encodeToString(value, Base64.DEFAULT); }
    private static String urlBase64(byte[] value) {
        return Base64.encodeToString(value, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }
    private static byte[] decode(String value) throws IOException {
        if (value.length() > 1024 * 1024) throw new IOException("Account challenge is too large");
        try { return Base64.decode(value, Base64.DEFAULT); }
        catch (IllegalArgumentException e) { throw new IOException("Invalid account challenge encoding", e); }
    }
    private static void eraseSecrets(List<EnrollmentStore.Key> keys) {
        for (EnrollmentStore.Key key : keys) {
            if (key.privateKey != null) Arrays.fill(key.privateKey, (byte) 0);
            if (key.symmetricKey != null) Arrays.fill(key.symmetricKey, (byte) 0);
        }
    }

}
