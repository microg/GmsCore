/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.util.Log;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.wearable.WearableStatusCodes;

import org.microg.gms.common.Constants;
import org.microg.gms.common.PackageUtils;

import java.io.Closeable;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Local resource declarations and dynamic registrations share wire items, but retain separate ownership. */
final class StaticCapabilityRegistry implements Closeable {
    private static final String TAG = "GmsWearCapabilities";
    private static final String PREFIX = "/capabilities/";
    private final Context context;
    private final WearableImpl wearable;
    private final NodeDatabaseHelper database;
    private final SharedPreferences preferences;
    private final Set<String> staticPaths;
    private final Set<String> dynamicPaths;
    private boolean closed;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
                    && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            Uri data = intent.getData();
            if (data == null) return;
            String packageName = data.getSchemeSpecificPart();
            reconcilePackage(packageName, Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction()));
        }
    };

    StaticCapabilityRegistry(Context context, WearableImpl wearable, NodeDatabaseHelper database) {
        this.context = context;
        this.wearable = wearable;
        this.database = database;
        preferences = context.getSharedPreferences("wearable-capability-origins", Context.MODE_PRIVATE);
        staticPaths = new HashSet<>(preferences.getStringSet("static", Collections.emptySet()));
        dynamicPaths = new HashSet<>(preferences.getStringSet("dynamic", Collections.emptySet()));
    }

    synchronized void start(Handler handler) {
        IntentFilter filter = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addDataScheme("package");
        context.registerReceiver(receiver, filter, null, handler);

        Set<String> existing = localPaths();
        Set<String> desiredDynamic = new HashSet<>(dynamicPaths);
        // Old releases did not record origins. Preserve untracked items belonging to installed app identities.
        for (String path : existing) if (!staticPaths.contains(path)) desiredDynamic.add(path);
        Set<String> desired = new HashSet<>();
        Map<String, String> installed = new HashMap<>();
        for (ApplicationInfo app : context.getPackageManager().getInstalledApplications(0)) {
            installed.put(app.packageName, null);
            desired.addAll(declarations(app.packageName));
        }
        desiredDynamic.removeIf(path -> !belongsToInstalledIdentity(path, installed));
        reconcile(desired, desiredDynamic, existing);
    }

    private Set<String> declarations(String packageName) {
        Set<String> result = new HashSet<>();
        try {
            Resources resources = context.getPackageManager().getResourcesForApplication(packageName);
            int id = resources.getIdentifier("android_wear_capabilities", "array", packageName);
            if (id == 0) return result;
            String digest = PackageUtils.firstSignatureDigest(context, packageName);
            if (digest == null) return result;
            for (String capability : resources.getStringArray(id)) {
                if (capability != null && !capability.isEmpty()) result.add(path(packageName, digest, capability));
            }
        } catch (PackageManager.NameNotFoundException e) {
            // A package may disappear between enumeration and resource lookup.
        } catch (Resources.NotFoundException e) {
            Log.w(TAG, "Invalid capability array in " + packageName, e);
        }
        return result;
    }

    private synchronized void reconcilePackage(String packageName, boolean removed) {
        if (closed) return;
        String prefix = PREFIX + packageName + "/";
        Set<String> desired = new HashSet<>(staticPaths);
        desired.removeIf(path -> path.startsWith(prefix));
        Set<String> desiredDynamic = new HashSet<>(dynamicPaths);
        String digest = removed ? null : PackageUtils.firstSignatureDigest(context, packageName);
        String identityPrefix = prefix + digest + "/";
        desiredDynamic.removeIf(path -> path.startsWith(prefix) && (removed || !path.startsWith(identityPrefix)));
        if (!removed) desired.addAll(declarations(packageName));
        reconcile(desired, desiredDynamic, localPaths());
    }

    private boolean belongsToInstalledIdentity(String path, Map<String, String> installed) {
        int packageEnd = path.indexOf('/', PREFIX.length());
        if (packageEnd == -1) return false;
        String packageName = path.substring(PREFIX.length(), packageEnd);
        if (!installed.containsKey(packageName)) return false;
        String digest = installed.get(packageName);
        if (digest == null) {
            digest = PackageUtils.firstSignatureDigest(context, packageName);
            installed.put(packageName, digest);
        }
        return digest != null && path.startsWith(PREFIX + packageName + "/" + digest + "/");
    }

    private void reconcile(Set<String> desired, Set<String> desiredDynamic, Set<String> existing) {
        Set<String> previous = new HashSet<>(staticPaths);
        previous.addAll(dynamicPaths);
        // Include legacy items so an uninstall or signer change missed while stopped is withdrawn too.
        previous.addAll(existing);
        for (String path : previous) {
            if (!desired.contains(path) && !desiredDynamic.contains(path)) withdraw(path);
        }
        for (String path : desired) if (!existing.contains(path)) announce(path);
        if (!staticPaths.equals(desired) || !dynamicPaths.equals(desiredDynamic)) {
            staticPaths.clear();
            staticPaths.addAll(desired);
            dynamicPaths.clear();
            dynamicPaths.addAll(desiredDynamic);
            persist();
        }
    }

    synchronized int addDynamic(String packageName, String capability) {
        String path = path(packageName, PackageUtils.firstSignatureDigest(context, packageName), capability);
        if (!dynamicPaths.add(path)) return WearableStatusCodes.DUPLICATE_CAPABILITY;
        if (!exists(path)) announce(path);
        persist();
        return CommonStatusCodes.SUCCESS;
    }

    synchronized int removeDynamic(String packageName, String capability) {
        String path = path(packageName, PackageUtils.firstSignatureDigest(context, packageName), capability);
        if (!dynamicPaths.remove(path)) return WearableStatusCodes.UNKNOWN_CAPABILITY;
        if (!staticPaths.contains(path)) withdraw(path);
        persist();
        return CommonStatusCodes.SUCCESS;
    }

    private static String path(String packageName, String digest, String capability) {
        return PREFIX + packageName + "/" + digest + "/" + Uri.encode(capability);
    }

    private Set<String> localPaths() {
        Set<String> paths = new HashSet<>();
        try (Cursor cursor = database.getDataItemsByHostAndPath(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, null, null)) {
            int hostColumn = cursor.getColumnIndexOrThrow("host");
            int pathColumn = cursor.getColumnIndexOrThrow("path");
            while (cursor.moveToNext()) {
                String path = cursor.getString(pathColumn);
                if (wearable.getLocalNodeId().equals(cursor.getString(hostColumn)) && path.startsWith(PREFIX)) {
                    paths.add(path);
                }
            }
        }
        return paths;
    }

    private boolean exists(String path) {
        try (Cursor cursor = database.getDataItemsByHostAndPath(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, wearable.getLocalNodeId(), path)) {
            return cursor.moveToFirst();
        }
    }

    private void announce(String path) {
        DataItemRecord record = wearable.putDataItem(Constants.GMS_PACKAGE_NAME, Constants.GMS_PACKAGE_SIGNATURE_SHA1,
                wearable.getLocalNodeId(), new DataItemInternal(wearable.getLocalNodeId(), path));
        wearable.syncRecordToAll(record);
    }

    private void withdraw(String path) {
        wearable.deleteDataItems(Constants.GMS_PACKAGE_NAME, Constants.GMS_PACKAGE_SIGNATURE_SHA1,
                wearable.getLocalNodeId(), path);
    }

    private void persist() {
        preferences.edit().putStringSet("static", new HashSet<>(staticPaths))
                .putStringSet("dynamic", new HashSet<>(dynamicPaths)).apply();
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        context.unregisterReceiver(receiver);
    }
}
