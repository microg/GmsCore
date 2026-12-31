/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.cryptauth;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.microg.gms.auth.AuthConstants;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowAccountManager;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class CryptAuthRequestsTest {
    private static final Account ACCOUNT = new Account("first@example.invalid", AuthConstants.DEFAULT_ACCOUNT_TYPE);
    private static final String ID = ACCOUNT.type + ":" + ACCOUNT.name;
    private Context context;
    private AccountManager accounts;
    private EnrollmentStore store;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        accounts = AccountManager.get(context);
        store = new EnrollmentStore(context);
        accounts.addAccountExplicitly(ACCOUNT, null, null);
    }

    @After public void tearDown() {
        store.close();
    }

    @Test public void sameNameReAddReplacesStaleEnrollmentWithoutRemovalBroadcast() throws Exception {
        store.applySnapshot(ID, Collections.singletonList(new EnrollmentStore.Key("PublicKey", new byte[]{1}, 4,
                new byte[]{2}, new byte[]{3}, null, true, 0, null)), null, "removed-account");
        accounts.setUserData(ACCOUNT, EnrollmentAccountReceiver.GENERATION_USERDATA, "re-added-account");

        CryptAuthRequestsKt.enrollCryptAuthKeys(context, ACCOUNT, new JSONObject(), new SyncOnly());

        assertEquals("re-added-account", store.getGeneration(ID));
        assertTrue(store.enumerate(ID).isEmpty());
    }

    @Test public void firstEnrollmentCommitsTheGenerationAccountManagerHoldsWhenItGetsTheLock() throws Exception {
        Throwable[] failure = {null};
        Thread enrollment = new Thread(() -> {
            try {
                CryptAuthRequestsKt.enrollCryptAuthKeys(context, ACCOUNT, new JSONObject(), new SyncOnly());
            } catch (Throwable e) {
                failure[0] = e;
            }
        });
        try (EnrollmentStore.AccountLock ignored = store.lockAccount(ID)) {
            enrollment.start();
            awaitLockWait(enrollment);
            // A concurrent first enrollment wrote its own generation last.
            accounts.setUserData(ACCOUNT, EnrollmentAccountReceiver.GENERATION_USERDATA, "last-write");
        }
        enrollment.join(TimeUnit.SECONDS.toMillis(10));
        assertFalse(enrollment.isAlive());
        assertNull(failure[0]);
        assertEquals(accounts.getUserData(ACCOUNT, EnrollmentAccountReceiver.GENERATION_USERDATA), store.getGeneration(ID));
    }

    @Test @Config(shadows = ReAddDuringLookup.class)
    public void sweepKeepsEnrollmentOfAccountReAddedAfterItsAbsenceCheck() throws Exception {
        Account other = new Account("second@example.invalid", AuthConstants.WORK_ACCOUNT_TYPE);
        String otherId = other.type + ":" + other.name;
        store.applySnapshot(otherId, Collections.emptyList(), null, "removed-account");
        ReAddDuringLookup.hook = () -> {
            store.removeAccount(otherId);
            try {
                store.applySnapshot(otherId, Collections.emptyList(), null, "re-added-account");
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        };
        try {
            CryptAuthRequestsKt.enrollCryptAuthKeys(context, ACCOUNT, new JSONObject(), new SyncOnly());
        } finally {
            ReAddDuringLookup.hook = null;
        }
        assertEquals("re-added-account", store.getGeneration(otherId));
    }

    /** Sync-only responses for the three enrolled key names: no actions, no new keys. */
    private static final class SyncOnly implements EnrollmentProtocol.Transport {
        @Override public JSONObject sync(JSONObject request) throws Exception {
            return new JSONObject().put("randomSessionId", "AQID")
                    .put("syncSingleKeyResponses", new JSONArray().put(new JSONObject()).put(new JSONObject()).put(new JSONObject()));
        }
        @Override public JSONObject enroll(JSONObject request) {
            throw new AssertionError("Sync-only must not enroll");
        }
    }

    /** Lets another work account finish removal, re-add and enrollment right after the sweep finds it absent. */
    @Implements(AccountManager.class)
    public static class ReAddDuringLookup extends ShadowAccountManager {
        static volatile Runnable hook;
        @Implementation protected Account[] getAccountsByType(String type) {
            Account[] result = super.getAccountsByType(type);
            Runnable pending = hook;
            if (pending != null && AuthConstants.WORK_ACCOUNT_TYPE.equals(type)) {
                hook = null;
                pending.run();
            }
            return result;
        }
    }

    /** Returns once the thread is parked inside {@link EnrollmentStore#lockAccount}. */
    private static void awaitLockWait(Thread thread) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (thread.getState() == Thread.State.WAITING) {
                for (StackTraceElement frame : thread.getStackTrace()) {
                    if (frame.getClassName().equals(EnrollmentStore.class.getName()) && frame.getMethodName().equals("lockAccount")) return;
                }
            }
            Thread.sleep(5);
        }
        fail("Enrollment did not wait for the enrollment lock");
    }
}
