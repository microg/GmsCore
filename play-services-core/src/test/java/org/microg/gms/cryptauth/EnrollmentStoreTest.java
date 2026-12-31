/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.cryptauth;

import android.content.Context;
import android.content.ContextWrapper;
import android.database.sqlite.SQLiteDatabase;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class EnrollmentStoreTest {
    private static final String ACCOUNT = "first@example.invalid";
    private static final String OTHER_ACCOUNT = "second@example.invalid";
    private static final String GENERATION = "test-account-generation";
    private Context context;
    private EnrollmentStore store;

    @Before public void setUp() throws Exception {
        context = RuntimeEnvironment.getApplication();
        store = new EnrollmentStore(context);
    }

    @After public void tearDown() throws Exception {
        store.close();
    }

    @Test public void pendingRequestAndKeyMaterialSurviveRestartWithoutBecomingEnrolled() throws Exception {
        EnrollmentStore.Key key = key("software", 7, true, 0);
        byte[] request = bytes("{\"session\":\"synthetic-session\",\"proof\":\"synthetic-proof\"}");
        byte[] policy = bytes("{\"version\":4}");
        store.stagePending(ACCOUNT, new EnrollmentStore.Pending(request, Collections.singletonList(key), policy), GENERATION);
        reopen();

        assertTrue(store.enumerate(ACCOUNT).isEmpty());
        assertNull(store.getPolicy(ACCOUNT));
        EnrollmentStore.Pending pending = store.getPending(ACCOUNT);
        assertArrayEquals(request, pending.request);
        assertArrayEquals(policy, pending.policy);
        assertKeyEquals(key, pending.keys.get(0));

        EnrollmentStore.Pending retry = store.stagePending(ACCOUNT, new EnrollmentStore.Pending(
                bytes("different-request"), Collections.singletonList(key("replacement", 8, true, 0)), null), GENERATION);
        assertArrayEquals(request, retry.request);
        assertKeyEquals(key, retry.keys.get(0));
        assertTrue(store.enumerate(ACCOUNT).isEmpty());
    }

    @Test public void commitAtomicallyAppliesDeletionDeactivationNewKeysAndPolicy() throws Exception {
        EnrollmentStore.Key removed = key("deleted", 1, true, 0);
        EnrollmentStore.Key deactivated = key("retained", 2, true, 0);
        store.applySnapshot(ACCOUNT, Arrays.asList(removed, deactivated), bytes("{\"version\":1}"), GENERATION);
        store.applySnapshot(OTHER_ACCOUNT, Collections.singletonList(removed), bytes("{\"version\":8}"), GENERATION);
        EnrollmentStore.Key inactive = key("retained", 2, false, 0);
        EnrollmentStore.Key created = key("new", 3, true, 0);
        byte[] request = bytes("enroll-request");
        byte[] nextPolicy = bytes("{\"version\":2}");
        store.stagePending(ACCOUNT, new EnrollmentStore.Pending(request, Arrays.asList(inactive, created), nextPolicy), GENERATION);

        assertEquals(2, store.enumerate(ACCOUNT).size());
        assertArrayEquals(bytes("{\"version\":1}"), store.getPolicy(ACCOUNT));
        store.commitPending(ACCOUNT, request, GENERATION);
        reopen();

        List<EnrollmentStore.Key> enrolled = store.enumerate(ACCOUNT);
        assertEquals(2, enrolled.size());
        assertKeyEquals(created, find(enrolled, "new"));
        assertKeyEquals(inactive, find(enrolled, "retained"));
        assertNull(store.getPending(ACCOUNT));
        assertArrayEquals(nextPolicy, store.getPolicy(ACCOUNT));
        assertKeyEquals(removed, store.enumerate(OTHER_ACCOUNT).get(0));
        assertArrayEquals(bytes("{\"version\":8}"), store.getPolicy(OTHER_ACCOUNT));
    }

    @Test public void wrongResponseAndSyncSnapshotCannotClobberPendingEnrollment() throws Exception {
        EnrollmentStore.Key original = key("software", 1, true, 0);
        store.applySnapshot(ACCOUNT, Collections.singletonList(original), bytes("old-policy"), GENERATION);
        store.stagePending(ACCOUNT, new EnrollmentStore.Pending(bytes("request"),
                Collections.singletonList(key("replacement", 2, true, 0)), bytes("new-policy")), GENERATION);

        assertRejected(() -> store.commitPending(ACCOUNT, bytes("unrelated-request"), GENERATION));
        assertRejected(() -> store.applySnapshot(ACCOUNT, Collections.emptyList(), null, GENERATION));
        reopen();
        assertKeyEquals(original, store.enumerate(ACCOUNT).get(0));
        assertArrayEquals(bytes("old-policy"), store.getPolicy(ACCOUNT));
        assertArrayEquals(bytes("request"), store.getPending(ACCOUNT).request);
    }

    @Test public void invalidSnapshotRollsBackWholeUpdateAndLeavesRetryAvailable() throws Exception {
        EnrollmentStore.Key original = key("old", 1, true, 0);
        store.applySnapshot(ACCOUNT, Collections.singletonList(original), bytes("old-policy"), GENERATION);
        EnrollmentStore.Key duplicate = key("new", 2, true, 0);
        try {
            store.stagePending(ACCOUNT, new EnrollmentStore.Pending(bytes("bad-request"),
                    Arrays.asList(duplicate, duplicate), bytes("new-policy")), GENERATION);
            fail("Duplicate key identity must be rejected");
        } catch (RuntimeException expected) {
            assertKeyEquals(original, store.enumerate(ACCOUNT).get(0));
            assertArrayEquals(bytes("old-policy"), store.getPolicy(ACCOUNT));
            assertNull(store.getPending(ACCOUNT));
        }
    }

    @Test public void invalidSyncSnapshotCannotPartiallyDeleteExistingKeysOrPolicy() throws Exception {
        EnrollmentStore.Key original = key("old", 1, true, 0);
        store.applySnapshot(ACCOUNT, Collections.singletonList(original), bytes("old-policy"), GENERATION);
        EnrollmentStore.Key duplicate = key("new", 2, true, 0);
        try {
            store.applySnapshot(ACCOUNT, Arrays.asList(duplicate, duplicate), bytes("new-policy"), GENERATION);
            fail("Duplicate key identity must be rejected");
        } catch (RuntimeException expected) {
            reopen();
            assertKeyEquals(original, store.enumerate(ACCOUNT).get(0));
            assertArrayEquals(bytes("old-policy"), store.getPolicy(ACCOUNT));
        }
    }

    @Test public void asymmetricAndSymmetricMaterialKeepTheirNullableRepresentation() throws Exception {
        EnrollmentStore.Key asymmetric = new EnrollmentStore.Key("asymmetric", new byte[]{1}, 4,
                new byte[]{11}, new byte[]{12}, null, true, 0, null);
        EnrollmentStore.Key symmetric = new EnrollmentStore.Key("symmetric", new byte[]{2}, 2,
                null, null, new byte[]{13}, true, 0, null);
        store.applySnapshot(ACCOUNT, Arrays.asList(asymmetric, symmetric), null, GENERATION);
        reopen();
        assertKeyEquals(asymmetric, find(store.enumerate(ACCOUNT), "asymmetric"));
        assertKeyEquals(symmetric, find(store.enumerate(ACCOUNT), "symmetric"));
    }

    @Test public void counterIsReservedBeforeUseAndSurvivesRestartAndKeyRotation() throws Exception {
        EnrollmentStore.Key first = key("software", 1, true, 0);
        store.applySnapshot(ACCOUNT, Collections.singletonList(first), null, GENERATION);
        assertEquals(1, store.reserveCounter(ACCOUNT, first.name, first.handle));
        reopen();
        assertEquals(2, store.reserveCounter(ACCOUNT, first.name, first.handle));
        store.applySnapshot(ACCOUNT, Collections.emptyList(), null, GENERATION);
        EnrollmentStore.Key rotated = key("software", 2, true, 0);
        store.applySnapshot(ACCOUNT, Collections.singletonList(rotated), null, GENERATION);
        assertEquals(3, store.reserveCounter(ACCOUNT, rotated.name, rotated.handle));
        assertEquals(3, store.enumerate(ACCOUNT).get(0).counter);
    }

    @Test public void differentSigningKeysShareOneAccountCounter() throws Exception {
        EnrollmentStore.Key first = key("first-key", 1, true, 0);
        EnrollmentStore.Key second = key("second-key", 2, true, 0);
        store.applySnapshot(ACCOUNT, Arrays.asList(first, second), null, GENERATION);
        assertEquals(1, store.reserveCounter(ACCOUNT, first.name, first.handle));
        assertEquals(2, store.reserveCounter(ACCOUNT, second.name, second.handle));
        reopen();
        for (EnrollmentStore.Key key : store.enumerate(ACCOUNT)) assertEquals(2, key.counter);
    }

    @Test public void committingAnOlderPendingSnapshotCannotRollBackReservedCounter() throws Exception {
        EnrollmentStore.Key key = key("software", 1, true, 0);
        store.applySnapshot(ACCOUNT, Collections.singletonList(key), null, GENERATION);
        store.stagePending(ACCOUNT, new EnrollmentStore.Pending(bytes("request"), Collections.singletonList(key), null), GENERATION);
        assertEquals(1, store.reserveCounter(ACCOUNT, key.name, key.handle));
        store.commitPending(ACCOUNT, bytes("request"), GENERATION);
        assertEquals(2, store.reserveCounter(ACCOUNT, key.name, key.handle));
    }

    @Test public void counterReservationsAcrossStoreInstancesAreUnique() throws Exception {
        EnrollmentStore.Key first = key("software", 1, true, 0);
        store.applySnapshot(ACCOUNT, Collections.singletonList(first), null, GENERATION);
        try (EnrollmentStore other = new EnrollmentStore(context)) {
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Callable<Long> reserveFirst = () -> store.reserveCounter(ACCOUNT, first.name, first.handle);
                Callable<Long> reserveSecond = () -> other.reserveCounter(ACCOUNT, first.name, first.handle);
                Future<Long> firstReservation = executor.submit(reserveFirst);
                Future<Long> secondReservation = executor.submit(reserveSecond);
                Set<Long> counters = new HashSet<>(Arrays.asList(
                        firstReservation.get(5, TimeUnit.SECONDS), secondReservation.get(5, TimeUnit.SECONDS)));
                assertEquals(new HashSet<>(Arrays.asList(1L, 2L)), counters);
                assertEquals(3, store.reserveCounter(ACCOUNT, first.name, first.handle));
            } finally {
                executor.shutdownNow();
            }
        }
    }

    @Test public void inactiveMissingAndExhaustedCountersAreRejectedWithoutWrapping() throws Exception {
        EnrollmentStore.Key inactive = key("inactive", 1, false, 0);
        store.applySnapshot(ACCOUNT, Collections.singletonList(inactive), null, GENERATION);
        assertRejected(() -> store.reserveCounter(ACCOUNT, inactive.name, inactive.handle));
        assertRejected(() -> store.reserveCounter(OTHER_ACCOUNT, inactive.name, inactive.handle));
        EnrollmentStore.Key exhausted = key("software", 2, true, 0xffffffffL);
        store.applySnapshot(ACCOUNT, Collections.singletonList(exhausted), null, GENERATION);
        assertRejected(() -> store.reserveCounter(ACCOUNT, exhausted.name, exhausted.handle));
        reopen();
        assertEquals(0xffffffffL, store.enumerate(ACCOUNT).get(0).counter);
    }

    @Test public void instanceIdIsGlobalStableAndIndependentOfAccountRemoval() throws Exception {
        assertNull(store.getInstanceId());
        assertEquals("synthetic-instance-id", store.getOrCreateInstanceId("synthetic-instance-id"));
        store.applySnapshot(ACCOUNT, Collections.singletonList(key("software", 1, true, 0)), null, GENERATION);
        store.removeAccount(ACCOUNT);
        reopen();
        assertEquals("synthetic-instance-id", store.getInstanceId());
        assertEquals("synthetic-instance-id", store.getOrCreateInstanceId("ignored-second-candidate"));
    }

    @Test public void accountRemovalErasesPendingKeysPoliciesAndCounterOnlyForThatAccount() throws Exception {
        EnrollmentStore.Key key = key("software", 1, true, 0);
        store.applySnapshot(ACCOUNT, Collections.singletonList(key), bytes("account-policy"), GENERATION);
        store.applySnapshot(OTHER_ACCOUNT, Collections.singletonList(key), bytes("other-policy"), GENERATION);
        store.stagePending(ACCOUNT, new EnrollmentStore.Pending(bytes("request"), Collections.singletonList(key), null), GENERATION);
        store.reserveCounter(ACCOUNT, key.name, key.handle);
        store.removeAccount(ACCOUNT);
        reopen();

        assertTrue(store.enumerate(ACCOUNT).isEmpty());
        assertNull(store.getPolicy(ACCOUNT));
        assertNull(store.getPending(ACCOUNT));
        assertEquals(Collections.singletonList(OTHER_ACCOUNT), store.enumerateAccounts());
        assertKeyEquals(key, store.enumerate(OTHER_ACCOUNT).get(0));
        assertArrayEquals(bytes("other-policy"), store.getPolicy(OTHER_ACCOUNT));
        assertEquals(1, store.reserveCounter(OTHER_ACCOUNT, key.name, key.handle));
    }

    @Test @Config(sdk = 19) public void preLollipopPrivateFilesStoragePersistsWithoutNoBackupApi() throws Exception {
        store.applySnapshot(ACCOUNT, Collections.singletonList(key("software", 1, true, 0)), null, GENERATION);
        reopen();
        assertEquals("software", store.enumerate(ACCOUNT).get(0).name);
        assertTrue(new File(context.getFilesDir(), "cryptauth/enrollment.db").isFile());
    }

    @Test public void osUpgradeKeepsPrivateLegacyKeysCountersPendingRequestAndInstanceId() throws Exception {
        store.close();
        Context legacyContext = new ContextWrapper(context) {
            @Override public File getNoBackupFilesDir() { return getFilesDir(); }
        };
        store = new EnrollmentStore(legacyContext);
        EnrollmentStore.Key key = key("software", 1, true, 0);
        store.applySnapshot(ACCOUNT, Collections.singletonList(key), null, GENERATION);
        store.getOrCreateInstanceId("legacy-instance");
        assertEquals(1, store.reserveCounter(ACCOUNT, key.name, key.handle));
        store.stagePending(ACCOUNT, new EnrollmentStore.Pending(bytes("legacy-request"),
                store.enumerate(ACCOUNT), null), GENERATION);
        reopen();
        assertEquals("legacy-instance", store.getInstanceId());
        assertArrayEquals(bytes("legacy-request"), store.getPending(ACCOUNT).request);
        assertEquals(2, store.reserveCounter(ACCOUNT, key.name, key.handle));
        assertTrue(new File(context.getFilesDir(), "cryptauth/enrollment.db").isFile());
        assertFalse(new File(context.getNoBackupFilesDir(), "cryptauth/enrollment.db").exists());
    }

    @Test public void modernStorageKeepsPendingSecretsOutsideBackupFilesAndDatabases() throws Exception {
        store.stagePending(ACCOUNT, new EnrollmentStore.Pending(bytes("request"),
                Collections.singletonList(key("software", 1, true, 0)), null), GENERATION);
        assertTrue(new File(context.getNoBackupFilesDir(), "cryptauth/enrollment.db").isFile());
        assertFalse(new File(context.getFilesDir(), "cryptauth/enrollment.db").exists());
        assertFalse(context.getDatabasePath("enrollment.db").exists());
    }

    @Test public void legacyStateMigratesWithoutTypedPrimaryKeyCollision() throws Exception {
        File path = new File(context.getNoBackupFilesDir(), "cryptauth/enrollment.db");
        path.getParentFile().mkdirs();
        SQLiteDatabase existing = SQLiteDatabase.openDatabase(path.getAbsolutePath(), null, SQLiteDatabase.CREATE_IF_NECESSARY);
        // Version 1 already had every table; the v1->v2 upgrade only adds accounts.generation.
        existing.execSQL("CREATE TABLE installation(name TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)");
        existing.execSQL("CREATE TABLE accounts(account TEXT PRIMARY KEY NOT NULL, policy BLOB, counter INTEGER NOT NULL)");
        existing.execSQL("CREATE TABLE pending(account TEXT PRIMARY KEY NOT NULL, request BLOB NOT NULL, policy BLOB)");
        existing.execSQL("CREATE TABLE keys(account TEXT NOT NULL, staged INTEGER NOT NULL, name TEXT NOT NULL, " +
                "handle BLOB NOT NULL, key_type INTEGER NOT NULL, private_key BLOB, public_key BLOB, symmetric_key BLOB, " +
                "active INTEGER NOT NULL, counter INTEGER NOT NULL, policy BLOB, PRIMARY KEY(account, staged, name, handle))");
        existing.execSQL("INSERT INTO accounts(account, counter) VALUES (?, 0)", new Object[]{ACCOUNT});
        existing.setVersion(1);
        existing.close();
        String typed = "com.google:" + ACCOUNT;
        store.bindLegacyAccount(typed, ACCOUNT, GENERATION);
        assertEquals(GENERATION, store.getGeneration(typed));
    }

    @Test public void staleGenerationCannotReplayOrCommitEnrollment() throws Exception {
        store.applySnapshot(ACCOUNT, Collections.singletonList(key("software", 1, true, 0)), null, GENERATION);
        try {
            store.verifyAccountGeneration(ACCOUNT, "replacement");
            fail("A replacement account must not inherit key state");
        } catch (IOException expected) {
            assertEquals(1, store.enumerate(ACCOUNT).size());
        }
        store.removeAccount(ACCOUNT);
        store.stagePending(ACCOUNT, new EnrollmentStore.Pending(bytes("request"),
                Collections.singletonList(key("new", 2, true, 0)), null), "replacement");
        try {
            store.commitPending(ACCOUNT, bytes("request"), GENERATION);
            fail("A stale pending enrollment must not commit");
        } catch (IOException expected) {
            assertTrue(store.enumerate(ACCOUNT).isEmpty());
            assertNotNull(store.getPending(ACCOUNT));
        }
    }

    private void reopen() throws Exception {
        store.close();
        store = new EnrollmentStore(context);
    }

    private static EnrollmentStore.Key key(String name, int handle, boolean active, long counter) {
        return new EnrollmentStore.Key(name, new byte[]{(byte) handle}, 4,
                new byte[]{11, (byte) handle}, new byte[]{12, (byte) handle},
                new byte[]{13, (byte) handle}, active, counter, bytes("{\"synthetic\":true}"));
    }

    private static EnrollmentStore.Key find(List<EnrollmentStore.Key> keys, String name) {
        for (EnrollmentStore.Key key : keys) if (key.name.equals(name)) return key;
        throw new AssertionError("Expected enrolled key not found");
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static void assertKeyEquals(EnrollmentStore.Key expected, EnrollmentStore.Key actual) {
        assertEquals(expected.name, actual.name);
        assertArrayEquals(expected.handle, actual.handle);
        assertEquals(expected.keyType, actual.keyType);
        assertArrayEquals(expected.privateKey, actual.privateKey);
        assertArrayEquals(expected.publicKey, actual.publicKey);
        assertArrayEquals(expected.symmetricKey, actual.symmetricKey);
        assertEquals(expected.active, actual.active);
        assertEquals(expected.counter, actual.counter);
        assertArrayEquals(expected.policy, actual.policy);
    }

    private static void assertRejected(ThrowingRunnable operation) {
        try {
            operation.run();
            fail("Unsafe enrollment-state change must be rejected");
        } catch (IllegalStateException | IOException expected) {
            // Rejection must leave the durable state available to the caller.
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
