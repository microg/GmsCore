/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.net.Uri;
import android.util.Base64;

import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.DataMapItem;
import com.google.android.gms.wearable.PutDataMapRequest;
import com.google.android.gms.wearable.internal.DataItemAssetParcelable;
import com.google.android.gms.wearable.internal.DataItemParcelable;
import com.google.android.gms.wearable.internal.PutDataRequest;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

@RunWith(RobolectricTestRunner.class)
public class DataMapRoundTripTest {

    @Test
    public void primitivesSurviveRoundTrip() {
        PutDataMapRequest putRequest = PutDataMapRequest.create("/round-trip");
        DataMap dataMap = putRequest.getDataMap();
        dataMap.putString("string", "value");
        dataMap.putLong("long", 42L);
        dataMap.putInt("int", 7);
        dataMap.putBoolean("bool", true);
        dataMap.putByteArray("bytes", new byte[]{1, 2, 3});

        PutDataRequest request = putRequest.asPutDataRequest();
        assertEquals("/round-trip", request.getUri().getPath());

        DataMap decoded = DataMap.fromByteArray(request.getData());
        assertEquals("value", decoded.getString("string"));
        assertEquals(42L, decoded.getLong("long"));
        assertEquals(7, decoded.getInt("int"));
        assertEquals(true, decoded.getBoolean("bool"));
        assertArrayEquals(new byte[]{1, 2, 3}, decoded.getByteArray("bytes"));
    }

    @Test
    public void assetSurvivesRoundTrip() {
        Asset asset = Asset.createFromBytes("photo-bytes".getBytes());
        assertNotNull(asset.getDigest());

        PutDataMapRequest putRequest = PutDataMapRequest.create("/photo");
        putRequest.getDataMap().putString("title", "sunset");
        putRequest.getDataMap().putAsset("photo", asset);

        PutDataRequest request = putRequest.asPutDataRequest();
        assertEquals(1, request.getAssets().size());

        // Simulate what the service stores and hands back: the item carries the request's
        // data, with the request's assets attached under the same keys.
        Map<String, DataItemAssetParcelable> stored = new HashMap<String, DataItemAssetParcelable>();
        stored.put("0", new DataItemAssetParcelable(asset.getDigest(), "0"));
        DataItemParcelable item = new DataItemParcelable(request.getUri(), stored);
        item.setData(request.getData());

        DataMapItem dataMapItem = DataMapItem.fromDataItem(item);
        assertEquals("sunset", dataMapItem.getDataMap().getString("title"));
        Asset resolved = dataMapItem.getDataMap().getAsset("photo");
        assertNotNull(resolved);
        assertEquals(asset.getDigest(), resolved.getDigest());
    }

    @Test
    public void duplicateAssetsAreDeduplicated() {
        PutDataMapRequest putRequest = PutDataMapRequest.create("/dupes");
        putRequest.getDataMap().putAsset("x", Asset.createFromBytes("same".getBytes()));
        putRequest.getDataMap().putAsset("y", Asset.createFromBytes("same".getBytes()));

        PutDataRequest request = putRequest.asPutDataRequest();
        assertEquals(1, request.getAssets().size());

        Map<String, DataItemAssetParcelable> stored = new HashMap<String, DataItemAssetParcelable>();
        stored.put("0", new DataItemAssetParcelable(request.getAsset("0").getDigest(), "0"));
        DataItemParcelable item = new DataItemParcelable(request.getUri(), stored);
        item.setData(request.getData());

        DataMap decoded = DataMapItem.fromDataItem(item).getDataMap();
        assertEquals(decoded.getAsset("x").getDigest(), decoded.getAsset("y").getDigest());
    }

    @Test
    public void digestMatchesServiceScheme() throws Exception {
        String expected = Base64.encodeToString(MessageDigest.getInstance("SHA1").digest("abc".getBytes()),
                Base64.NO_WRAP | Base64.NO_PADDING | Base64.URL_SAFE);
        assertEquals(expected, Asset.createFromBytes("abc".getBytes()).getDigest());
    }

    @Test
    public void dataMapItemWithoutDataYieldsEmptyMap() {
        DataItemParcelable item = new DataItemParcelable(Uri.parse("wear://node/x"));
        DataMapItem dataMapItem = DataMapItem.fromDataItem(item);
        assertNotNull(dataMapItem.getDataMap());
        assertEquals(0, dataMapItem.getDataMap().keySet().size());
    }
}