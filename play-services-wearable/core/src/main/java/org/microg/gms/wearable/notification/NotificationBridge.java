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

import android.util.Log;

import com.google.android.gms.wearable.DataMap;

import org.microg.gms.wearable.WearableImpl;
import org.microg.gms.wearable.databundle.DataBundleUtil;

import java.nio.charset.Charset;
import java.util.Collections;

/**
 * Relays the notifications of this device to every connected watch and the watch's reactions back.
 * <p>
 * Transport is the regular wearable message channel, so the bridge works with whatever transport
 * currently holds a peer connection and does not need one of its own.
 * <ul>
 * <li>{@link #PATH_POSTED}: the watch is to show a notification. Payload is a
 * {@link NotificationSnapshot} encoded as a data map.</li>
 * <li>{@link #PATH_DISMISS}: the notification was dismissed on the phone. Payload is a data map
 * with the notification key.</li>
 * <li>{@link #PATH_ACTION}: an action of a mirrored notification was triggered on the watch.
 * Payload is a data map with the notification key and the action id.</li>
 * </ul>
 * The phone consumes {@link #PATH_DISMISS} and {@link #PATH_ACTION} from the watch, using the same
 * payloads.
 */
public final class NotificationBridge {
    private static final String TAG = "GmsWearNotify";

    /**
     * Path a mirrored notification is posted on.
     */
    public static final String PATH_POSTED = "/notification";
    /**
     * Path a mirrored notification is removed on.
     */
    public static final String PATH_DISMISS = "/notification/dismiss";
    /**
     * Path a mirrored notification action is triggered on.
     */
    public static final String PATH_ACTION = "/notification/action";
    /**
     * Sending package for mirrored traffic. Matches the package that owns the wearable service, so
     * a peer can address it and so the data layer shows a coherent owner.
     */
    public static final String SENDING_PACKAGE = "com.google.android.gms";
    /**
     * Keys inside the dismiss and action payloads.
     */
    public static final String KEY_ID = "id";
    public static final String KEY_ACTION = "action";

    private static final Charset UTF8 = Charset.forName("UTF-8");

    /**
     * Output side of the bridge. Production always sends over the wearable message channel, tests
     * replace it.
     */
    public interface Sink {
        void send(String path, byte[] payload);
    }

    private static volatile WearableImpl wearable;
    private static volatile Sink sink;

    private NotificationBridge() {
    }

    public static void attach(WearableImpl impl) {
        wearable = impl;
        sink = null;
    }

    public static void detach(WearableImpl impl) {
        if (wearable == impl) {
            wearable = null;
            sink = null;
        }
    }

    static void setSinkForTest(Sink testSink) {
        sink = testSink;
    }

    /**
     * @return whether mirrored traffic currently has somewhere to go.
     */
    public static boolean isActive() {
        return sink != null || wearable != null;
    }

    private static void send(String path, byte[] payload) {
        Sink current = sink;
        if (current != null) {
            current.send(path, payload);
            return;
        }
        WearableImpl impl = wearable;
        if (impl == null) return;
        int receivers = impl.sendMessageToAll(SENDING_PACKAGE, path, payload);
        if (receivers == 0) Log.d(TAG, "No connected node for " + path);
    }

    public static void post(NotificationSnapshot snapshot) {
        if (snapshot == null || !isActive()) return;
        try {
            send(PATH_POSTED, snapshot.encode());
        } catch (Exception e) {
            Log.w(TAG, "Could not mirror " + snapshot.summary(), e);
        }
    }

    public static void dismiss(String key) {
        if (key == null || !isActive()) return;
        try {
            DataMap dataMap = new DataMap();
            dataMap.putString(KEY_ID, key);
            send(PATH_DISMISS, DataBundleUtil.createBytes(dataMap));
        } catch (Exception e) {
            Log.w(TAG, "Could not forward dismissal of " + key, e);
        }
    }

    /**
     * Handles a message that arrived on one of the watch to phone paths.
     *
     * @return true if the message belonged to the bridge and was consumed.
     */
    public static boolean onMessageReceived(String path, byte[] payload) {
        if (path == null) return false;
        boolean dismiss = PATH_DISMISS.equals(path);
        boolean action = PATH_ACTION.equals(path);
        if (!dismiss && !action) return false;
        if (payload == null) return true;
        try {
            DataMap dataMap = DataBundleUtil.readDataMap(payload, Collections.<com.google.android.gms.wearable.Asset>emptyList());
            String key = dataMap.getString(KEY_ID);
            if (dismiss) {
                WearNotificationListener.dismiss(key);
            } else {
                WearNotificationListener.invokeAction(key, dataMap.getInt(KEY_ACTION, -1));
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not handle " + path, e);
        }
        return true;
    }

    /**
     * Helper for transports that carry the notification key as raw bytes.
     */
    public static String decodeKey(byte[] payload) {
        return payload == null ? null : new String(payload, UTF8);
    }
}
