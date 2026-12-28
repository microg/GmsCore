/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.text.TextUtils;
import android.util.Log;

import com.google.android.gms.wearable.DataMap;
import org.microg.gms.common.Constants;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.Request;
import org.microg.wearable.proto.RootMessage;
import okio.ByteString;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local, connected-peer-only implementation of the stock watch's phone finder. */
final class RingPhoneManager {
    private static final String TAG = "GmsWearRing";
    private static final String RING = "com.google.android.gms.mdm.ACTION_RING";
    private static final String CANCEL = "com.google.android.gms.mdm.ACTION_CANCEL_RING";
    private static final String STARTED = "com.google.android.gms.mdm.RING_STARTED";
    private static final String LEGACY_CAPABILITY = "com.google.android.gms.mdm.RING_CAPABILITY";
    private static final ComponentName SERVICE = new ComponentName(Constants.GMS_PACKAGE_NAME,
            "org.microg.gms.findmydevice.AlarmRingService");
    private final Context context;
    private final WearableImpl wearable;
    private final NodeDatabaseHelper database;
    private final RpcHelper rpcHelper;

    RingPhoneManager(Context context, WearableImpl wearable, NodeDatabaseHelper database, RpcHelper rpcHelper) {
        this.context = context;
        this.wearable = wearable;
        this.database = database;
        this.rpcHelper = rpcHelper;
    }

    void announce() {
        try {
            ServiceInfo service = context.getPackageManager().getServiceInfo(SERVICE, 0);
            if (!service.enabled || service.exported) return;
        } catch (PackageManager.NameNotFoundException e) {
            // The wearable library may be built without the phone alarm service.
            return;
        }
        String path = "/capabilities/" + Constants.GMS_PACKAGE_NAME + "/"
                + Constants.GMS_PACKAGE_SIGNATURE_SHA1 + "/" + Uri.encode("mdm/ringable");
        putIfAbsent(path, null);
        DataMap legacy = new DataMap();
        legacy.putBoolean("sendsRingStarted", true);
        putIfAbsent(LEGACY_CAPABILITY, legacy.toByteArray());
    }

    private void putIfAbsent(String path, byte[] data) {
        try (Cursor cursor = database.getDataItemsByHostAndPath(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, wearable.getLocalNodeId(), path)) {
            if (cursor.moveToFirst()) return;
        }
        DataItemInternal item = new DataItemInternal(wearable.getLocalNodeId(), path);
        item.data = data;
        wearable.syncRecordToAll(wearable.putDataItem(Constants.GMS_PACKAGE_NAME,
                Constants.GMS_PACKAGE_SIGNATURE_SHA1, wearable.getLocalNodeId(), item));
    }

    interface ConnectedPeer {
        boolean isConnected();
    }

    boolean receive(WearableConnection connection, String peer, Request request, ConnectedPeer connected) {
        if (!RING.equals(request.path) && !CANCEL.equals(request.path)) return false;
        // Consume reserved paths even when rejected: never forward a failed privileged request.
        if (TextUtils.isEmpty(peer) || !connected.isConnected()
                || !Constants.GMS_PACKAGE_NAME.equals(request.packageName)
                || !Constants.GMS_PACKAGE_SIGNATURE_SHA1.equals(request.signatureDigest)
                || (!TextUtils.isEmpty(request.sourceNodeId) && !peer.equals(request.sourceNodeId))
                || (!TextUtils.isEmpty(request.targetNodeId) && !wearable.getLocalNodeId().equals(request.targetNodeId))
                || (request.rawData != null && request.rawData.size() != 0)) {
            Log.w(TAG, "Rejected phone finder request");
            return true;
        }
        Intent intent = new Intent(CANCEL.equals(request.path) ? "alarm_ring_stop" : "alarm_ring_start")
                .setComponent(SERVICE).putExtra("wearableNodeId", peer);
        if (RING.equals(request.path)) {
            intent.putExtra("wearableResultReceiver", new ResultReceiver(wearable.networkHandler) {
                private final AtomicBoolean replied = new AtomicBoolean();
                @Override protected void onReceiveResult(int code, Bundle data) {
                    if (code != Activity.RESULT_OK || !connected.isConnected() || !replied.compareAndSet(false, true)) return;
                    RpcHelper.RpcConnectionState state = rpcHelper.useConnectionState(Constants.GMS_PACKAGE_NAME, peer, STARTED);
                    Request response = new Request.Builder().requestId(state.lastRequestId).generation(state.generation).unknown5(0)
                            .sourceNodeId(wearable.getLocalNodeId()).targetNodeId(peer)
                            .packageName(Constants.GMS_PACKAGE_NAME).signatureDigest(Constants.GMS_PACKAGE_SIGNATURE_SHA1)
                            .path(STARTED).rawData(ByteString.EMPTY).build();
                    try {
                        connection.writeMessage(new RootMessage.Builder().rpcRequest(response).build());
                        Log.d(TAG, "Confirmed phone ringing to connected watch");
                    } catch (IOException e) {
                        Log.w(TAG, "Unable to acknowledge phone ringing", e);
                    }
                }
            });
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
            else context.startService(intent);
        } catch (RuntimeException e) {
            // A denied background start must not claim success to the watch.
            Log.w(TAG, "Unable to start phone finder service", e);
        }
        return true;
    }
}
