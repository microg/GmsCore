/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.cryptauth;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.HandlerThread;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.microg.gms.auth.AuthConstants;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class EnrollmentAccountReceiverTest {
    private static final Account ACCOUNT = new Account("first@example.invalid", AuthConstants.DEFAULT_ACCOUNT_TYPE);
    private static final String ID = ACCOUNT.type + ":" + ACCOUNT.name;
    private Context context;
    private EnrollmentStore store;
    private HandlerThread delivery;
    private Handler handler;
    private EnrollmentAccountReceiver receiver;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        store = new EnrollmentStore(context);
        delivery = new HandlerThread("broadcast-delivery");
        delivery.start();
        handler = new Handler(delivery.getLooper());
        receiver = new EnrollmentAccountReceiver();
        context.registerReceiver(receiver, new IntentFilter(AccountManager.ACTION_ACCOUNT_REMOVED), null, handler);
    }

    @After public void tearDown() {
        context.unregisterReceiver(receiver);
        delivery.quitSafely();
        store.close();
    }

    @Test public void removalKeepsEnrollmentOfAccountReAddedWhileWaitingForLock() throws Exception {
        Thread waiting;
        try (EnrollmentStore.AccountLock ignored = store.lockAccount(ID)) {
            context.sendBroadcast(removed());
            waiting = awaitLockWait();
            AccountManager.get(context).addAccountExplicitly(ACCOUNT, null, null);
            AccountManager.get(context).setUserData(ACCOUNT, EnrollmentAccountReceiver.GENERATION_USERDATA, "re-added");
            store.applySnapshot(ID, Collections.emptyList(), null, "re-added");
        }
        awaitCleanupDone(waiting);
        assertEquals("re-added", store.getGeneration(ID));
    }

    @Test public void removalErasesEnrollmentOfAbsentAccount() throws Exception {
        store.applySnapshot(ID, Collections.emptyList(), null, "removed");
        context.sendBroadcast(removed());
        awaitErased();
    }

    @Test public void deliveryThreadIsNotBlockedWhileEnrollmentHoldsTheLock() throws Exception {
        store.applySnapshot(ID, Collections.emptyList(), null, "removed");
        CountDownLatch locked = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread enrollment = new Thread(() -> {
            try (EnrollmentStore.AccountLock ignored = store.lockAccount(ID)) {
                locked.countDown();
                release.await();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        enrollment.start();
        try {
            assertTrue(locked.await(10, TimeUnit.SECONDS));
            context.sendBroadcast(removed());
            CountDownLatch delivered = new CountDownLatch(1);
            handler.post(delivered::countDown);
            assertTrue("onReceive waited for the enrollment lock", delivered.await(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            enrollment.join(TimeUnit.SECONDS.toMillis(10));
        }
        awaitErased();
    }

    private static Intent removed() {
        return new Intent(AccountManager.ACTION_ACCOUNT_REMOVED)
                .putExtra(AccountManager.KEY_ACCOUNT_NAME, ACCOUNT.name)
                .putExtra(AccountManager.KEY_ACCOUNT_TYPE, ACCOUNT.type);
    }

    private void awaitErased() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (store.getGeneration(ID) != null) {
            if (System.nanoTime() > deadline) fail("Removed account enrollment was not erased");
            Thread.sleep(5);
        }
    }

    /** Returns the thread parked inside {@link EnrollmentStore#lockAccount} for the removal cleanup. */
    private static Thread awaitLockWait() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            for (Map.Entry<Thread, StackTraceElement[]> thread : Thread.getAllStackTraces().entrySet()) {
                if (thread.getKey().getState() != Thread.State.WAITING || !inReceiver(thread.getValue())) continue;
                for (StackTraceElement frame : thread.getValue()) {
                    if (frame.getClassName().equals(EnrollmentStore.class.getName()) && frame.getMethodName().equals("lockAccount")) return thread.getKey();
                }
            }
            Thread.sleep(5);
        }
        throw new AssertionError("Receiver did not wait for the enrollment lock");
    }

    private static void awaitCleanupDone(Thread thread) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (thread.isAlive() && inReceiver(thread.getStackTrace())) {
            if (System.nanoTime() > deadline) fail("Removal cleanup did not finish");
            Thread.sleep(5);
        }
    }

    private static boolean inReceiver(StackTraceElement[] frames) {
        for (StackTraceElement frame : frames) {
            if (frame.getClassName().startsWith(EnrollmentAccountReceiver.class.getName())) return true;
        }
        return false;
    }
}
