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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Process;
import android.service.notification.StatusBarNotification;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class NotificationSnapshotTest {
    private static final String PACKAGE = "com.example.chat";
    private static final long POSTED = 1700000000000L;

    private static StatusBarNotification sbn(int id, Notification notification) {
        return new StatusBarNotification(PACKAGE, PACKAGE, id, "tag" + id, 10000, 10000, 0,
                notification, Process.myUserHandle(), POSTED);
    }

    private static Notification.Builder builder() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return new Notification.Builder(RuntimeEnvironment.getApplication(),
                    "channel");
        }
        return new Notification.Builder(RuntimeEnvironment.getApplication());
    }

    private static PendingIntent intent() {
        Intent intent = new Intent("com.example.ACTION");
        return PendingIntent.getBroadcast(
                RuntimeEnvironment.getApplication(), 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Test
    public void mapsTitleTextAndMetadata() {
        Notification notification = builder()
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("  Ada  ")
                .setContentText("Lunch at twelve?")
                .setCategory(Notification.CATEGORY_MESSAGE)
                .build();

        NotificationSnapshot snapshot = NotificationSnapshot.from(sbn(1, notification));

        assertNotNull(snapshot);
        assertEquals(PACKAGE, snapshot.packageName);
        assertEquals("Ada", snapshot.title);
        assertEquals("Lunch at twelve?", snapshot.text);
        assertEquals(POSTED, snapshot.postedTime);
        assertTrue(snapshot.key.contains("tag1"));
        assertEquals(Notification.CATEGORY_MESSAGE, snapshot.category);
        assertTrue(snapshot.clearable);
    }

    @Test
    public void mapsTextLines() {
        Notification.InboxStyle style = new Notification.InboxStyle()
                .addLine("first")
                .addLine("second");
        Notification notification = builder()
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Two messages")
                .setStyle(style)
                .build();

        NotificationSnapshot snapshot = NotificationSnapshot.from(sbn(2, notification));

        assertNotNull(snapshot);
        assertEquals(2, snapshot.textLines.size());
        assertEquals("first", snapshot.textLines.get(0));
        assertEquals("second", snapshot.textLines.get(1));
    }

    @Test
    public void keepsOngoingNotifications() {
        Notification notification = builder()
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Ride in progress")
                .setOngoing(true)
                .build();

        NotificationSnapshot snapshot = NotificationSnapshot.from(sbn(3, notification));

        assertNotNull(snapshot);
        assertTrue(snapshot.ongoing);
        assertFalse(snapshot.clearable);
    }

    @Test
    public void mapsActionsWithStableIds() {
        Notification notification = builder()
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Ada")
                .addAction(0, "Reply", intent())
                .addAction(0, "Mark read", intent())
                .build();

        NotificationSnapshot snapshot = NotificationSnapshot.from(sbn(4, notification));

        assertNotNull(snapshot);
        assertEquals(2, snapshot.actions.size());
        assertEquals(0, snapshot.actions.get(0).id);
        assertEquals("Reply", snapshot.actions.get(0).title);
        assertEquals(1, snapshot.actions.get(1).id);
    }

    @Test
    public void skipsGroupSummaries() {
        Notification notification = builder()
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("3 new messages")
                .setGroupSummary(true)
                .build();

        assertNull(NotificationSnapshot.from(sbn(5, notification)));
    }

    @Test
    public void skipsEmptyNotifications() {
        Notification notification = builder()
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build();

        assertNull(NotificationSnapshot.from(sbn(6, notification)));
    }

    @Test
    public void skipsNullInput() {
        assertNull(NotificationSnapshot.from(null));
    }

    @Test
    public void truncatesOversizedText() {
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < NotificationSnapshot.MAX_TEXT + 200; i++) huge.append('x');
        Notification notification = builder()
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Big")
                .setContentText(huge.toString())
                .build();

        NotificationSnapshot snapshot = NotificationSnapshot.from(sbn(8, notification));

        assertNotNull(snapshot);
        assertEquals(NotificationSnapshot.MAX_TEXT, snapshot.text.length());
    }

    @Test
    public void survivesEncodingRoundTrip() {
        Notification notification = builder()
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Ada")
                .setContentText("Lunch at twelve?")
                .setCategory(Notification.CATEGORY_MESSAGE)
                .addAction(0, "Reply", intent())
                .build();

        NotificationSnapshot original = NotificationSnapshot.from(sbn(9, notification));
        NotificationSnapshot decoded = NotificationSnapshot.decode(original.encode());

        assertNotNull(decoded);
        assertEquals(original.key, decoded.key);
        assertEquals(original.packageName, decoded.packageName);
        assertEquals(original.title, decoded.title);
        assertEquals(original.text, decoded.text);
        assertEquals(original.postedTime, decoded.postedTime);
        assertEquals(original.category, decoded.category);
        assertEquals(1, decoded.actions.size());
        assertEquals("Reply", decoded.actions.get(0).title);
    }
}
