/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable.location;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.internal.ClientIdentity;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.internal.LocationRequestInternal;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableListenerService;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class WearableLocationService extends WearableListenerService {
    private static final String TAG = "GmsWearLocSvc";

    public static final String PATH_LOCATION_REQUESTS = "com/google/android/location/fused/wearable/LOCATION_REQUESTS";
    public static final String PATH_CAPABILITY_QUERY = "com/google/android/location/fused/wearable/CAPABILITY_QUERY";
    public static final String PATH_CAPABILITY = "com/google/android/location/fused/wearable/CAPABILITY";

    private GoogleApiClient apiClient;
    private final Map<String, Collection<LocationRequestInternal>> requestMap = new HashMap<String, Collection<LocationRequestInternal>>();

    private static String stripLeadingSlash(String path) {
        if (path == null) return "";
        return path.startsWith("/") ? path.substring(1) : path;
    }

    @Override
    public void onMessageReceived(MessageEvent messageEvent) {
        String normalizedPath = stripLeadingSlash(messageEvent.getPath());
        if (PATH_LOCATION_REQUESTS.equals(normalizedPath)) {
            DataMap dataMap = DataMap.fromByteArray(messageEvent.getData());
            onLocationRequests(messageEvent.getSourceNodeId(), readLocationRequestList(dataMap, this), dataMap.getBoolean("TRIGGER_UPDATE", false));
        } else if (PATH_CAPABILITY_QUERY.equals(normalizedPath)) {
            onCapabilityQuery(messageEvent.getSourceNodeId());
        }
    }

    @Override
    public void onPeerDisconnected(Node peer) {
        onLocationRequests(peer.getId(), null, false);
    }

    @Override
    public void onDestroy() {
        if (apiClient != null && (apiClient.isConnected() || apiClient.isConnecting())) {
            apiClient.disconnect();
        }
        super.onDestroy();
    }

    public void onLocationRequests(String nodeId, Collection<LocationRequestInternal> requests, boolean triggerUpdate) {
        if (requests == null || requests.isEmpty()) {
            requestMap.remove(nodeId);
        } else {
            requestMap.put(nodeId, requests);
        }
        Log.d(TAG, "Requests: " + requestMap.entrySet());
    }

    public void onCapabilityQuery(String nodeId) {
        Wearable.MessageApi.sendMessage(getApiClient(), nodeId, PATH_CAPABILITY, writeLocationCapability(new DataMap(), true).toByteArray());
    }

    private GoogleApiClient getApiClient() {
        if (apiClient == null) {
            apiClient = new GoogleApiClient.Builder(this).addApi(Wearable.API).build();
        }
        if (!apiClient.isConnected()) {
            apiClient.connect();
        }
        return apiClient;
    }

    public static DataMap writeLocationCapability(DataMap dataMap, boolean locationCapable) {
        dataMap.putBoolean("CAPABILITY_LOCATION", locationCapable);
        return dataMap;
    }

    public static Collection<LocationRequestInternal> readLocationRequestList(DataMap dataMap, Context context) {
        if (!dataMap.containsKey("REQUEST_LIST")) {
            Log.w(TAG, "malformed DataMap: missing key REQUEST_LIST");
            return Collections.emptyList();
        }
        List<DataMap> requestMapList = dataMap.getDataMapArrayList("REQUEST_LIST");
        if (requestMapList == null) return Collections.emptyList();
        List<LocationRequestInternal> locationRequests = new ArrayList<LocationRequestInternal>();
        for (DataMap map : requestMapList) {
            locationRequests.add(readLocationRequest(map, context));
        }
        return locationRequests;
    }

    private static LocationRequestInternal readLocationRequest(DataMap dataMap, Context context) {
        LocationRequest locationRequest = new LocationRequest();
        LocationRequestInternal request = new LocationRequestInternal(locationRequest);
        request.triggerUpdate = true;
        request.clients = Collections.emptyList();

        if (dataMap.containsKey("PRIORITY"))
            locationRequest.setPriority(dataMap.getInt("PRIORITY", 0));
        if (dataMap.containsKey("INTERVAL_MS"))
            locationRequest.setInterval(dataMap.getLong("INTERVAL_MS", 0));
        if (dataMap.containsKey("FASTEST_INTERVAL_MS"))
            locationRequest.setFastestInterval(dataMap.getLong("FASTEST_INTERVAL_MS", 0));
        if (dataMap.containsKey("MAX_WAIT_TIME_MS"))
            locationRequest.setMaxWaitTime(dataMap.getLong("MAX_WAIT_TIME_MS", 0));
        if (dataMap.containsKey("SMALLEST_DISPLACEMENT_METERS"))
            locationRequest.setSmallestDisplacement(dataMap.getFloat("SMALLEST_DISPLACEMENT_METERS", 0));
        if (dataMap.containsKey("NUM_UPDATES"))
            locationRequest.setNumUpdates(dataMap.getInt("NUM_UPDATES", 0));
        if (dataMap.containsKey("EXPIRATION_DURATION_MS"))
            locationRequest.setExpirationDuration(dataMap.getLong("EXPIRATION_DURATION_MS", 0));
        if (dataMap.containsKey("TAG"))
            request.tag = dataMap.getString("TAG");
        if (dataMap.containsKey("CLIENTS_PACKAGE_ARRAY")) {
            String[] packages = dataMap.getStringArray("CLIENTS_PACKAGE_ARRAY");
            if (packages != null) {
                request.clients = new ArrayList<ClientIdentity>();
                for (String packageName : packages) {
                    request.clients.add(generateClientIdentity(packageName, context));
                }
            }
        }

        return request;
    }

    private static ClientIdentity generateClientIdentity(String packageName, Context context) {
        ClientIdentity identity = new ClientIdentity();
        try {
            identity.uid = context.getPackageManager().getApplicationInfo(packageName, 0).uid;
            identity.packageName = packageName;
        } catch (PackageManager.NameNotFoundException e) {
            Log.w(TAG, "Unknown client identity: " + packageName, e);
            identity.uid = context.getApplicationInfo().uid;
            identity.packageName = context.getPackageName();
        }
        return identity;
    }
}
