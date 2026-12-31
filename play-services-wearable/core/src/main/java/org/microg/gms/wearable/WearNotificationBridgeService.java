/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.google.android.gms.wearable.DataMap;

import org.microg.gms.settings.SettingsContract;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * Mirrors eligible phone notifications to connected Wear OS peers over the Wearable DataLayer
 * and executes watch-initiated dismiss and action/inline-reply commands.
 */
public class WearNotificationBridgeService extends NotificationListenerService {
    private static final String TAG = "GmsWearNotifBridge";

    public static final String PATH_NOTIFICATION_PREFIX = "/wearable/notifications/";
    public static final String PATH_NOTIFICATION_DISMISS = "/wearable/notifications/dismiss";
    public static final String PATH_NOTIFICATION_ACTION = "/wearable/notifications/action";
    public static final String LEGACY_PATH_DISMISS = "/notify/dismiss";
    public static final String LEGACY_PATH_ACTION = "/notify/action";

    public static final String KEY_NOTIFICATION_KEY = "key";
    public static final String KEY_PACKAGE_NAME = "package_name";
    public static final String KEY_ID = "id";
    public static final String KEY_TAG = "tag";
    public static final String KEY_POST_TIME = "post_time";
    public static final String KEY_TITLE = "title";
    public static final String KEY_TEXT = "text";
    public static final String KEY_SUB_TEXT = "sub_text";
    public static final String KEY_CATEGORY = "category";
    public static final String KEY_CLEARABLE = "clearable";
    public static final String KEY_ACTIONS = "actions";
    public static final String KEY_ACTION_INDEX = "action_index";
    public static final String KEY_ACTION_TITLE = "title";
    public static final String KEY_HAS_REMOTE_INPUT = "has_remote_input";
    public static final String KEY_ALLOW_FREE_FORM = "allow_free_form_input";
    public static final String KEY_REMOTE_INPUT_KEY = "remote_input_key";
    public static final String KEY_REMOTE_INPUT_LABEL = "remote_input_label";
    public static final String KEY_REMOTE_INPUT_CHOICES = "choices";
    public static final String KEY_REPLY_TEXT = "reply_text";
    public static final String KEY_OPEN_INTENT_PRESENT = "has_content_intent";

    private static volatile WeakReference<WearNotificationBridgeService> instanceRef;

    public static final class ActionSpec {
        public final String title;
        public final boolean hasIntent;
        public final boolean hasRemoteInput;
        public final boolean allowFreeFormInput;
        public final String remoteInputKey;
        public final String remoteInputLabel;
        public final String[] choices;

        public ActionSpec(
                String title,
                boolean hasIntent,
                boolean hasRemoteInput,
                boolean allowFreeFormInput,
                String remoteInputKey,
                String remoteInputLabel,
                String[] choices) {
            this.title = title;
            this.hasIntent = hasIntent;
            this.hasRemoteInput = hasRemoteInput;
            this.allowFreeFormInput = allowFreeFormInput;
            this.remoteInputKey = remoteInputKey;
            this.remoteInputLabel = remoteInputLabel;
            this.choices = choices;
        }
    }

    public static final class IndexedAction {
        public final int originalIndex;
        public final ActionSpec spec;

        public IndexedAction(int originalIndex, ActionSpec spec) {
            this.originalIndex = originalIndex;
            this.spec = spec;
        }
    }

    @Nullable
    public static WearNotificationBridgeService getInstance() {
        WeakReference<WearNotificationBridgeService> ref = instanceRef;
        return ref != null ? ref.get() : null;
    }

    public static boolean isNotificationSyncEnabled(Context context) {
        try {
            return SettingsContract.getSettings(
                    context,
                    SettingsContract.Wearable.INSTANCE.getContentUri(context),
                    new String[]{SettingsContract.Wearable.NOTIFICATION_SYNC_ENABLED},
                    cursor -> cursor.getInt(0) != 0
            );
        } catch (Exception e) {
            return true;
        }
    }

    public static boolean shouldMirrorNotification(
            @Nullable String hostGmsPackage,
            @Nullable String notificationPackage,
            int notificationFlags,
            boolean isOngoing) {
        if (notificationPackage == null || notificationPackage.isEmpty()) return false;
        if (isOngoing) return false;
        if ((notificationFlags & Notification.FLAG_ONGOING_EVENT) != 0) return false;
        if ((notificationFlags & Notification.FLAG_FOREGROUND_SERVICE) != 0) return false;
        // Notification.FLAG_LOCAL_ONLY == 0x00000100 (API 20+), Notification.FLAG_GROUP_SUMMARY == 0x00000200 (API 20+)
        if ((notificationFlags & 0x00000100) != 0) return false;
        if ((notificationFlags & 0x00000200) != 0) return false;
        if ("android".equals(notificationPackage) || "com.android.systemui".equals(notificationPackage)) {
            return false;
        }
        return !notificationPackage.equals(hostGmsPackage);
    }

