/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.gcm;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import java.util.concurrent.atomic.AtomicBoolean;

public final class DozeTempAllowlistHelper {
    public static final String PERMISSION_CHANGE_DEVICE_IDLE_TEMP_WHITELIST =
            "android.permission.CHANGE_DEVICE_IDLE_TEMP_WHITELIST";
    public static final long TEMP_ALLOWLIST_DURATION_MS = 10000L;
    public static final String TEMP_ALLOWLIST_REASON = "GCM Push";

    private static final AtomicBoolean loggedMissingPermissionOnInit = new AtomicBoolean(false);
    private static final AtomicBoolean loggedMissingPermissionOnDelivery = new AtomicBoolean(false);

    private DozeTempAllowlistHelper() {
    }

    public interface WarningLogger {
        void warn(String tag, String message);
    }

    public static boolean isTempAllowlistRequired(int sdkInt) {
        return sdkInt >= 23;
    }

    public static boolean hasTempAllowlistPermission(int sdkInt, int permissionCheckResult) {
        return !isTempAllowlistRequired(sdkInt) || permissionCheckResult == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isMissingTempAllowlistPermission(Context context) {
        return isMissingTempAllowlistPermission(context, Build.VERSION.SDK_INT);
    }

    public static boolean isMissingTempAllowlistPermission(Context context, int sdkInt) {
        if (!isTempAllowlistRequired(sdkInt)) {
            return false;
        }
        return context.checkSelfPermission(PERMISSION_CHANGE_DEVICE_IDLE_TEMP_WHITELIST) != PackageManager.PERMISSION_GRANTED;
    }

    public static boolean warnOnceOnInitIfMissing(int sdkInt, int permissionCheckResult, String tag) {
        return warnOnceOnInitIfMissing(sdkInt, permissionCheckResult, tag, Log::w);
    }

    public static boolean warnOnceOnInitIfMissing(int sdkInt, int permissionCheckResult, String tag, WarningLogger logger) {
        if (hasTempAllowlistPermission(sdkInt, permissionCheckResult)) {
            return false;
        }
        if (!loggedMissingPermissionOnInit.compareAndSet(false, true)) {
            return false;
        }
        logger.warn(tag, "Missing " + PERMISSION_CHANGE_DEVICE_IDLE_TEMP_WHITELIST +
                "; apps woken by high-priority push data messages in Doze will not receive temporary network access unless microG is installed as a privileged system app.");
        return true;
    }

    public static boolean warnOnceOnDeliveryIfUnavailable(int sdkInt, boolean allowlistAvailable, String packageName, String tag) {
        return warnOnceOnDeliveryIfUnavailable(sdkInt, allowlistAvailable, packageName, tag, Log::w);
    }

    public static boolean warnOnceOnDeliveryIfUnavailable(int sdkInt, boolean allowlistAvailable, String packageName, String tag, WarningLogger logger) {
        if (!isTempAllowlistRequired(sdkInt) || allowlistAvailable) {
            return false;
        }
        if (!loggedMissingPermissionOnDelivery.compareAndSet(false, true)) {
            return false;
        }
        logger.warn(tag, "Skipping temporary Doze network allowlist for push delivery (first affected app: " + packageName +
                ") because " + PERMISSION_CHANGE_DEVICE_IDLE_TEMP_WHITELIST + " is not granted.");
        return true;
    }

    static void resetWarningStateForTests() {
        loggedMissingPermissionOnInit.set(false);
        loggedMissingPermissionOnDelivery.set(false);
    }
}
