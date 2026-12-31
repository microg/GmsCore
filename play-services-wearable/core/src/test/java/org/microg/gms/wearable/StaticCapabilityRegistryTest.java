/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.database.Cursor;
import android.net.Uri;
import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.microg.gms.common.Constants;
import org.microg.gms.common.PackageUtils;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StaticCapabilityRegistryTest {
    private static final String APP = "org.microg.test.capabilities";
    private Context context;
    private WearableImpl wearable;
    private NodeDatabaseHelper database;
    private String digest;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        database = new NodeDatabaseHelper(context);
    }

    @After public void tearDown() throws Exception {
        if (wearable != null) {
            Thread network = wearable.networkHandler.getLooper().getThread();
            wearable.stop();
            Shadows.shadowOf(wearable.networkHandler.getLooper()).idle();
            network.join(2000);
            assertFalse(network.isAlive());
        }
        ShadowPackageManager.resources.remove(APP);
        database.close();
    }

    /** Install real compiled APK resources, rather than stubbing Resources.getIdentifier/getStringArray. */
    private void install(String version) throws Exception {
        install(version, "01020304");
    }

    private void install(String version, String signature) throws Exception {
        PackageInfo app = new PackageInfo();
        app.packageName = APP;
        app.signatures = new Signature[]{new Signature(signature)};
        Shadows.shadowOf(context.getPackageManager()).installPackage(app);
        File apk = new File(getClass().getResource("/static-capabilities/" + version + ".apk").toURI());
        AssetManager assets = AssetManager.class.getDeclaredConstructor().newInstance();
        AssetManager.class.getMethod("addAssetPath", String.class).invoke(assets, apk.getAbsolutePath());
        Resources resources = new Resources(assets, context.getResources().getDisplayMetrics(),
                context.getResources().getConfiguration());
        ShadowPackageManager.resources.put(APP, resources);
        digest = PackageUtils.firstSignatureDigest(context, APP);
    }

    private void start() {
        wearable = new WearableImpl(context, database, new ConfigurationDatabaseHelper(context));
    }

    private void event(String action, boolean replacing) {
        context.sendBroadcast(new Intent(action, Uri.parse("package:" + APP))
                .putExtra(Intent.EXTRA_REPLACING, replacing));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        Shadows.shadowOf(wearable.networkHandler.getLooper()).idle();
    }

    private Set<String> announced() {
        Set<String> paths = new HashSet<>();
        try (Cursor cursor = database.getDataItemsByHostAndPath(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, null, null)) {
            while (cursor.moveToNext()) {
                DataItemRecord record = DataItemRecord.fromCursor(cursor);
                if (record.dataItem.host.equals(wearable.getLocalNodeId())) paths.add(record.dataItem.path);
            }
        }
        return paths;
    }

    private String path(String capability) {
        return "/capabilities/" + APP + "/" + digest + "/" + Uri.encode(capability);
    }

    @Test public void startupReadsInstalledResourcesAndUsesGmsOwner() throws Exception {
        install("v1");
        start();
        assertEquals(new HashSet<>(Arrays.asList(path("phone_provider"), path("/account/provider"))), announced());
    }

    @Test public void packageAddedDiscoversOnlyTheInstalledPackage() throws Exception {
        start();
        install("v1");
        event(Intent.ACTION_PACKAGE_ADDED, false);
        assertTrue(announced().contains(path("phone_provider")));
    }

    @Test public void replacementReconcilesStaticOriginsAndPreservesDynamicOverlap() throws Exception {
        install("v1");
        start();
        CapabilityManager dynamic = new CapabilityManager(context, wearable, APP);
        assertEquals(0, dynamic.add("phone_provider"));
        assertEquals(0, dynamic.add("dynamic_only"));
        event(Intent.ACTION_PACKAGE_REMOVED, true);
        assertTrue(announced().contains(path("/account/provider")));
        install("v2");
        event(Intent.ACTION_PACKAGE_REPLACED, true);
        assertEquals(new HashSet<>(Arrays.asList(path("phone_provider"), path("dynamic_only"),
                path("next_provider"))), announced());
        assertEquals(0, dynamic.remove("phone_provider"));
        assertFalse(announced().contains(path("phone_provider")));
    }

    @Test public void dynamicRemoveDoesNotWithdrawStillDeclaredStaticCapability() throws Exception {
        install("v1");
        start();
        CapabilityManager dynamic = new CapabilityManager(context, wearable, APP);
        assertEquals(0, dynamic.add("phone_provider"));
        assertEquals(0, dynamic.remove("phone_provider"));
        assertTrue(announced().contains(path("phone_provider")));
    }

    @Test public void packageRemovalWithdrawsBothOriginsButNotRemoteRecords() throws Exception {
        install("v1");
        start();
        assertEquals(0, new CapabilityManager(context, wearable, APP).add("dynamic_only"));
        wearable.putDataItem(Constants.GMS_PACKAGE_NAME, Constants.GMS_PACKAGE_SIGNATURE_SHA1, "watch",
                new DataItemInternal("watch", path("phone_provider")));
        Shadows.shadowOf(context.getPackageManager()).removePackage(APP);
        event(Intent.ACTION_PACKAGE_REMOVED, false);
        assertTrue(announced().isEmpty());
        try (Cursor remote = database.getDataItemsByHostAndPath(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, "watch", path("phone_provider"))) {
            assertTrue(remote.moveToFirst());
        }
    }

    @Test public void upgradeDroppingResourceArrayWithdrawsStaticCapabilities() throws Exception {
        install("v1");
        start();
        install("empty");
        event(Intent.ACTION_PACKAGE_REPLACED, true);
        assertTrue(announced().isEmpty());
    }

    @Test public void restartReconcilesMissedUpgradeAndPreservesPersistedDynamicOrigin() throws Exception {
        install("v1");
        start();
        assertEquals(0, new CapabilityManager(context, wearable, APP).add("phone_provider"));
        Thread network = wearable.networkHandler.getLooper().getThread();
        wearable.stop();
        Shadows.shadowOf(wearable.networkHandler.getLooper()).idle();
        network.join(2000);
        assertFalse(network.isAlive());
        install("v2");
        start();
        assertEquals(new HashSet<>(Arrays.asList(path("phone_provider"), path("next_provider"))), announced());
        assertEquals(0, new CapabilityManager(context, wearable, APP).remove("phone_provider"));
        assertFalse(announced().contains(path("phone_provider")));
    }

    @Test public void existingUntrackedDynamicItemSurvivesStaticResourceRemoval() throws Exception {
        install("v1");
        ClockworkNodePreferences preferences = new ClockworkNodePreferences(context);
        DataItemRecord legacy = new DataItemRecord();
        legacy.packageName = Constants.GMS_PACKAGE_NAME;
        legacy.signatureDigest = Constants.GMS_PACKAGE_SIGNATURE_SHA1;
        legacy.source = preferences.getLocalNodeId();
        legacy.dataItem = new DataItemInternal(legacy.source, path("phone_provider"));
        legacy.seqId = legacy.v1SeqId = preferences.getNextSeqId();
        database.putRecord(legacy);
        start();
        install("empty");
        event(Intent.ACTION_PACKAGE_REPLACED, true);
        assertEquals(new HashSet<>(Arrays.asList(path("phone_provider"))), announced());
    }

    @Test public void changedSignerWithdrawsBothOldOrigins() throws Exception {
        install("v1");
        start();
        CapabilityManager dynamic = new CapabilityManager(context, wearable, APP);
        assertEquals(0, dynamic.add("dynamic_only"));
        install("v2", "05060708");
        event(Intent.ACTION_PACKAGE_REPLACED, true);
        assertEquals(new HashSet<>(Arrays.asList(path("next_provider"))), announced());
    }

    @Test public void stoppedServiceDoesNotProcessPackageChanges() throws Exception {
        install("v1");
        start();
        String node = wearable.getLocalNodeId();
        Thread network = wearable.networkHandler.getLooper().getThread();
        wearable.stop();
        Shadows.shadowOf(wearable.networkHandler.getLooper()).idle();
        network.join(2000);
        assertFalse(network.isAlive());
        wearable = null;
        install("v2");
        context.sendBroadcast(new Intent(Intent.ACTION_PACKAGE_REPLACED, Uri.parse("package:" + APP)));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        try (Cursor old = database.getDataItemsByHostAndPath(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, node, path("phone_provider"))) {
            assertTrue(old.moveToFirst());
        }
        try (Cursor added = database.getDataItemsByHostAndPath(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, node, path("next_provider"))) {
            assertFalse(added.moveToFirst());
        }
    }

    @Test public void duplicatePackageEventsDoNotRewriteAnnouncements() throws Exception {
        install("v1");
        start();
        long sequence = database.getCurrentSeqId(wearable.getLocalNodeId());
        event(Intent.ACTION_PACKAGE_ADDED, true);
        event(Intent.ACTION_PACKAGE_REPLACED, true);
        assertEquals(sequence, database.getCurrentSeqId(wearable.getLocalNodeId()));
    }
}