    /**
     * Filters uninvokable actions while preserving each action's original index in Notification.actions[].
     * Prevents compacted-list index shifts when triggering PendingIntents (#4079).
     */
    public static List<IndexedAction> selectMirrorableActions(@Nullable ActionSpec[] rawActions) {
        List<IndexedAction> out = new ArrayList<IndexedAction>();
        if (rawActions == null) return out;
        for (int originalIndex = 0; originalIndex < rawActions.length; originalIndex++) {
            ActionSpec spec = rawActions[originalIndex];
            if (spec == null || !spec.hasIntent) continue;
            if ((spec.title == null || spec.title.isEmpty()) && !spec.hasRemoteInput) continue;
            out.add(new IndexedAction(originalIndex, spec));
        }
        return out;
    }

    public static ArrayList<DataMap> toActionDataMaps(@Nullable ActionSpec[] rawActions) {
        ArrayList<DataMap> maps = new ArrayList<DataMap>();
        for (IndexedAction item : selectMirrorableActions(rawActions)) {
            DataMap map = new DataMap();
            map.putInt(KEY_ACTION_INDEX, item.originalIndex);
            map.putString(KEY_ACTION_TITLE, item.spec.title != null ? item.spec.title : "");
            map.putBoolean(KEY_HAS_REMOTE_INPUT, item.spec.hasRemoteInput);
            map.putBoolean(KEY_ALLOW_FREE_FORM, item.spec.allowFreeFormInput);
            if (item.spec.remoteInputKey != null) {
                map.putString(KEY_REMOTE_INPUT_KEY, item.spec.remoteInputKey);
            }
            if (item.spec.remoteInputLabel != null) {
                map.putString(KEY_REMOTE_INPUT_LABEL, item.spec.remoteInputLabel);
            }
            if (item.spec.choices != null && item.spec.choices.length > 0) {
                map.putStringArray(KEY_REMOTE_INPUT_CHOICES, item.spec.choices);
            }
            maps.add(map);
        }
        return maps;
    }

    public static String buildNotificationItemPath(String notificationKey) {
        return PATH_NOTIFICATION_PREFIX + Uri.encode(notificationKey);
    }

    public static boolean isNotificationControlPath(@Nullable String path) {
        return PATH_NOTIFICATION_DISMISS.equals(path)
                || PATH_NOTIFICATION_ACTION.equals(path)
                || LEGACY_PATH_DISMISS.equals(path)
                || LEGACY_PATH_ACTION.equals(path);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instanceRef = new WeakReference<WearNotificationBridgeService>(this);
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instanceRef = new WeakReference<WearNotificationBridgeService>(this);
        if (Build.VERSION.SDK_INT >= 21) {
            syncActiveNotificationsApi21();
        }
        WearableImpl wearable = WearableImpl.getInstance();
        if (wearable != null && wearable.getMediaBridgeController() != null) {
            wearable.getMediaBridgeController().refreshSessions();
        }
    }

