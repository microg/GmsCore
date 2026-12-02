/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.signature.fake;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

import static android.os.Build.VERSION.SDK_INT;

public class SystemQueryLog {
    private static final String TAG = "SystemQueryLog";
    private static final String FILE_NAME = "signature_system_query";
    private static final AtomicBoolean recorded = new AtomicBoolean();

    public static void recordQuery(Context context) {
        if (SDK_INT < 24 || !recorded.compareAndSet(false, true)) return;
        Context appContext = context.getApplicationContext();
        new Thread(() -> {
            try (DataOutputStream out = new DataOutputStream(new FileOutputStream(getFile(appContext)))) {
                out.writeInt(getBootCount(appContext));
            } catch (Exception e) {
                recorded.set(false);
                Log.w(TAG, e);
            }
        }).start();
    }

    public static boolean wasQueriedSinceBoot(Context context) {
        int bootCount = getBootCount(context);
        File file = getFile(context);
        if (bootCount < 0 || !file.exists()) return false;
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            return in.readInt() == bootCount;
        } catch (Exception e) {
            Log.w(TAG, e);
            return false;
        }
    }

    private static int getBootCount(Context context) {
        if (SDK_INT < 24) return -1;
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private static File getFile(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }
}
