/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class DataItemQueryTest {
    private DataItemRecord item(String host, String path, long sequence, String... assets) {
        DataItemRecord record = new DataItemRecord();
        record.dataItem = new DataItemInternal(host, path);
        record.packageName = "app";
        record.signatureDigest = "signature";
        record.source = host;
        record.seqId = record.v1SeqId = sequence;
        for (String asset : assets) record.dataItem.addAsset(asset, com.google.android.gms.wearable.Asset.createFromRef(asset));
        return record;
    }

    @Test public void assetRowsDoNotConsumeFollowingItemsOrTheirAssets() {
        try (NodeDatabaseHelper database = new NodeDatabaseHelper(RuntimeEnvironment.getApplication())) {
            database.putRecord(item("node", "/first", 1, "a", "b"));
            database.putRecord(item("node", "/capability", 2));
            database.putRecord(item("node", "/last", 3, "c", "d"));
            try (Cursor cursor = database.getModifiedDataItems("node", 0, true)) {
                assertTrue(cursor.moveToNext());
                DataItemRecord first = DataItemRecord.fromCursor(cursor);
                assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("a", "b")), first.dataItem.getAssets().keySet());
                assertTrue(cursor.moveToNext());
                DataItemRecord capability = DataItemRecord.fromCursor(cursor);
                assertEquals("/capability", capability.dataItem.path);
                assertTrue(capability.dataItem.getAssets().isEmpty());
                assertTrue(cursor.moveToNext());
                DataItemRecord last = DataItemRecord.fromCursor(cursor);
                assertEquals("/last", last.dataItem.path);
                assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("c", "d")), last.dataItem.getAssets().keySet());
                assertFalse(cursor.moveToNext());
            }
        }
    }

    @Test public void equalSequencesFromDifferentSourcesDoNotMergeAssets() {
        try (NodeDatabaseHelper database = new NodeDatabaseHelper(RuntimeEnvironment.getApplication())) {
            database.putRecord(item("a", "/item", 1, "first"));
            database.putRecord(item("b", "/item", 1, "second"));
            try (Cursor cursor = database.getDataItemsByHostAndPath("app", "signature", null, null)) {
                assertTrue(cursor.moveToNext());
                assertEquals(java.util.Collections.singleton("first"), DataItemRecord.fromCursor(cursor).dataItem.getAssets().keySet());
                assertTrue(cursor.moveToNext());
                assertEquals(java.util.Collections.singleton("second"), DataItemRecord.fromCursor(cursor).dataItem.getAssets().keySet());
                assertFalse(cursor.moveToNext());
            }
        }
    }

    @Test public void deleteIncludesEveryItemAfterAnAssetBearingItem() {
        try (NodeDatabaseHelper database = new NodeDatabaseHelper(RuntimeEnvironment.getApplication())) {
            database.putRecord(item("node", "/a", 1, "first", "second"));
            database.putRecord(item("node", "/b", 2));
            database.putRecord(item("node", "/c", 3, "last"));
            java.util.Set<String> deleted = new java.util.HashSet<>();
            for (DataItemRecord record : database.deleteDataItems("app", "signature", null, null)) {
                assertTrue(record.deleted);
                deleted.add(record.dataItem.path);
            }
            assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("/a", "/b", "/c")), deleted);
            try (Cursor cursor = database.getDataItemsByHostAndPath("app", "signature", null, null)) {
                assertFalse(cursor.moveToNext());
            }
        }
    }
    @Test public void queryReturnsHierarchicalUriForColonAndPercentPaths() {
        Context context = RuntimeEnvironment.getApplication();
        try (NodeDatabaseHelper database = new NodeDatabaseHelper(context)) {
            String path = "/bridger/stream_item:node:app:1:null_tag:0~7Capp%tag";
            DataItemRecord record = new DataItemRecord();
            record.dataItem = new DataItemInternal("node", path);
            record.dataItem.data = new byte[]{1};
            record.packageName = "app"; record.signatureDigest = "signature";
            record.source = "node"; record.seqId = 1; record.assetsAreReady = true;
            database.putRecord(record);
            try (Cursor cursor = database.getDataItemsForDataHolderByHostAndPath("app", "signature", "node", "/bridger/")) {
                assertTrue(cursor.moveToFirst());
                Uri uri = Uri.parse(cursor.getString(cursor.getColumnIndexOrThrow("path")));
                assertEquals("wear", uri.getScheme());
                assertEquals("node", uri.getAuthority());
                assertEquals(path, uri.getPath());
                assertArrayEquals(new byte[]{1}, cursor.getBlob(cursor.getColumnIndexOrThrow("data")));
            }
        }
    }
}
