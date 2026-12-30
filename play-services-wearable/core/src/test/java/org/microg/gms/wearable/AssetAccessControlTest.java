/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Base64;

import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.GetFdForAssetResponse;
import com.google.android.gms.wearable.internal.PutDataRequest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.microg.gms.common.PackageUtils;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class AssetAccessControlTest {
    private static final String OWNER = "com.example.owner";
    private static final String OTHER = "com.example.other";
    private static final byte[] PAYLOAD = "asset payload".getBytes(StandardCharsets.UTF_8);

    private Context context;
    private NodeDatabaseHelper nodeDatabase;
    private WearableImpl wearable;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        installPackage(OWNER, "owner certificate");
        installPackage(OTHER, "other certificate");
        nodeDatabase = new NodeDatabaseHelper(context);
        wearable = new WearableImpl(context, nodeDatabase, new ConfigurationDatabaseHelper(context));
    }

    @After
    public void tearDown() {
        nodeDatabase.close();
    }

    private void installPackage(String packageName, String certificate) {
        PackageInfo info = new PackageInfo();
        info.packageName = packageName;
        info.signatures = new Signature[]{new Signature(certificate.getBytes(StandardCharsets.UTF_8))};
        shadowOf(context.getPackageManager()).installPackage(info);
    }

    private static String signatureOf(String packageName) {
        return PackageUtils.firstSignatureDigest(RuntimeEnvironment.getApplication(), packageName);
    }

    private static String digestOf(byte[] data) {
        try {
            return Base64.encodeToString(MessageDigest.getInstance("SHA1").digest(data), Base64.NO_WRAP | Base64.NO_PADDING | Base64.URL_SAFE);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
    }

    // Asset.createFromBytes is a stub returning null, so build an asset holding data directly.
    private static Asset assetFromBytes(byte[] data) {
        Asset asset = Asset.createFromRef("unprepared");
        asset.data = data;
        return asset;
    }

    private String putOwnedAsset() {
        PutDataRequest request = PutDataRequest.create(Uri.parse("wear://local/test/path"))
                .setData("data".getBytes(StandardCharsets.UTF_8))
                .putAsset("asset", assetFromBytes(PAYLOAD));
        DataItemRecord record = wearable.putData(request, OWNER);
        return record.dataItem.getAssets().get("asset").getDigest();
    }

    private static class RecordingCallbacks extends BaseWearableCallbacks {
        GetFdForAssetResponse response;

        @Override
        public void onGetFdForAssetResponse(GetFdForAssetResponse response) {
            this.response = response;
        }
    }

    @Test
    public void accessIsDeniedWithoutGrant() {
        String digest = digestOf(PAYLOAD);
        assertNotNull(signatureOf(OWNER));
        assertFalse(nodeDatabase.hasAssetAccess(digest, OWNER, signatureOf(OWNER)));
        assertFalse(nodeDatabase.hasAssetAccess(digest, OTHER, signatureOf(OTHER)));
        assertFalse(nodeDatabase.hasAssetAccess(digest, OWNER, "another signature"));
        assertFalse(nodeDatabase.hasAssetAccess(null, OWNER, signatureOf(OWNER)));
    }

    @Test
    public void grantIsScopedToAppKey() {
        String digest = digestOf(PAYLOAD);
        nodeDatabase.allowAssetAccess(digest, OWNER, signatureOf(OWNER));
        assertTrue(nodeDatabase.hasAssetAccess(digest, OWNER, signatureOf(OWNER)));
        assertFalse(nodeDatabase.hasAssetAccess(digest, OTHER, signatureOf(OTHER)));
        assertFalse(nodeDatabase.hasAssetAccess(digest, OWNER, "another signature"));
    }

    @Test
    public void putDataGrantsAccessToUploaderOnly() {
        String digest = putOwnedAsset();
        assertEquals(digestOf(PAYLOAD), digest);
        assertTrue(nodeDatabase.hasAssetAccess(digest, OWNER, signatureOf(OWNER)));
        assertFalse(nodeDatabase.hasAssetAccess(digest, OTHER, signatureOf(OTHER)));
    }

    @Test
    public void invalidDigestIsRejected() {
        assertFalse(WearableImpl.isValidAssetDigest(null));
        assertFalse(WearableImpl.isValidAssetDigest(""));
        assertFalse(WearableImpl.isValidAssetDigest("abc"));
        assertFalse(WearableImpl.isValidAssetDigest("../../databases/somefile"));
        assertFalse(WearableImpl.isValidAssetDigest(digestOf(PAYLOAD) + "/"));
        assertTrue(WearableImpl.isValidAssetDigest(digestOf(PAYLOAD)));
    }

    @Test
    public void getFdForAssetDeniesAssetOfOtherPackage() throws Exception {
        String digest = putOwnedAsset();
        RecordingCallbacks callbacks = new RecordingCallbacks();
        new WearableServiceImpl(context, wearable, OTHER).getFdForAsset(callbacks, Asset.createFromRef(digest));
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(callbacks.response);
        assertEquals(WearableStatusCodes.ASSET_UNAVAILABLE, callbacks.response.statusCode);
        assertNull(callbacks.response.pfd);
    }

    @Test
    public void getFdForAssetDeniesUnknownDigest() throws Exception {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        new WearableServiceImpl(context, wearable, OWNER).getFdForAsset(callbacks, Asset.createFromRef(digestOf("no such asset".getBytes(StandardCharsets.UTF_8))));
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(callbacks.response);
        assertEquals(WearableStatusCodes.ASSET_UNAVAILABLE, callbacks.response.statusCode);
        assertNull(callbacks.response.pfd);
    }

    @Test
    public void getFdForAssetDeniesMalformedDigest() throws Exception {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        new WearableServiceImpl(context, wearable, OWNER).getFdForAsset(callbacks, Asset.createFromRef("../../databases/node.db"));
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(callbacks.response);
        assertEquals(WearableStatusCodes.ASSET_UNAVAILABLE, callbacks.response.statusCode);
        assertNull(callbacks.response.pfd);
    }

    @Test
    public void getFdForAssetServesOwnAsset() throws Exception {
        String digest = putOwnedAsset();
        RecordingCallbacks callbacks = new RecordingCallbacks();
        new WearableServiceImpl(context, wearable, OWNER).getFdForAsset(callbacks, Asset.createFromRef(digest));
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(callbacks.response);
        assertEquals(0, callbacks.response.statusCode);
        assertNotNull(callbacks.response.pfd);
        try {
            assertArrayEquals(PAYLOAD, readAll(callbacks.response.pfd));
        } finally {
            callbacks.response.pfd.close();
        }
    }

    private static byte[] readAll(ParcelFileDescriptor pfd) throws IOException {
        try (FileInputStream in = new FileInputStream(pfd.getFileDescriptor())) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }
}
