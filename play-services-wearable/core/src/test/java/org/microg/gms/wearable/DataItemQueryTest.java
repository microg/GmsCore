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