    @Override
    public void onListenerDisconnected() {
        WeakReference<WearNotificationBridgeService> ref = instanceRef;
        if (ref != null && ref.get() == this) {
            instanceRef = null;
        }
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        WeakReference<WearNotificationBridgeService> ref = instanceRef;
        if (ref != null && ref.get() == this) {
            instanceRef = null;
        }
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (Build.VERSION.SDK_INT >= 21 && sbn != null) {
            mirrorNotificationApi21(sbn);
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (Build.VERSION.SDK_INT >= 21 && sbn != null) {
            removeMirroredNotificationApi21(sbn);
        }
    }

    @RequiresApi(21)
    public void syncActiveNotificationsApi21() {
        if (!isNotificationSyncEnabled(this)) return;
        WearableImpl wearable = WearableImpl.getInstance();
        if (wearable == null || wearable.getConnectedNodesParcelableList().isEmpty()) return;
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) return;
            for (StatusBarNotification sbn : active) {
                if (sbn != null) {
                    mirrorNotificationApi21(sbn);
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Unable to enumerate active notifications", e);
        }
    }

    @RequiresApi(21)
    private void mirrorNotificationApi21(StatusBarNotification sbn) {
        if (!isNotificationSyncEnabled(this)) return;
        WearableImpl wearable = WearableImpl.getInstance();
        if (wearable == null || wearable.getConnectedNodesParcelableList().isEmpty()) return;

        Notification notification = sbn.getNotification();
        if (notification == null) return;
        if (!shouldMirrorNotification(getPackageName(), sbn.getPackageName(), notification.flags, sbn.isOngoing())) {
            return;
        }

        String key = sbn.getKey();
        if (TextUtils.isEmpty(key)) return;

        Bundle extras = notification.extras;
        CharSequence titleCs = extras != null ? extras.getCharSequence(Notification.EXTRA_TITLE) : null;
        CharSequence textCs = extras != null ? extras.getCharSequence(Notification.EXTRA_BIG_TEXT) : null;
        if (TextUtils.isEmpty(textCs) && extras != null) {
            textCs = extras.getCharSequence(Notification.EXTRA_TEXT);
        }
        CharSequence subTextCs = extras != null ? extras.getCharSequence(Notification.EXTRA_SUB_TEXT) : null;
        if (TextUtils.isEmpty(titleCs) && TextUtils.isEmpty(textCs)) {
            textCs = notification.tickerText;
        }
        if (TextUtils.isEmpty(titleCs) && TextUtils.isEmpty(textCs)) {
            return;
        }

        DataMap map = new DataMap();
        map.putString(KEY_NOTIFICATION_KEY, key);
        map.putString(KEY_PACKAGE_NAME, sbn.getPackageName());
        map.putInt(KEY_ID, sbn.getId());
        if (sbn.getTag() != null) {
            map.putString(KEY_TAG, sbn.getTag());
        }
        map.putLong(KEY_POST_TIME, sbn.getPostTime());
        map.putString(KEY_TITLE, titleCs != null ? titleCs.toString() : "");
        map.putString(KEY_TEXT, textCs != null ? textCs.toString() : "");
        if (subTextCs != null) {
            map.putString(KEY_SUB_TEXT, subTextCs.toString());
        }
        if (notification.category != null) {
            map.putString(KEY_CATEGORY, notification.category);
        }
        map.putBoolean(KEY_CLEARABLE, sbn.isClearable());
        map.putBoolean(KEY_OPEN_INTENT_PRESENT, notification.contentIntent != null);
        map.putDataMapArrayList(KEY_ACTIONS, toActionDataMaps(extractActionSpecsApi21(notification)));

        wearable.putInternalDataMap(buildNotificationItemPath(key), map);
    }

    @RequiresApi(21)
    private static ActionSpec[] extractActionSpecsApi21(Notification notification) {
        List<Notification.Action> candidateActions = null;
        Notification.WearableExtender wearableExtender = new Notification.WearableExtender(notification);
        List<Notification.Action> wearableActions = wearableExtender.getActions();
        if (wearableActions != null && !wearableActions.isEmpty()
                && (notification.actions == null || wearableActions.size() == notification.actions.length)) {
            candidateActions = wearableActions;
        }
        Notification.Action[] actions = candidateActions != null
                ? candidateActions.toArray(new Notification.Action[0])
                : notification.actions;
        if (actions == null || actions.length == 0) return new ActionSpec[0];

        ActionSpec[] specs = new ActionSpec[actions.length];
        for (int i = 0; i < actions.length; i++) {
            Notification.Action a = actions[i];
            if (a == null) continue;
            RemoteInput[] remoteInputs = a.getRemoteInputs();
            boolean hasRemote = remoteInputs != null && remoteInputs.length > 0;
            boolean allowFreeForm = false;
            String remoteKey = null;
            String remoteLabel = null;
            String[] choices = null;
            if (hasRemote) {
                RemoteInput primary = remoteInputs[0];
                allowFreeForm = primary.getAllowFreeFormInput();
                remoteKey = primary.getResultKey();
                remoteLabel = primary.getLabel() != null ? primary.getLabel().toString() : null;
                CharSequence[] rawChoices = primary.getChoices();
                if (rawChoices != null && rawChoices.length > 0) {
                    choices = new String[rawChoices.length];
                    for (int c = 0; c < rawChoices.length; c++) {
                        choices[c] = rawChoices[c] != null ? rawChoices[c].toString() : "";
                    }
                }
            }
            specs[i] = new ActionSpec(
                    a.title != null ? a.title.toString() : "",
                    a.actionIntent != null,
                    hasRemote,
                    allowFreeForm,
                    remoteKey,
                    remoteLabel,
                    choices
            );
        }
        return specs;
    }

    @RequiresApi(21)
    private void removeMirroredNotificationApi21(StatusBarNotification sbn) {
        WearableImpl wearable = WearableImpl.getInstance();
        if (wearable == null) return;
        String key = sbn.getKey();
        if (TextUtils.isEmpty(key)) return;
        wearable.deleteInternalDataItem(buildNotificationItemPath(key));
    }

    public boolean handleRemoteCommand(String path, @Nullable byte[] payload) {
        if (Build.VERSION.SDK_INT < 21 || payload == null) return false;
        DataMap dataMap;
        try {
            dataMap = DataMap.fromByteArray(payload);
        } catch (Exception e) {
            String keyStr = new String(payload).trim();
            if ((PATH_NOTIFICATION_DISMISS.equals(path) || LEGACY_PATH_DISMISS.equals(path)) && !keyStr.isEmpty()) {
                return dismissNotificationApi21(keyStr);
            }
            return false;
        }
        String key = dataMap.getString(KEY_NOTIFICATION_KEY);
        if (TextUtils.isEmpty(key)) return false;

        if (PATH_NOTIFICATION_DISMISS.equals(path) || LEGACY_PATH_DISMISS.equals(path)) {
            return dismissNotificationApi21(key);
        }
        if (PATH_NOTIFICATION_ACTION.equals(path) || LEGACY_PATH_ACTION.equals(path)) {
            int actionIndex = dataMap.getInt(KEY_ACTION_INDEX, -1);
            String replyText = dataMap.containsKey(KEY_REPLY_TEXT) ? dataMap.getString(KEY_REPLY_TEXT) : null;
            return executeNotificationActionApi21(key, actionIndex, replyText);
        }
        return false;
    }

    @RequiresApi(21)
    private boolean dismissNotificationApi21(String notificationKey) {
        try {
            cancelNotification(notificationKey);
            WearableImpl wearable = WearableImpl.getInstance();
            if (wearable != null) {
                wearable.deleteInternalDataItem(buildNotificationItemPath(notificationKey));
            }
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "Failed dismissing notification " + notificationKey, e);
            return false;
        }
    }

