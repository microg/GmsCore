/* SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice.legacy;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Build;
import java.io.Closeable;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/** Separate from the FIDO counter. No raw secret or account identifier is persisted here. */
final class LegacyOtpStore implements Closeable {
    private final Helper helper;

    LegacyOtpStore(Context context) {
        File legacy = new File(context.getFilesDir(), "cryptauth");
        File root = Build.VERSION.SDK_INT >= 21 && !new File(legacy, "enrollment.db").exists()
                ? new File(context.getNoBackupFilesDir(), "cryptauth") : legacy;
        if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory())
            throw new IllegalStateException("Cannot create private OTP storage");
        helper = new Helper(context, new File(root, "legacy-otp.db").getAbsolutePath());
    }

    /** aoaz.a, confirmed against DEX smali: persist the next value, then return the old value. */
    long reserve(byte[] secret) throws GeneralSecurityException {
        String hash = hex(LegacyCrypto.sha256(secret));
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            long counter;
            try (Cursor cursor = db.query("otp_counters", new String[]{"counter"},
                    "otp_secret_hash = ?", new String[]{hash}, null, null, null)) {
                counter = cursor.moveToFirst() ? cursor.getLong(0) : initial(secret);
            }
            ContentValues values = new ContentValues();
            values.put("counter", next(counter));
            if (db.update("otp_counters", values, "otp_secret_hash = ?", new String[]{hash}) == 0) {
                values.put("otp_secret_hash", hash);
                db.insertOrThrow("otp_counters", null, values);
            }
            db.setTransactionSuccessful();
            return counter;
        } finally {
            // endTransaction completes the durable commit before the caller can sign.
            db.endTransaction();
        }
    }

    static long next(long counter) { return counter == Long.MAX_VALUE ? 0 : counter + 1; }

    private static long initial(byte[] secret) throws GeneralSecurityException {
        byte[] derived = LegacyCrypto.hkdf(secret, LegacyCrypto.sha256(LegacyCrypto.utf8("GoogleOfflineOTP")),
                LegacyCrypto.utf8("THOTP-Counter"));
        try {
            return ByteBuffer.wrap(derived).order(ByteOrder.LITTLE_ENDIAN).getLong() & Long.MAX_VALUE;
        } finally { Arrays.fill(derived, (byte) 0); }
    }

    private static String hex(byte[] bytes) {
        char[] result = new char[bytes.length * 2];
        final String digits = "0123456789ABCDEF";
        for (int i = 0; i < bytes.length; i++) {
            result[i * 2] = digits.charAt((bytes[i] & 255) >>> 4);
            result[i * 2 + 1] = digits.charAt(bytes[i] & 15);
        }
        return new String(result);
    }

    @Override public void close() { helper.close(); }

    private static final class Helper extends SQLiteOpenHelper {
        Helper(Context context, String path) { super(context, path, null, 1); }
        @Override public void onConfigure(SQLiteDatabase db) {
            db.execSQL("PRAGMA synchronous = FULL");
            try (Cursor cursor = db.rawQuery("PRAGMA secure_delete = ON", null)) { cursor.moveToFirst(); }
        }
        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE otp_counters(otp_secret_hash TEXT PRIMARY KEY NOT NULL, " +
                    "counter INTEGER NOT NULL CHECK(counter >= 0))");
        }
        @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            throw new IllegalStateException("Unsupported legacy OTP database upgrade");
        }
    }
}
