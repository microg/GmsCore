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

import android.app.Notification;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;

import com.google.android.gms.wearable.DataMap;

import org.microg.gms.wearable.databundle.DataBundleUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The part of a {@link StatusBarNotification} that is meaningful on a paired watch.
 * <p>
 * This is deliberately a plain value object: everything that needs the notification service or a
 * connection lives in {@link WearNotificationListener} and {@link NotificationBridge}, so the
 * mapping and the wire format can be unit tested without either.
 */
public class NotificationSnapshot {
    /**
     * Upper bounds applied when a notification is larger than a watch would ever show.
     */
    static final int MAX_TITLE = 512;
    static final int MAX_TEXT = 1024;
    static final int MAX_LINES = 8;
    static final int MAX_ACTIONS = 3;

    public String key;
    public String packageName;
    public String title;
    public String text;
    public List<String> textLines = new ArrayList<String>();
    public List<Action> actions = new ArrayList<Action>();
    public long postedTime;
    public boolean ongoing;
    public boolean clearable;
    public String category;

    public static class Action {
        public int id;
        public String title;

        public Action(int id, String title) {
            this.id = id;
            this.title = title;
        }
    }

    private static String truncate(CharSequence value, int max) {
        if (value == null) return null;
        String s = value.toString().trim();
        if (s.isEmpty()) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }

    /**
     * @return the snapshot for {@code sbn}, or {@code null} if this notification carries nothing a
     * watch could show (group summaries, silent service notifications, empty notifications).
     */
    public static NotificationSnapshot from(StatusBarNotification sbn) {
        if (sbn == null) return null;
        Notification notification = sbn.getNotification();
        if (notification == null) return null;
        Bundle extras = notification.extras;
        if (extras == null) extras = new Bundle();

        String title = truncate(extras.getCharSequence(Notification.EXTRA_TITLE), MAX_TITLE);
        String text = truncate(extras.getCharSequence(Notification.EXTRA_TEXT), MAX_TEXT);
        List<String> lines = new ArrayList<String>();
        CharSequence[] textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (textLines != null) {
            for (CharSequence line : textLines) {
                String s = truncate(line, MAX_TEXT);
                if (s != null && lines.size() < MAX_LINES) lines.add(s);
            }
        }
        if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return null;
        if (title == null && text == null && lines.isEmpty()) return null;

        NotificationSnapshot snapshot = new NotificationSnapshot();
        snapshot.key = sbn.getKey();
        snapshot.packageName = sbn.getPackageName();
        snapshot.title = title;
        snapshot.text = text;
        snapshot.textLines = lines;
        snapshot.postedTime = sbn.getPostTime();
        snapshot.ongoing = (notification.flags & Notification.FLAG_ONGOING_EVENT) != 0;
        snapshot.clearable = sbn.isClearable();
        snapshot.category = notification.category;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH && notification.actions != null) {
            int id = 0;
            for (Notification.Action action : notification.actions) {
                if (action.title == null || action.actionIntent == null) continue;
                snapshot.actions.add(new Action(id, truncate(action.title, MAX_TITLE)));
                if (++id >= MAX_ACTIONS) break;
            }
        }
        return snapshot;
    }

    public DataMap toDataMap() {
        DataMap dataMap = new DataMap();
        dataMap.putString("id", key);
        dataMap.putString("package", packageName);
        if (title != null) dataMap.putString("title", title);
        if (text != null) dataMap.putString("text", text);
        if (!textLines.isEmpty()) dataMap.putStringArrayList("lines", new ArrayList<String>(textLines));
        dataMap.putLong("time", postedTime);
        dataMap.putBoolean("ongoing", ongoing);
        dataMap.putBoolean("clearable", clearable);
        if (category != null) dataMap.putString("category", category);
        if (!actions.isEmpty()) {
            ArrayList<DataMap> actionMaps = new ArrayList<DataMap>();
            for (Action action : actions) {
                DataMap actionMap = new DataMap();
                actionMap.putInt("id", action.id);
                actionMap.putString("title", action.title);
                actionMaps.add(actionMap);
            }
            dataMap.putDataMapArrayList("actions", actionMaps);
        }
        return dataMap;
    }

    public byte[] encode() {
        return DataBundleUtil.createBytes(toDataMap());
    }

    public static NotificationSnapshot fromDataMap(DataMap dataMap) {
        if (dataMap == null) return null;
        String key = dataMap.getString("id");
        if (key == null) return null;
        NotificationSnapshot snapshot = new NotificationSnapshot();
        snapshot.key = key;
        snapshot.packageName = dataMap.getString("package");
        snapshot.title = dataMap.getString("title");
        snapshot.text = dataMap.getString("text");
        List<String> lines = dataMap.getStringArrayList("lines");
        snapshot.textLines = lines == null ? new ArrayList<String>() : new ArrayList<String>(lines);
        snapshot.postedTime = dataMap.getLong("time");
        snapshot.ongoing = dataMap.getBoolean("ongoing");
        snapshot.clearable = dataMap.getBoolean("clearable");
        snapshot.category = dataMap.getString("category");
        List<DataMap> actionMaps = dataMap.getDataMapArrayList("actions");
        if (actionMaps != null) {
            for (DataMap actionMap : actionMaps) {
                snapshot.actions.add(new Action(actionMap.getInt("id"), actionMap.getString("title")));
            }
        }
        return snapshot;
    }

    public static NotificationSnapshot decode(byte[] payload) {
        if (payload == null) return null;
        return fromDataMap(DataBundleUtil.readDataMap(payload, Collections.<com.google.android.gms.wearable.Asset>emptyList()));
    }

    /**
     * @return a short single line representation, for logging.
     */
    public String summary() {
        return packageName + " / " + key + " (" + (title == null ? "" : title) + ")";
    }
}
