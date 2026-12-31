/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.smartdevice.fido;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import org.microg.gms.auth.AuthConstants;
import org.microg.gms.cryptauth.EnrollmentAccountReceiver;
import org.microg.gms.cryptauth.EnrollmentCrypto;
import org.microg.gms.cryptauth.EnrollmentStore;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.Arrays;

/** App-private backend: never accepts a remotely supplied account or arbitrary signing payload. */
final class EnrolledAccountSigner implements Closeable {
    private static final String KEY_NAME = "fido:android_software_key";
    private final AccountManager accounts;
    private final EnrollmentStore store;

    EnrolledAccountSigner(Context context) {
        accounts = AccountManager.get(context);
        store = new EnrollmentStore(context);
    }

    static final class Credential {
        final Account account;
        final String generation;
        final byte[] handle;

        Credential(Account account, String generation, byte[] handle) {
            this.account = account;
            this.generation = generation;
            this.handle = handle;
        }
    }

    static final class Assertion {
        final byte[] authenticatorData;
        final byte[] signature;

        Assertion(byte[] authenticatorData, byte[] signature) {
            this.authenticatorData = authenticatorData;
            this.signature = signature;
        }
    }

    /** Missing enrollment is not repaired or replaced with a new local key. */
    Credential select(Account account) throws IOException {
        if (!AuthConstants.DEFAULT_ACCOUNT_TYPE.equals(account.type) && !AuthConstants.WORK_ACCOUNT_TYPE.equals(account.type)) {
            throw new IOException("Unsupported transfer account type");
        }
        String id = accountId(account);
        try (EnrollmentStore.AccountLock ignored = store.lockAccount(id)) {
            String generation = currentGeneration(account);
            if (generation == null || !generation.equals(store.getGeneration(id))) return null;
            EnrollmentStore.Key key = enrolledKey(id);
            if (key == null) return null;
            try {
                return new Credential(account, generation, key.handle);
            } finally {
                Arrays.fill(key.privateKey, (byte)0);
            }
        }
    }

    /** Counter reservation and key use share the enrollment lock, including across auth processes. */
    Assertion sign(Credential credential, byte[] clientDataHash, boolean userVerified) throws IOException, GeneralSecurityException {
        if (clientDataHash.length != 32) throw new IllegalArgumentException("Expected SHA-256 clientDataHash");
        String id = accountId(credential.account);
        try (EnrollmentStore.AccountLock ignored = store.lockAccount(id)) {
            requireCurrent(credential, id);
            EnrollmentStore.Key key = enrolledKey(id);
            if (key == null) throw new CredentialUnavailableException();
            try {
                if (!MessageDigest.isEqual(key.handle, credential.handle)) throw new CredentialUnavailableException();
                Signature signer = Signature.getInstance("SHA256withECDSA");
                signer.initSign(EnrollmentCrypto.decodePrivateKey(key.privateKey));
                long counter = store.reserveCounter(id, KEY_NAME, credential.handle);
                byte[] authData = ByteBuffer.allocate(37)
                        .put(MessageDigest.getInstance("SHA-256").digest("google.com".getBytes(StandardCharsets.UTF_8)))
                        .put((byte)(userVerified ? 5 : 1)).putInt((int)counter).array();
                signer.update(authData);
                signer.update(clientDataHash);
                byte[] signature = signer.sign();
                // AccountManager changes are independent of the enrollment lock. Never release an
                // assertion if removal/re-add occurred while signing. A consumed counter stays spent.
                requireCurrent(credential, id);
                return new Assertion(authData, signature);
            } finally {
                Arrays.fill(key.privateKey, (byte)0);
            }
        }
    }

    private void requireCurrent(Credential credential, String id) throws IOException {
        if (!credential.generation.equals(currentGeneration(credential.account)) ||
                !credential.generation.equals(store.getGeneration(id))) throw new CredentialUnavailableException();
    }

    private String currentGeneration(Account account) {
        for (Account current : accounts.getAccountsByType(account.type)) {
            if (current.equals(account)) return accounts.getUserData(current, EnrollmentAccountReceiver.GENERATION_USERDATA);
        }
        return null;
    }

    private EnrollmentStore.Key enrolledKey(String id) throws IOException {
        EnrollmentStore.Key result = null;
        for (EnrollmentStore.Key key : store.enumerate(id)) {
            if (KEY_NAME.equals(key.name) && key.active && key.keyType == 4 && key.privateKey != null && key.publicKey != null && key.handle.length != 0) {
                if (result != null) {
                    Arrays.fill(result.privateKey, (byte)0);
                    Arrays.fill(key.privateKey, (byte)0);
                    throw new IOException("Ambiguous enrolled FIDO key");
                }
                result = key;
            } else if (key.privateKey != null) {
                Arrays.fill(key.privateKey, (byte)0);
            }
            if (key.symmetricKey != null) Arrays.fill(key.symmetricKey, (byte)0);
        }
        return result;
    }

    private static String accountId(Account account) { return account.type + ":" + account.name; }

    static final class CredentialUnavailableException extends IOException {
        CredentialUnavailableException() { super("Transfer credential no longer available"); }
    }

    @Override public void close() { store.close(); }
}
