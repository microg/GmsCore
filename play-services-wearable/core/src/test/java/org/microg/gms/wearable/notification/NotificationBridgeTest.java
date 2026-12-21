/*
 * Copyright (C) 2026 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.microg.gms.wearable.notification;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.android.gms.wearable.DataMap;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.microg.gms.wearable.databundle.DataBundleUtil;

@RunWith(RobolectricTestRunner.class)
public class NotificationBridgeTest {
    private final List<String> paths = new ArrayList<String>();
    private final List<byte[]> payloads = new ArrayList<byte[]>();

    @Before
    public void setUp() {
        NotificationBridge.setSinkForTest(new NotificationBridge.Sink() {
            @Override
            public void send(String path, byte[] payload) {
                paths.add(path);
                payloads.add(payload);
            }
        });
    }

    @After
    public void tearDown() {
        NotificationBridge.setSinkForTest(null);
    }

    private static NotificationSnapshot snapshot() {
        NotificationSnapshot snapshot = new NotificationSnapshot();
        snapshot.key = "0|com.example.chat|1|tag1|10001";
        snapshot.packageName = "com.example.chat";
        snapshot.title = "Ada";
        snapshot.text = "Lunch at twelve?";
        snapshot.postedTime = 1700000000000L;
        snapshot.actions.add(new NotificationSnapshot.Action(0, "Reply"));
        return snapshot;
    }

    @Test
    public void postsOnNotificationPath() {
        NotificationBridge.post(snapshot());

        assertEquals(1, paths.size());
        assertEquals(NotificationBridge.PATH_POSTED, paths.get(0));
        NotificationSnapshot sent = NotificationSnapshot.decode(payloads.get(0));
        assertNotNull(sent);
        assertEquals("Ada", sent.title);
        assertEquals("Lunch at twelve?", sent.text);
        assertEquals(1, sent.actions.size());
    }

    @Test
    public void dismissesOnDismissPath() {
        NotificationBridge.dismiss("0|com.example.chat|1|tag1|10001");

        assertEquals(1, paths.size());
        assertEquals(NotificationBridge.PATH_DISMISS, paths.get(0));
        DataMap dataMap = DataBundleUtil.readDataMap(payloads.get(0), Collections.emptyList());
        assertEquals("0|com.example.chat|1|tag1|10001", dataMap.getString(NotificationBridge.KEY_ID));
    }

    @Test
    public void ignoresNullSnapshot() {
        NotificationBridge.post(null);
        NotificationBridge.dismiss(null);
        assertTrue(paths.isEmpty());
    }

    @Test
    public void consumesBridgePathsOnly() {
        NotificationBridge.setSinkForTest(null);
        byte[] dismiss = new DataMapBuilder()
                .put(NotificationBridge.KEY_ID, "key")
                .build();

        assertTrue(NotificationBridge.onMessageReceived(NotificationBridge.PATH_DISMISS, dismiss));
        assertTrue(NotificationBridge.onMessageReceived(NotificationBridge.PATH_ACTION, dismiss));
        assertTrue(NotificationBridge.onMessageReceived(NotificationBridge.PATH_DISMISS, null));
        assertFalse(NotificationBridge.onMessageReceived("/s3/whatever", dismiss));
        assertFalse(NotificationBridge.onMessageReceived(null, dismiss));
    }

    /**
     * Small helper so the tests do not repeat the encoding boilerplate.
     */
    private static class DataMapBuilder {
        private final DataMap dataMap = new DataMap();

        DataMapBuilder put(String key, String value) {
            dataMap.putString(key, value);
            return this;
        }

        byte[] build() {
            return DataBundleUtil.createBytes(dataMap);
        }
    }
}
