/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice.fido;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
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
import java.security.KeyPair;
import java.util.Arrays;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class TransferAccountPreparationTest {
    private final Account first = new Account("first@example.invalid", "com.google");
    private final Account second = new Account("second@example.invalid", "com.google");
    private Context context;
    private AccountManager manager;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        manager = AccountManager.get(context);
        manager.addAccountExplicitly(first, null, null);
        manager.addAccountExplicitly(second, null, null);
    }

    @Test public void existingAccountWithoutEnrollmentIsEnrolledBeforeAuthenticatorSelection() throws Exception {
        List<Account> requested = new ArrayList<>();
        TransferAccountPreparation.prepare(context, Collections.singletonList(first), account -> {
            requested.add(account);
            enroll(account, "new-generation", true);
            return true;
        });
        assertEquals(Collections.singletonList(first), requested);
        try (EnrolledAccountSigner signer = new EnrolledAccountSigner(context)) {
            assertNotNull(signer.select(first));
            assertNull("Unselected accounts must not be enrolled", signer.select(second));
        }
    }

    @Test public void alreadyEnrolledAccountsDoNotRepeatNetworkEnrollment() throws Exception {
        enroll(first, "generation", true);
        List<Account> requested = new ArrayList<>();
        TransferAccountPreparation.prepare(context, Arrays.asList(first, second), account -> {
            requested.add(account);
            enroll(account, "second-generation", true);
            return true;
        });
        assertEquals(Collections.singletonList(second), requested);
        try (EnrollmentStore store = new EnrollmentStore(context)) {
            assertEquals("generation", store.getGeneration(id(first)));
        }
    }

    @Test public void declinedEnrollmentFailsWithoutCreatingReplacementCredentials() throws Exception {
        try {
            TransferAccountPreparation.prepare(context, Collections.singletonList(first), account -> false);
            fail("Missing enrollment must be reported before FIDO starts");
        } catch (IOException expected) {
            assertEquals("Account transfer enrollment unavailable", expected.getMessage());
        }
        try (EnrollmentStore store = new EnrollmentStore(context)) {
            assertTrue(store.enumerate(id(first)).isEmpty());
        }
    }

    @Test public void enrollmentMustActuallyProduceAnActiveCurrentCredential() throws Exception {
        for (boolean active : new boolean[]{false, true}) {
            try {
                TransferAccountPreparation.prepare(context, Collections.singletonList(first), account -> {
                    enroll(account, "old-generation", active);
                    manager.setUserData(account, EnrollmentAccountReceiver.GENERATION_USERDATA, "replacement-generation");
                    return true;
                });
                fail("A successful callback cannot authorize stale or inactive key material");
            } catch (IOException expected) {
                assertEquals("Account transfer enrollment unavailable", expected.getMessage());
            }
        }
    }

    @Test public void successfulEnrollmentWithoutFidoKeyIsNotEnough() throws Exception {
        try {
            TransferAccountPreparation.prepare(context, Collections.singletonList(first), account -> true);
            fail("An enrollment result must not substitute for an enrolled FIDO credential");
        } catch (IOException expected) {
            assertEquals("Account transfer enrollment unavailable", expected.getMessage());
        }
    }

    private void enroll(Account account, String generation, boolean active) throws Exception {
        manager.setUserData(account, EnrollmentAccountReceiver.GENERATION_USERDATA, generation);
        KeyPair key = EnrollmentCrypto.generateKeyPair();
        try (EnrollmentStore store = new EnrollmentStore(context)) {
            store.applySnapshot(id(account), Collections.singletonList(new EnrollmentStore.Key(
                    "fido:android_software_key", new byte[]{1}, 4, key.getPrivate().getEncoded(),
                    EnrollmentCrypto.encodePublicKey(key.getPublic()), null, active, 0, null)), null, generation);
        }
    }

    private static String id(Account account) { return account.type + ":" + account.name; }
}