    @RequiresApi(21)
    private boolean executeNotificationActionApi21(String notificationKey, int originalActionIndex, @Nullable String replyText) {
        StatusBarNotification target = findActiveNotificationApi21(notificationKey);
        if (target == null || target.getNotification() == null) return false;
        Notification notification = target.getNotification();

        if (originalActionIndex == -1 && replyText == null && notification.contentIntent != null) {
            try {
                notification.contentIntent.send();
                return true;
            } catch (PendingIntent.CanceledException e) {
                Log.w(TAG, "Notification contentIntent canceled for " + notificationKey, e);
                return false;
            }
        }

        if (notification.actions == null || originalActionIndex < 0 || originalActionIndex >= notification.actions.length) {
            Log.w(TAG, "Out-of-bounds action index " + originalActionIndex + " for " + notificationKey);
            return false;
        }
        Notification.Action action = notification.actions[originalActionIndex];
        if (action == null || action.actionIntent == null) return false;

        try {
            RemoteInput[] remoteInputs = action.getRemoteInputs();
            if (replyText != null && remoteInputs != null && remoteInputs.length > 0) {
                Intent fillIn = new Intent();
                Bundle results = new Bundle();
                for (RemoteInput input : remoteInputs) {
                    if (input != null && input.getResultKey() != null) {
                        results.putCharSequence(input.getResultKey(), replyText);
                    }
                }
                RemoteInput.addResultsToIntent(remoteInputs, fillIn, results);
                action.actionIntent.send(this, 0, fillIn);
            } else {
                action.actionIntent.send();
            }
            return true;
        } catch (PendingIntent.CanceledException e) {
            Log.w(TAG, "Notification action PendingIntent canceled for " + notificationKey, e);
            return false;
        }
    }

    @RequiresApi(21)
    @Nullable
    private StatusBarNotification findActiveNotificationApi21(String notificationKey) {
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) return null;
            for (StatusBarNotification sbn : active) {
                if (sbn != null && notificationKey.equals(sbn.getKey())) {
                    return sbn;
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Unable to look up active notification " + notificationKey, e);
        }
        return null;
    }
}
