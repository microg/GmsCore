/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataItemAsset;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
public class DataEventBufferTest {
    private static final String[] FIELDS = {"event_type", "path", "data", "tags", "asset_key", "asset_id"};

    private static HashMap<String, Object> row(int eventType, String path) {
        HashMap<String, Object> row = new HashMap<String, Object>();
        row.put("event_type", eventType);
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
    public void emptyHolderYieldsNoEvents() {
        DataEventBuffer buffer = new DataEventBuffer(holder());
        assertEquals(0, buffer.getCount());
        assertEquals(0, buffer.getStatus().getStatusCode());
    }

    @Test
    public void foldsConsecutiveRowsOfSameEvent() {
        HashMap<String, Object> first = row(DataEvent.TYPE_CHANGED, "wear://node/a");
        first.put("data", "payload".getBytes());
        DataHolder dataHolder = holder(first,
                row(DataEvent.TYPE_CHANGED, "wear://node/a"),
                row(DataEvent.TYPE_CHANGED, "wear://node/b"),
                row(DataEvent.TYPE_DELETED, "wear://node/a"));

        DataEventBuffer buffer = new DataEventBuffer(dataHolder);
        assertEquals(3, buffer.getCount());

        DataEvent changedA = buffer.get(0);
        assertEquals(DataEvent.TYPE_CHANGED, changedA.getType());
        assertEquals("wear://node/a", changedA.getDataItem().getUri().toString());
        assertArrayEquals("payload".getBytes(), changedA.getDataItem().getData());

        DataEvent changedB = buffer.get(1);
        assertEquals(DataEvent.TYPE_CHANGED, changedB.getType());
        assertEquals("wear://node/b", changedB.getDataItem().getUri().toString());

        DataEvent deletedA = buffer.get(2);
        assertEquals(DataEvent.TYPE_DELETED, deletedA.getType());
        assertEquals("wear://node/a", deletedA.getDataItem().getUri().toString());
        assertNull(deletedA.getDataItem().getData());
    }

    @Test
    public void foldsAssetRowsIntoTheEnclosingEvent() {
        HashMap<String, Object> first = row(DataEvent.TYPE_CHANGED, "wear://node/a");
        first.put("data", "payload".getBytes());
        first.put("asset_key", "key1");
        first.put("asset_id", "digest1");
        HashMap<String, Object> second = row(DataEvent.TYPE_CHANGED, "wear://node/a");
        second.put("asset_key", "key2");
        second.put("asset_id", "digest2");

        DataEventBuffer buffer = new DataEventBuffer(holder(first, second));
        assertEquals(1, buffer.getCount());

        Map<String, DataItemAsset> assets = buffer.get(0).getDataItem().getAssets();
        assertEquals(2, assets.size());
        assertEquals("digest1", assets.get("key1").getId());
        assertEquals("digest2", assets.get("key2").getId());
    }

    @Test
    public void samePathWithDifferentTypesAreSeparateEvents() {
        HashMap<String, Object> changed = row(DataEvent.TYPE_CHANGED, "wear://node/a");
        changed.put("data", "payload".getBytes());

        DataEventBuffer buffer = new DataEventBuffer(holder(changed, row(DataEvent.TYPE_DELETED, "wear://node/a")));
        assertEquals(2, buffer.getCount());
        assertEquals(DataEvent.TYPE_CHANGED, buffer.get(0).getType());
        assertEquals(DataEvent.TYPE_DELETED, buffer.get(1).getType());
    }

    @Test
    public void nullDataHolderYieldsNoEvents() {
        DataEventBuffer buffer = new DataEventBuffer(null);
        assertEquals(0, buffer.getCount());
        assertEquals(0, buffer.getStatus().getStatusCode());
    }
}