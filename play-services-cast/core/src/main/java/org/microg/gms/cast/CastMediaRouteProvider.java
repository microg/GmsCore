/*
 * Copyright (C) 2013-2017 microG Project Team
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

package org.microg.gms.cast;

import android.content.Context;
import android.content.IntentFilter;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.mediarouter.media.MediaControlIntent;
import androidx.mediarouter.media.MediaRouteDescriptor;
import androidx.mediarouter.media.MediaRouteDiscoveryRequest;
import androidx.mediarouter.media.MediaRouteProvider;
import androidx.mediarouter.media.MediaRouteProviderDescriptor;
import androidx.mediarouter.media.MediaRouter;

import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastMediaControlIntent;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class CastMediaRouteProvider extends MediaRouteProvider {
    private static final String TAG = CastMediaRouteProvider.class.getSimpleName();
    static final String CAST_SERVICE_TYPE = "_googlecast._tcp.";
    static final int MAX_VOLUME = 20;
    private static final int DEFAULT_CAPABILITIES =
            CastDevice.CAPABILITY_VIDEO_OUT | CastDevice.CAPABILITY_AUDIO_OUT;

    private final Map<String, CastDevice> castDevices = new ConcurrentHashMap<String, CastDevice>();
    private final Map<String, String> serviceCastIds = new ConcurrentHashMap<String, String>();
    private final Map<String, Integer> routeVolumes = new ConcurrentHashMap<String, Integer>();
    private final Map<String, Integer> routeConnectionStates = new ConcurrentHashMap<String, Integer>();
    private final Set<String> customCategories = Collections.synchronizedSet(new LinkedHashSet<String>());

    private final Object resolveLock = new Object();
    private final ArrayDeque<NsdServiceInfo> resolveQueue = new ArrayDeque<NsdServiceInfo>();
    private boolean resolving = false;

    private final Handler mainHandler;
    private final NsdManager nsdManager;
    private final NsdManager.DiscoveryListener discoveryListener;

    private enum State {
        NOT_DISCOVERING,
        DISCOVERY_REQUESTED,
        DISCOVERING,
        DISCOVERY_STOP_REQUESTED,
    }

    private volatile State state = State.NOT_DISCOVERING;

    private static final ArrayList<IntentFilter> BASE_CONTROL_FILTERS = new ArrayList<IntentFilter>();

    static {
        IntentFilter filter;

        filter = new IntentFilter();
        filter.addCategory(CastMediaControlIntent.CATEGORY_CAST);
        BASE_CONTROL_FILTERS.add(filter);

        filter = new IntentFilter();
        filter.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
        filter.addAction(MediaControlIntent.ACTION_PLAY);
        filter.addDataScheme("http");
        filter.addDataScheme("https");
        String[] types = {
                "image/jpeg",
                "image/pjpeg",
                "image/jpg",
                "image/webp",
                "image/png",
                "image/gif",
                "image/bmp",
                "image/vnd.microsoft.icon",
                "image/x-icon",
                "image/x-xbitmap",
                "audio/wav",
                "audio/x-wav",
                "audio/mp3",
                "audio/x-mp3",
                "audio/x-m4a",
                "audio/mpeg",
                "audio/webm",
                "audio/ogg",
                "audio/x-matroska",
                "video/mp4",
                "video/x-m4v",
                "video/mp2t",
                "video/webm",
                "video/ogg",
                "video/x-matroska",
                "application/x-mpegurl",
                "application/vnd.apple.mpegurl",
                "application/dash+xml",
                "application/vnd.ms-sstr+xml",
        };
        for (String type : types) {
            try {
                filter.addDataType(type);
            } catch (IntentFilter.MalformedMimeTypeException ex) {
                Log.e(TAG, "Error adding filter type " + type);
            }
        }
        BASE_CONTROL_FILTERS.add(filter);

        filter = new IntentFilter();
        filter.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
        filter.addAction(MediaControlIntent.ACTION_PAUSE);
        BASE_CONTROL_FILTERS.add(filter);

        filter = new IntentFilter();
        filter.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
        filter.addAction(MediaControlIntent.ACTION_RESUME);
        BASE_CONTROL_FILTERS.add(filter);

        filter = new IntentFilter();
        filter.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
        filter.addAction(MediaControlIntent.ACTION_STOP);
        BASE_CONTROL_FILTERS.add(filter);

        filter = new IntentFilter();
        filter.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
        filter.addAction(MediaControlIntent.ACTION_SEEK);
        BASE_CONTROL_FILTERS.add(filter);

        filter = new IntentFilter();
        filter.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
        filter.addAction(MediaControlIntent.ACTION_GET_STATUS);
        BASE_CONTROL_FILTERS.add(filter);

        filter = new IntentFilter();
        filter.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
        filter.addAction(MediaControlIntent.ACTION_START_SESSION);
        BASE_CONTROL_FILTERS.add(filter);

        filter = new IntentFilter();
        filter.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
        filter.addAction(MediaControlIntent.ACTION_GET_SESSION_STATUS);
        BASE_CONTROL_FILTERS.add(filter);

        filter = new IntentFilter();
        filter.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
        filter.addAction(MediaControlIntent.ACTION_END_SESSION);
        BASE_CONTROL_FILTERS.add(filter);

        filter = new IntentFilter();
        filter.addCategory(CastMediaControlIntent.CATEGORY_CAST_REMOTE_PLAYBACK);
        filter.addAction(CastMediaControlIntent.ACTION_SYNC_STATUS);
        BASE_CONTROL_FILTERS.add(filter);
    }

    public CastMediaRouteProvider(Context context) {
        super(context);
        this.mainHandler = new Handler(Looper.getMainLooper());
        this.nsdManager = (NsdManager) context.getApplicationContext().getSystemService(Context.NSD_SERVICE);

        this.discoveryListener = new NsdManager.DiscoveryListener() {
            @Override
            public void onDiscoveryStarted(String regType) {
                state = State.DISCOVERING;
            }

            @Override
            public void onServiceFound(NsdServiceInfo service) {
                if (service != null) {
                    enqueueResolve(service);
                }
            }

            @Override
            public void onServiceLost(NsdServiceInfo serviceInfo) {
                if (serviceInfo != null) {
                    onChromeCastLost(serviceInfo.getServiceName());
                }
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
                state = State.NOT_DISCOVERING;
            }

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                Log.w(TAG, "NSD start discovery failed with error code " + errorCode);
                state = State.NOT_DISCOVERING;
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
                Log.w(TAG, "NSD stop discovery failed with error code " + errorCode);
                state = State.DISCOVERING;
            }
        };
    }

    private void enqueueResolve(NsdServiceInfo service) {
        synchronized (resolveLock) {
            resolveQueue.addLast(service);
            if (!resolving) {
                drainResolveQueueLocked();
            }
        }
    }

    private void drainResolveQueueLocked() {
        if (nsdManager == null) {
            resolveQueue.clear();
            resolving = false;
            return;
        }
        NsdServiceInfo next = resolveQueue.pollFirst();
        if (next == null) {
            resolving = false;
            return;
        }
        resolving = true;
        try {
            nsdManager.resolveService(next, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
                    if (errorCode != NsdManager.FAILURE_ALREADY_ACTIVE) {
                        Log.w(TAG, "NSD resolve failed with error code " + errorCode);
                    }
                    synchronized (resolveLock) {
                        drainResolveQueueLocked();
                    }
                }

                @Override
                public void onServiceResolved(NsdServiceInfo serviceInfo) {
                    try {
                        handleResolvedService(serviceInfo);
                    } finally {
                        synchronized (resolveLock) {
                            drainResolveQueueLocked();
                        }
                    }
                }
            });
        } catch (IllegalArgumentException ex) {
            Log.w(TAG, "Failed to invoke resolveService", ex);
            drainResolveQueueLocked();
        }
    }

    private void handleResolvedService(NsdServiceInfo serviceInfo) {
        if (serviceInfo == null) {
            return;
        }
        String serviceName = serviceInfo.getServiceName();
        InetAddress host = serviceInfo.getHost();
        int port = serviceInfo.getPort();
        if (host == null) {
            return;
        }
        CastDevice device;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            device = parseCastDeviceFromAttributes(serviceName, host, port, serviceInfo.getAttributes());
        } else {
            String fallbackId = serviceName != null ? serviceName : host.getHostAddress();
            int effectivePort = port > 0 ? port : CastDeviceControllerImpl.DEFAULT_CAST_PORT;
            device = new CastDevice(fallbackId, serviceName, host, effectivePort, "", fallbackId, "Chromecast", "", 0, DEFAULT_CAPABILITIES);
        }
        if (device != null) {
            onChromeCastDiscovered(serviceName, device);
        }
    }

    static CastDevice parseCastDeviceFromAttributes(
            String serviceName, InetAddress host, int port, Map<String, byte[]> attributes) {
        if (host == null || attributes == null) {
            return null;
        }
        String id = getAttributeString(attributes, "id");
        if (id == null || id.isEmpty()) {
            return null;
        }
        String friendlyName = getAttributeString(attributes, "fn");
        if (friendlyName == null || friendlyName.isEmpty()) {
            friendlyName = (serviceName != null && !serviceName.isEmpty()) ? serviceName : id;
        }
        String modelName = getAttributeString(attributes, "md");
        if (modelName == null || modelName.isEmpty()) {
            modelName = "Chromecast";
        }
        String deviceVersion = getAttributeString(attributes, "ve");
        if (deviceVersion == null) {
            deviceVersion = "";
        }
        String iconPath = getAttributeString(attributes, "ic");
        if (iconPath == null) {
            iconPath = "";
        }
        int status = parseIntAttribute(attributes, "st", 0);
        int capabilities = parseIntAttribute(attributes, "ca", DEFAULT_CAPABILITIES);
        int effectivePort = port > 0 ? port : CastDeviceControllerImpl.DEFAULT_CAST_PORT;
        return new CastDevice(id, serviceName, host, effectivePort, deviceVersion, friendlyName, modelName, iconPath, status, capabilities);
    }

    private static String getAttributeString(Map<String, byte[]> attributes, String key) {
        byte[] raw = attributes.get(key);
        if (raw == null) {
            return null;
        }
        return new String(raw, StandardCharsets.UTF_8);
    }

    private static int parseIntAttribute(Map<String, byte[]> attributes, String key, int defaultValue) {
        String value = getAttributeString(attributes, key);
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return defaultValue;
        }
    }

    private void onChromeCastDiscovered(String serviceName, CastDevice castDevice) {
        String id = castDevice.getDeviceId();
        castDevices.put(id, castDevice);
        if (serviceName != null) {
            serviceCastIds.put(serviceName, id);
        }
        if (!routeVolumes.containsKey(id)) {
            routeVolumes.put(id, MAX_VOLUME / 2);
        }
        if (!routeConnectionStates.containsKey(id)) {
            routeConnectionStates.put(id, MediaRouter.RouteInfo.CONNECTION_STATE_DISCONNECTED);
        }
        publishRoutesInMainThread();
    }

    private void onChromeCastLost(String serviceName) {
        if (serviceName == null) {
            return;
        }
        String id = serviceCastIds.remove(serviceName);
        if (id != null) {
            castDevices.remove(id);
            routeVolumes.remove(id);
            routeConnectionStates.remove(id);
            publishRoutesInMainThread();
        }
    }

    void updateRouteState(String routeId, int connectionState) {
        if (routeId == null || !castDevices.containsKey(routeId)) {
            return;
        }
        routeConnectionStates.put(routeId, connectionState);
        publishRoutesInMainThread();
    }

    void updateRouteVolume(String routeId, int volume) {
        if (routeId == null || !castDevices.containsKey(routeId)) {
            return;
        }
        int clamped = Math.max(0, Math.min(MAX_VOLUME, volume));
        routeVolumes.put(routeId, clamped);
        publishRoutesInMainThread();
    }

    int getRouteVolume(String routeId) {
        Integer volume = routeVolumes.get(routeId);
        return volume != null ? volume : MAX_VOLUME / 2;
    }

    @Override
    public void onDiscoveryRequestChanged(MediaRouteDiscoveryRequest request) {
        if (nsdManager == null) {
            return;
        }

        boolean shouldDiscover = false;
        boolean categoriesUpdated = false;

        if (request != null && request.isValid() && request.getSelector() != null) {
            List<String> categories = request.getSelector().getControlCategories();
            for (String category : categories) {
                if (CastMediaControlIntent.isCategoryForCast(category)) {
                    shouldDiscover = true;
                    if (customCategories.add(category)) {
                        categoriesUpdated = true;
                    }
                } else if (MediaControlIntent.CATEGORY_REMOTE_PLAYBACK.equals(category)) {
                    shouldDiscover = true;
                }
            }
            if (request.isActiveScan() && !categories.isEmpty()) {
                shouldDiscover = true;
            }
        }

        if (categoriesUpdated && !castDevices.isEmpty()) {
            publishRoutesInMainThread();
        }

        if (shouldDiscover) {
            if (state == State.NOT_DISCOVERING) {
                try {
                    state = State.DISCOVERY_REQUESTED;
                    nsdManager.discoverServices(CAST_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener);
                } catch (IllegalArgumentException ex) {
                    Log.w(TAG, "Failed to start NSD discovery", ex);
                    state = State.NOT_DISCOVERING;
                }
            }
        } else {
            if (state == State.DISCOVERING) {
                try {
                    state = State.DISCOVERY_STOP_REQUESTED;
                    nsdManager.stopServiceDiscovery(discoveryListener);
                } catch (IllegalArgumentException ex) {
                    Log.w(TAG, "Failed to stop NSD discovery", ex);
                    state = State.NOT_DISCOVERING;
                }
            }
        }
    }

    @Override
    public RouteController onCreateRouteController(String routeId) {
        CastDevice castDevice = castDevices.get(routeId);
        if (castDevice == null) {
            return null;
        }
        return new CastMediaRouteController(this, routeId, castDevice.getAddress(), castDevice.getServicePort());
    }

    private void publishRoutesInMainThread() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                publishRoutes();
            }
        });
    }

    private void publishRoutes() {
        List<String> categoriesSnapshot;
        synchronized (customCategories) {
            categoriesSnapshot = new ArrayList<String>(customCategories);
        }

        MediaRouteProviderDescriptor.Builder builder = new MediaRouteProviderDescriptor.Builder();
        for (CastDevice castDevice : castDevices.values()) {
            ArrayList<IntentFilter> controlFilters = new ArrayList<IntentFilter>(BASE_CONTROL_FILTERS);
            for (String category : categoriesSnapshot) {
                if (!CastMediaControlIntent.CATEGORY_CAST.equals(category)) {
                    IntentFilter filter = new IntentFilter();
                    filter.addCategory(category);
                    controlFilters.add(filter);
                }
            }

            String deviceId = castDevice.getDeviceId();
            int deviceType = castDevice.hasCapability(CastDevice.CAPABILITY_VIDEO_OUT)
                    ? MediaRouter.RouteInfo.DEVICE_TYPE_TV
                    : MediaRouter.RouteInfo.DEVICE_TYPE_SPEAKER;
            Integer volumeObj = routeVolumes.get(deviceId);
            int volume = volumeObj != null ? volumeObj : MAX_VOLUME / 2;
            Integer connObj = routeConnectionStates.get(deviceId);
            int connectionState = connObj != null ? connObj : MediaRouter.RouteInfo.CONNECTION_STATE_DISCONNECTED;

            Bundle extras = new Bundle();
            castDevice.putInBundle(extras);
            MediaRouteDescriptor route = new MediaRouteDescriptor.Builder(
                    deviceId,
                    castDevice.getFriendlyName())
                    .setDescription(castDevice.getModelName())
                    .addControlFilters(controlFilters)
                    .setDeviceType(deviceType)
                    .setPlaybackType(MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE)
                    .setVolumeHandling(MediaRouter.RouteInfo.PLAYBACK_VOLUME_VARIABLE)
                    .setVolumeMax(MAX_VOLUME)
                    .setVolume(volume)
                    .setEnabled(true)
                    .setExtras(extras)
                    .setConnectionState(connectionState)
                    .build();
            builder.addRoute(route);
        }
        setDescriptor(builder.build());
    }
}
