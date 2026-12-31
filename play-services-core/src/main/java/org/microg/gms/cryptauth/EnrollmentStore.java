/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.cryptauth;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDoneException;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;
import android.os.Build;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * App-private CryptAuth state, excluded from platform backup. This is not encrypted storage and
 * does not provide hardware-backed keys or protection against privileged filesystem rollback.
 * Callers must not log the returned key material, account policies, or pending request bodies.
 */
public final class EnrollmentStore implements Closeable {
    private static final long MAX_COUNTER = 0xffffffffL;
    private static final ConcurrentHashMap<String, ConcurrentHashMap<String, Object>> LOCKS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ReentrantLock> FILE_LOCKS = new ConcurrentHashMap<>();
    private static final String[] KEY_COLUMNS = {
            "name", "handle", "key_type", "private_key", "public_key", "symmetric_key", "active", "counter", "policy"
    };

    private final Helper helper;
    private final ConcurrentHashMap<String, Object> accountLocks;
    private final File lockDirectory;

    public EnrollmentStore(Context context) {
        File legacyDirectory = new File(context.getFilesDir(), "cryptauth");
        // Keep an API19/20 installation in its backup-excluded location after an OS upgrade.
        File directory = Build.VERSION.SDK_INT >= 21 && !new File(legacyDirectory, "enrollment.db").exists()
                ? new File(context.getNoBackupFilesDir(), "cryptauth") : legacyDirectory;
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IllegalStateException("Cannot create private enrollment storage");
        }
        String path = new File(directory, "enrollment.db").getAbsolutePath();
        ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();
        ConcurrentHashMap<String, Object> existing = LOCKS.putIfAbsent(path, locks);
        accountLocks = existing != null ? existing : locks;
        lockDirectory = new File(directory, "locks");
        helper = new Helper(context, path);
    }

    /** A detached key snapshot. Byte arrays belong to the caller, never to the database. */
    public static final class Key {
        public final String name;
        public final byte[] handle;
        /** Raw CryptAuth protobuf KeyType number, not an enum ordinal. */
        public final int keyType;
        /** PKCS#8 private key, or null for a symmetric key. */
        public final byte[] privateKey;
        /** Serialized GenericPublicKey, or null for a symmetric key. */
        public final byte[] publicKey;
        public final byte[] symmetricKey;
        public final boolean active;
        /** Account-wide FIDO counter high-water mark, mirrored into enrolled keys. */
        public final long counter;
        /** Opaque UTF-8 policy JSON supplied by the protocol. */
        public final byte[] policy;

        public Key(String name, byte[] handle, int keyType, byte[] privateKey, byte[] publicKey,
                   byte[] symmetricKey, boolean active, long counter, byte[] policy) {
            if (counter < 0 || counter > MAX_COUNTER) {
                throw new IllegalArgumentException("Counter outside unsigned 32-bit range");
            }
            this.name = name;
            this.handle = handle;
            this.keyType = keyType;
            this.privateKey = privateKey;
            this.publicKey = publicKey;
            this.symmetricKey = symmetricKey;
            this.active = active;
            this.counter = counter;
            this.policy = policy;
        }
    }

    /** Exact request bytes and the complete snapshot to install only after successful enrollment. */
    public static final class Pending {
        public final byte[] request;
        public final List<Key> keys;
        public final byte[] policy;

        public Pending(byte[] request, List<Key> keys, byte[] policy) {
            this.request = request;
            this.keys = Collections.unmodifiableList(new ArrayList<>(keys));
            this.policy = policy;
        }
    }

    /** Hold this monitor across read, request preparation, RPC, and commit on an IO worker. */
    public Object getAccountLock(String account) {
        Object existing = accountLocks.get(account);
        if (existing != null) return existing;
        Object candidate = new Object();
        existing = accountLocks.putIfAbsent(account, candidate);
        return existing != null ? existing : candidate;
    }

    /** An OS-level lock shared by the app's auth processes. */
    public AccountLock lockAccount(String account) throws IOException {
        String digest;
        try {
            if (!lockDirectory.isDirectory() && !lockDirectory.mkdirs() && !lockDirectory.isDirectory())
                throw new IOException("Cannot create enrollment lock directory");
            digest = android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(account.getBytes(StandardCharsets.UTF_8)), android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING | android.util.Base64.NO_WRAP);
        } catch (java.security.GeneralSecurityException e) { throw new IOException(e); }
        File path = new File(lockDirectory, digest);
        ReentrantLock candidate = new ReentrantLock();
        ReentrantLock existing = FILE_LOCKS.putIfAbsent(path.getAbsolutePath(), candidate);
        ReentrantLock processLock = existing == null ? candidate : existing;
        processLock.lock();
        try { return new AccountLock(new RandomAccessFile(path, "rw"), processLock); }
        catch (IOException | RuntimeException e) { processLock.unlock(); throw e; }
    }

    public static final class AccountLock implements Closeable {
        private final RandomAccessFile file;
        private final FileChannel channel;
        private final FileLock lock;
        private final ReentrantLock processLock;
        private AccountLock(RandomAccessFile file, ReentrantLock processLock) throws IOException {
            this.processLock = processLock;
            this.file = file;
            channel = file.getChannel();
            try {
                lock = channel.lock();
            } catch (IOException | RuntimeException e) {
                try { channel.close(); } finally { file.close(); }
                throw e;
            }
        }
        @Override public void close() throws IOException {
            try { lock.release(); } finally {
                try { channel.close(); } finally { try { file.close(); } finally { processLock.unlock(); } }
            }
        }
    }

    public String getGeneration(String account) {
        synchronized (getAccountLock(account)) {
            try (Cursor cursor = helper.getReadableDatabase().query("accounts", new String[]{"generation"},
                    "account = ?", new String[]{account}, null, null, null)) {
                return cursor.moveToFirst() && !cursor.isNull(0) ? cursor.getString(0) : null;
            }
        }
    }

    public void verifyAccountGeneration(String account, String generation) throws IOException {
        synchronized (getAccountLock(account)) {
            SQLiteDatabase database = helper.getWritableDatabase();
            database.beginTransaction();
            try {
                if (!requireAccountGeneration(database, account, generation)) throw new IOException("Enrollment account changed");
                database.setTransactionSuccessful();
            } finally {
                database.endTransaction();
            }
        }
    }

    public List<Key> enumerate(String account) {
        synchronized (getAccountLock(account)) {
            return readKeys(helper.getReadableDatabase(), account, false);
        }
    }

    public List<String> enumerateAccounts() {
        List<String> accounts = new ArrayList<>();
        try (Cursor cursor = helper.getReadableDatabase().query("accounts", new String[]{"account"},
                null, null, null, null, "account")) {
            while (cursor.moveToNext()) accounts.add(cursor.getString(0));
        }
        return accounts;
    }

    public byte[] getPolicy(String account) {
        synchronized (getAccountLock(account)) {
            try (Cursor cursor = helper.getReadableDatabase().query("accounts", new String[]{"policy"},
                    "account = ?", new String[]{account}, null, null, null)) {
                return cursor.moveToFirst() ? cursor.getBlob(0) : null;
            }
        }
    }

    public Pending getPending(String account) {
        synchronized (getAccountLock(account)) {
            SQLiteDatabase database = helper.getWritableDatabase();
            database.beginTransaction();
            try {
                Pending pending = readPending(database, account);
                database.setTransactionSuccessful();
                return pending;
            } finally {
                database.endTransaction();
            }
        }
    }

    /** A pending request belongs to exactly one account-add generation. */
    public Pending stagePending(String account, Pending candidate, String generation) throws IOException {
        synchronized (getAccountLock(account)) {
            SQLiteDatabase database = helper.getWritableDatabase();
            database.beginTransaction();
            try {
                Pending existing = readPending(database, account);
                if (existing != null) {
                    database.setTransactionSuccessful();
                    return existing;
                }
                if (!requireAccountGeneration(database, account, generation)) throw new IOException("Enrollment account changed");
                ContentValues values = new ContentValues();
                values.put("account", account);
                values.put("request", candidate.request);
                values.put("policy", candidate.policy);
                database.insertOrThrow("pending", null, values);
                writeKeys(database, account, true, candidate.keys, readCounter(database, account));
                Pending staged = readPending(database, account);
                database.setTransactionSuccessful();
                return staged;
            } finally {
                database.endTransaction();
            }
        }
    }

    /** The caller must first validate the successful response to this exact request. */
    public void commitPending(String account, byte[] expectedRequest, String generation) throws IOException {
        synchronized (getAccountLock(account)) {
            SQLiteDatabase database = helper.getWritableDatabase();
            database.beginTransaction();
            try {
                Pending pending = readPending(database, account);
                if (pending == null || !Arrays.equals(pending.request, expectedRequest)) {
                    throw new IllegalStateException("Pending enrollment does not match response");
                }
                if (!requireAccountGeneration(database, account, generation)) throw new IOException("Enrollment account changed");
                installSnapshot(database, account, pending.keys, pending.policy);
                database.delete("keys", "account = ? AND staged = 1", new String[]{account});
                database.delete("pending", "account = ?", new String[]{account});
                database.setTransactionSuccessful();
            } finally {
                database.endTransaction();
            }
        }
    }

    /** Discard only an uncommitted request and its staged keys after the server permanently rejects it. */
    public void discardPending(String account, String generation) throws IOException {
        synchronized (getAccountLock(account)) {
            SQLiteDatabase database = helper.getWritableDatabase();
            database.beginTransaction();
            try {
                if (!requireAccountGeneration(database, account, generation)) throw new IOException("Enrollment account changed");
                database.delete("keys", "account = ? AND staged = 1", new String[]{account});
                database.delete("pending", "account = ?", new String[]{account});
                database.setTransactionSuccessful();
            } finally {
                database.endTransaction();
            }
        }
    }

    /** Apply SyncKeys-only deletions, deactivations, and policy changes without an enrollment RPC. */
    public void applySnapshot(String account, List<Key> keys, byte[] policy, String generation) throws IOException {
        synchronized (getAccountLock(account)) {
            SQLiteDatabase database = helper.getWritableDatabase();
            database.beginTransaction();
            try {
                if (readPending(database, account) != null) {
                    throw new IllegalStateException("Cannot replace keys during pending enrollment");
                }
                if (!requireAccountGeneration(database, account, generation)) throw new IOException("Enrollment account changed");
                installSnapshot(database, account, keys, policy);
                database.setTransactionSuccessful();
            } finally {
                database.endTransaction();
            }
        }
    }

    /**
     * Durably consume the next counter before signing; failures after this call leave a safe gap.
     * Stock auek.f initializes the account's FIDO feature metadata to zero and then increments;
     * cjsy.a uses that returned value in ckhq's unsigned 32-bit authenticatorData counter.
     */
    public long reserveCounter(String account, String name, byte[] handle) {
        synchronized (getAccountLock(account)) {
            SQLiteDatabase database = helper.getWritableDatabase();
            database.beginTransaction();
            try {
                try (SQLiteStatement statement = database.compileStatement(
                        "SELECT active FROM keys WHERE account = ? AND staged = 0 AND name = ? AND handle = ?")) {
                    statement.bindString(1, account);
                    statement.bindString(2, name);
                    statement.bindBlob(3, handle);
                    try {
                        if (statement.simpleQueryForLong() != 1) {
                            throw new IllegalStateException("Signing key is not active");
                        }
                    } catch (SQLiteDoneException e) {
                        throw new IllegalStateException("Signing key is not enrolled");
                    }
                }
                long counter = readCounter(database, account);
                if (counter == MAX_COUNTER) throw new IllegalStateException("Signature counter exhausted");
                long reserved = counter + 1;
                ContentValues values = new ContentValues();
                values.put("counter", reserved);
                database.update("accounts", values, "account = ?", new String[]{account});
                database.update("keys", values, "account = ? AND staged = 0", new String[]{account});
                database.setTransactionSuccessful();
                return reserved;
            } finally {
                database.endTransaction();
            }
        }
    }

    /** Remove account-owned keys, pending requests, policies, and the account counter together. */
    public void removeAccount(String account) {
        synchronized (getAccountLock(account)) {
            SQLiteDatabase database = helper.getWritableDatabase();
            database.beginTransaction();
            try {
                database.delete("keys", "account = ?", new String[]{account});
                database.delete("pending", "account = ?", new String[]{account});
                database.delete("accounts", "account = ?", new String[]{account});
                database.setTransactionSuccessful();
            } finally {
                database.endTransaction();
            }
        }
    }

    /** Delete an absent account only if it was not re-added and enrolled after the absence check. */
    public boolean removeAccountIfGeneration(String account, String expectedGeneration) {
        synchronized (getAccountLock(account)) {
            SQLiteDatabase database = helper.getWritableDatabase();
            database.beginTransaction();
            try {
                String[] arguments = {account, expectedGeneration};
                int removed = database.delete("accounts", "account = ? AND generation IS ?", arguments);
                if (removed == 1) {
                    database.delete("keys", "account = ?", new String[]{account});
                    database.delete("pending", "account = ?", new String[]{account});
                }
                database.setTransactionSuccessful();
                return removed == 1;
            } finally {
                database.endTransaction();
            }
        }
    }

    public String getInstanceId() {
        return readInstanceId(helper.getReadableDatabase());
    }

    /** All accounts share one installation identity; a losing concurrent candidate is discarded. */
    public String getOrCreateInstanceId(String candidate) {
        SQLiteDatabase database = helper.getWritableDatabase();
        database.beginTransaction();
        try {
            String existing = readInstanceId(database);
            if (existing == null) {
                ContentValues values = new ContentValues();
                values.put("name", "instance_id");
                values.put("value", candidate);
                database.insertOrThrow("installation", null, values);
            }
            database.setTransactionSuccessful();
            return existing != null ? existing : candidate;
        } finally {
            database.endTransaction();
        }
    }

    @Override public void close() {
        helper.close();
    }

    private static String readInstanceId(SQLiteDatabase database) {
        try (Cursor cursor = database.query("installation", new String[]{"value"},
                "name = ?", new String[]{"instance_id"}, null, null, null)) {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    private static List<Key> readKeys(SQLiteDatabase database, String account, boolean staged) {
        List<Key> keys = new ArrayList<>();
        try (Cursor cursor = database.query("keys", KEY_COLUMNS, "account = ? AND staged = ?",
                new String[]{account, staged ? "1" : "0"}, null, null, "name, handle")) {
            while (cursor.moveToNext()) {
                keys.add(new Key(cursor.getString(0), cursor.getBlob(1), cursor.getInt(2),
                        cursor.getBlob(3), cursor.getBlob(4), cursor.getBlob(5),
                        cursor.getInt(6) == 1, cursor.getLong(7), cursor.getBlob(8)));
            }
        }
        return keys;
    }

    private static Pending readPending(SQLiteDatabase database, String account) {
        try (Cursor cursor = database.query("pending", new String[]{"request", "policy"},
                "account = ?", new String[]{account}, null, null, null)) {
            if (!cursor.moveToFirst()) return null;
            return new Pending(cursor.getBlob(0), readKeys(database, account, true), cursor.getBlob(1));
        }
    }

    private static void ensureAccount(SQLiteDatabase database, String account) {
        database.execSQL("INSERT OR IGNORE INTO accounts(account, counter) VALUES (?, 0)", new Object[]{account});
    }

    private static long readCounter(SQLiteDatabase database, String account) {
        try (Cursor cursor = database.query("accounts", new String[]{"counter"},
                "account = ?", new String[]{account}, null, null, null)) {
            if (!cursor.moveToFirst()) throw new IllegalStateException("Enrollment account is missing");
            return cursor.getLong(0);
        }
    }

    private static void installSnapshot(SQLiteDatabase database, String account, List<Key> keys, byte[] policy) {
        long counter = readCounter(database, account);
        for (Key key : keys) counter = Math.max(counter, key.counter);
        database.delete("keys", "account = ? AND staged = 0", new String[]{account});
        writeKeys(database, account, false, keys, counter);
        ContentValues values = new ContentValues();
        values.put("policy", policy);
        values.put("counter", counter);
        database.update("accounts", values, "account = ?", new String[]{account});
    }

    private static void writeKeys(SQLiteDatabase database, String account, boolean staged, List<Key> keys, long counter) {
        for (Key key : keys) {
            ContentValues values = new ContentValues();
            values.put("account", account);
            values.put("staged", staged ? 1 : 0);
            values.put("name", key.name);
            values.put("handle", key.handle);
            values.put("key_type", key.keyType);
            values.put("private_key", key.privateKey);
            values.put("public_key", key.publicKey);
            values.put("symmetric_key", key.symmetricKey);
            values.put("active", key.active ? 1 : 0);
            values.put("counter", Math.max(counter, key.counter));
            values.put("policy", key.policy);
            database.insertOrThrow("keys", null, values);
        }
    }

    private static boolean requireAccountGeneration(SQLiteDatabase database, String account, String generation) throws IOException {
        if (generation == null || generation.isEmpty()) throw new IOException("Missing enrollment account generation");
        try (Cursor cursor = database.query("accounts", new String[]{"generation"}, "account = ?", new String[]{account}, null, null, null)) {
            if (cursor.moveToFirst()) return generation.equals(cursor.getString(0));
        }
        ContentValues values = new ContentValues();
        values.put("account", account);
        values.put("generation", generation);
        values.put("counter", 0);
        return database.insert("accounts", null, values) != -1;
    }

    /** Bind legacy name-only state once to the currently installed account. */
    public void bindLegacyAccount(String account, String legacyAccount, String generation) throws IOException {
        synchronized (getAccountLock(account)) {
            SQLiteDatabase database = helper.getWritableDatabase();
            database.beginTransaction();
            try {
                try (Cursor cursor = database.query("accounts", new String[]{"generation"}, "account = ?", new String[]{legacyAccount}, null, null, null)) {
                    if (cursor.moveToFirst() && cursor.isNull(0)) {
                        ContentValues values = new ContentValues();
                        values.put("generation", generation);
                        database.update("accounts", values, "account = ?", new String[]{legacyAccount});
                        for (String table : new String[]{"accounts", "pending", "keys"}) {
                            values = new ContentValues();
                            values.put("account", account);
                            database.update(table, values, "account = ?", new String[]{legacyAccount});
                        }
                    }
                }
                if (!requireAccountGeneration(database, account, generation)) throw new IOException("Enrollment account changed");
                database.setTransactionSuccessful();
            } finally {
                database.endTransaction();
            }
        }
    }

    private static final class Helper extends SQLiteOpenHelper {
        Helper(Context context, String path) {
            super(context, path, null, 2);
        }

        @Override public void onConfigure(SQLiteDatabase database) {
            // FULL journals the reservation before returning; secure_delete clears released cells,
            // but neither protects against a privileged rollback or guarantees flash-media erasure.
            database.execSQL("PRAGMA synchronous = FULL");
            try (Cursor cursor = database.rawQuery("PRAGMA secure_delete = ON", null)) {
                cursor.moveToFirst();
            }
        }

        @Override public void onCreate(SQLiteDatabase database) {
            database.execSQL("CREATE TABLE installation(name TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)");
            database.execSQL("CREATE TABLE accounts(account TEXT PRIMARY KEY NOT NULL, generation TEXT, policy BLOB, " +
                    "counter INTEGER NOT NULL CHECK(counter >= 0 AND counter <= 4294967295))");
            database.execSQL("CREATE TABLE pending(account TEXT PRIMARY KEY NOT NULL, request BLOB NOT NULL, policy BLOB)");
            database.execSQL("CREATE TABLE keys(account TEXT NOT NULL, staged INTEGER NOT NULL, name TEXT NOT NULL, " +
                    "handle BLOB NOT NULL, key_type INTEGER NOT NULL, private_key BLOB, public_key BLOB, symmetric_key BLOB, " +
                    "active INTEGER NOT NULL, counter INTEGER NOT NULL CHECK(counter >= 0 AND counter <= 4294967295), " +
                    "policy BLOB, PRIMARY KEY(account, staged, name, handle))");
        }

        @Override public void onUpgrade(SQLiteDatabase database, int oldVersion, int newVersion) {
            if (oldVersion == 1 && newVersion == 2) {
                database.execSQL("ALTER TABLE accounts ADD COLUMN generation TEXT");
                return;
            }
            throw new IllegalStateException("Unsupported enrollment database upgrade");
        }
    }
}
