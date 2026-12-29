/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataItemAsset;
import com.google.android.gms.wearable.DataItemBuffer;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
public class DataItemBufferTest {
    private static final String[] FIELDS = {"host", "path", "data", "tags", "asset_key", "asset_id"};

    private static HashMap<String, Object> row(String host, String path) {
        HashMap<String, Object> row = new HashMap<String, Object>();
        row.put("host", host);
        row.put("path", path);
        return row;
    }

    private static DataHolder holder(HashMap<String, Object>... rows) {
        DataHolder.Builder builder = DataHolder.builder(FIELDS);
        for (HashMap<String, Object> row : rows) {
            builder.withRow(row);
        }
        return builder.build(0);
    }

    @Test
    public void emptyHolderYieldsNoItems() {
        DataItemBuffer buffer = new DataItemBuffer(holder());
        assertEquals(0, buffer.getCount());
        assertEquals(0, buffer.getStatus().getStatusCode());
    }

    @Test
    public void groupsRowsOfSameItem() {
        HashMap<String, Object> first = row("node", "/a");
        first.put("data", "payload".getBytes());
        HashMap<String, Object> assetRow = row("node", "/a");
        assetRow.put("asset_key", "key1");
        assetRow.put("asset_id", "digest1");

        DataItemBuffer buffer = new DataItemBuffer(holder(first, assetRow, row("node", "/b")));
        assertEquals(2, buffer.getCount());

        DataItem itemA = buffer.get(0);
        assertEquals("wear://node/a", itemA.getUri().toString());
        assertArrayEquals("payload".getBytes(), itemA.getData());
        Map<String, DataItemAsset> assets = itemA.getAssets();
        assertEquals(1, assets.size());
        assertEquals("digest1", assets.get("key1").getId());

        DataItem itemB = buffer.get(1);
        assertEquals("wear://node/b", itemB.getUri().toString());
    }

    @Test
    public void assetRowsWithoutDataPreservePayload() {
        HashMap<String, Object> first = row("node", "/a");
        first.put("data", "payload".getBytes());
        HashMap<String, Object> assetRow = row("node", "/a");
        assetRow.put("asset_key", "key1");
        assetRow.put("asset_id", "digest1");

        DataItemBuffer buffer = new DataItemBuffer(holder(first, assetRow));
        assertEquals(1, buffer.getCount());
        assertArrayEquals("payload".getBytes(), buffer.get(0).getData());
    }

    @Test
    public void nullDataHolderYieldsNoItems() {
        DataItemBuffer buffer = new DataItemBuffer(null);
        assertEquals(0, buffer.getCount());
        assertEquals(0, buffer.getStatus().getStatusCode());
    }
}