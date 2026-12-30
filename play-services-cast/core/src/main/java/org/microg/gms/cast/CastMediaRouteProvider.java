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

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.IntentFilter;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class CastMediaRouteProvider extends MediaRouteProvider implements CastDeviceRegistry.Listener {
    private static final String TAG = CastMediaRouteProvider.class.getSimpleName();
    private static final String SERVICE_TYPE_GOOGLECAST = "_googlecast._tcp.";

    private final CastDeviceRegistry registry = CastDeviceRegistry.getInstance();
    private final SsdpDialDiscovery ssdpDialDiscovery = new SsdpDialDiscovery(registry);
    private final Set<String> customCategories = new LinkedHashSet<>();
    private final Map<String, Integer> routeVolumes = new ConcurrentHashMap<>();
    private final Map<String, Integer> routeConnectionStates = new ConcurrentHashMap<>();
    private final Handler mainHandler;

    private NsdManager nsdManager;
    private NsdManager.DiscoveryListener nsdDiscoveryListener;
    private WifiManager.MulticastLock multicastLock;

    private enum State {
        NOT_DISCOVERING,
        DISCOVERY_REQUESTED,
        DISCOVERING,
        DISCOVERY_STOP_REQUESTED,
    }

    private volatile State nsdState = State.NOT_DISCOVERING;

    private static final ArrayList<IntentFilter> BASE_CONTROL_FILTERS = new ArrayList<>();

    static {
        IntentFilter castCategoryFilter = new IntentFilter();
        castCategoryFilter.addCategory(CastMediaControlIntent.CATEGORY_CAST);
        BASE_CONTROL_FILTERS.add(castCategoryFilter);

        IntentFilter playFilter = new IntentFilter();
        playFilter.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
        playFilter.addAction(MediaControlIntent.ACTION_PLAY);
        playFilter.addDataScheme("http");
        playFilter.addDataScheme("https");
        String[] types = {
                "image/jpeg", "image/pjpeg", "image/jpg", "image/webp", "image/png", "image/gif", "image/bmp",
                "image/vnd.microsoft.icon", "image/x-icon", "image/x-xbitmap",
                "audio/wav", "audio/x-wav", "audio/mp3", "audio/x-mp3", "audio/x-m4a", "audio/mpeg", "audio/webm",
                "audio/ogg", "audio/x-matroska", "audio/aac", "audio/flac",
                "video/mp4", "video/x-m4v", "video/mp2t", "video/webm", "video/ogg", "video/x-matroska",
                "application/x-mpegurl", "application/vnd.apple.mpegurl", "application/dash+xml", "application/vnd.ms-sstr+xml",
        };
        for (String type : types) {
            try {
                playFilter.addDataType(type);
            } catch (IntentFilter.MalformedMimeTypeException ex) {
                Log.e(TAG, "Error adding filter type " + type);
            }
        }
        BASE_CONTROL_FILTERS.add(playFilter);

        String[] remoteActions = {
                MediaControlIntent.ACTION_PAUSE,
                MediaControlIntent.ACTION_RESUME,
                MediaControlIntent.ACTION_STOP,
                MediaControlIntent.ACTION_SEEK,
                MediaControlIntent.ACTION_GET_STATUS,
                MediaControlIntent.ACTION_START_SESSION,
                MediaControlIntent.ACTION_GET_SESSION_STATUS,
                MediaControlIntent.ACTION_END_SESSION
        };
        for (String action : remoteActions) {
            IntentFilter f = new IntentFilter();
            f.addCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK);
            f.addAction(action);
            BASE_CONTROL_FILTERS.add(f);
        }

        IntentFilter syncFilter = new IntentFilter();
        syncFilter.addCategory(CastMediaControlIntent.CATEGORY_CAST_REMOTE_PLAYBACK);
        syncFilter.addAction(CastMediaControlIntent.ACTION_SYNC_STATUS);
        BASE_CONTROL_FILTERS.add(syncFilter);
    }

    @SuppressLint("NewApi")
    public CastMediaRouteProvider(Context context) {
        super(context);
        this.mainHandler = new Handler(context.getMainLooper() != null ? context.getMainLooper() : Looper.getMainLooper());
        this.registry.addListener(this);

        Context appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.nsdManager = (NsdManager) appContext.getSystemService(Context.NSD_SERVICE);
        WifiManager wifiManager = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
        if (wifiManager != null) {
            this.multicastLock = wifiManager.createMulticastLock("microg_cast_discovery");
            this.multicastLock.setReferenceCounted(false);
        }

        this.nsdDiscoveryListener = new NsdManager.DiscoveryListener() {
            @Override
            public void onDiscoveryStarted(String regType) {
                nsdState = State.DISCOVERING;
            }

            @Override
            public void onServiceFound(NsdServiceInfo service) {
                if (nsdManager == null) return;
                try {
                    nsdManager.resolveService(service, new NsdManager.ResolveListener() {
                        @Override
                        public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
                            if (errorCode != NsdManager.FAILURE_ALREADY_ACTIVE) {
                                Log.d(TAG, "NSD resolve failed for " + serviceInfo + ": " + errorCode);
                            }
                        }

                        @Override
                        public void onServiceResolved(NsdServiceInfo serviceInfo) {
                            CastDevice parsed = CastMdnsParser.parse(
                                    serviceInfo.getServiceName(),
                                    serviceInfo.getHost(),
                                    serviceInfo.getPort(),
                                    serviceInfo.getAttributes()
                            );
                            if (parsed != null) {
                                registry.registerMdnsDevice(serviceInfo.getServiceName(), parsed);
                            }
                        }
                    });
                } catch (Exception e) {
                    Log.d(TAG, "Error resolving NSD service: " + e.getMessage());
                }
            }

            @Override
            public void onServiceLost(NsdServiceInfo serviceInfo) {
                if (serviceInfo != null) {
                    registry.removeMdnsService(serviceInfo.getServiceName());
                }
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
                nsdState = State.NOT_DISCOVERING;
            }

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                nsdState = State.NOT_DISCOVERING;
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
                nsdState = State.DISCOVERING;
            }
        };
    }

    @Override
    public void onDevicesChanged(List<CastDeviceRegistry.DiscoveredDevice> devices) {
        publishRoutesInMainThread();
    }

    @SuppressLint("NewApi")
    @Override
    public void onDiscoveryRequestChanged(MediaRouteDiscoveryRequest request) {
        boolean categoriesUpdated = false;
        if (request != null && request.isValid() && request.getSelector() != null) {
            synchronized (customCategories) {
                for (String category : request.getSelector().getControlCategories()) {
                    if (CastMediaControlIntent.isCategoryForCast(category) && customCategories.add(category)) {
                        categoriesUpdated = true;
                    }
                }
            }
        }

        if (request != null && request.isValid() && (request.isActiveScan() || !request.getSelector().isEmpty())) {
            acquireMulticastLock();
            ssdpDialDiscovery.start();
            if (nsdManager != null && nsdState == State.NOT_DISCOVERING) {
                try {
                    nsdManager.discoverServices(SERVICE_TYPE_GOOGLECAST, NsdManager.PROTOCOL_DNS_SD, nsdDiscoveryListener);
                    nsdState = State.DISCOVERY_REQUESTED;
                } catch (Exception e) {
                    Log.w(TAG, "Failed starting mDNS discovery: " + e.getMessage());
                    nsdState = State.NOT_DISCOVERING;
                }
            }
            if (categoriesUpdated) {
                publishRoutesInMainThread();
            }
        } else {
            ssdpDialDiscovery.stop();
            if (nsdManager != null && nsdState == State.DISCOVERING) {
                try {
                    nsdManager.stopServiceDiscovery(nsdDiscoveryListener);
                    nsdState = State.DISCOVERY_STOP_REQUESTED;
                } catch (Exception e) {
                    nsdState = State.NOT_DISCOVERING;
                }
            }
            releaseMulticastLock();
        }
    }

    @Override
    public RouteController onCreateRouteController(String routeId) {
        CastDeviceRegistry.DiscoveredDevice discovered = registry.getByDeviceId(routeId);
        if (discovered == null || discovered.castDevice == null) {
            return null;
        }
        return new CastMediaRouteController(this, routeId, discovered.castDevice);
    }

    public void updateRouteVolume(String routeId, int volumeStep) {
        if (routeId != null) {
            routeVolumes.put(routeId, volumeStep);
            publishRoutesInMainThread();
        }
    }

    public void updateRouteConnectionState(String routeId, int connectionState) {
        if (routeId != null) {
            routeConnectionStates.put(routeId, connectionState);
            publishRoutesInMainThread();
        }
    }

    private void acquireMulticastLock() {
        try {
            if (multicastLock != null && !multicastLock.isHeld()) {
                multicastLock.acquire();
            }
        } catch (SecurityException e) {
            Log.d(TAG, "MulticastLock acquire skipped: " + e.getMessage());
        }
    }

    private void releaseMulticastLock() {
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Exception ignored) {
        }
    }

    private void publishRoutesInMainThread() {
        if (Looper.myLooper() == mainHandler.getLooper()) {
            publishRoutes();
        } else {
            mainHandler.post(this::publishRoutes);
        }
    }

    private void publishRoutes() {
        MediaRouteProviderDescriptor.Builder builder = new MediaRouteProviderDescriptor.Builder();
        List<String> snapshotCategories;
        synchronized (customCategories) {
            snapshotCategories = new ArrayList<>(customCategories);
        }

        for (CastDeviceRegistry.DiscoveredDevice discovered : registry.getAllDevices()) {
            CastDevice castDevice = discovered.castDevice;
            if (castDevice == null) continue;

            ArrayList<IntentFilter> controlFilters = new ArrayList<>(BASE_CONTROL_FILTERS);
            for (String category : snapshotCategories) {
                IntentFilter filter = new IntentFilter();
                filter.addCategory(category);
                controlFilters.add(filter);
            }

            String routeId = castDevice.getDeviceId();
            Integer volObj = routeVolumes.get(routeId);
            int volume = volObj != null ? volObj : 15;
            Integer stateObj = routeConnectionStates.get(routeId);
            int connState = stateObj != null ? stateObj : MediaRouter.RouteInfo.CONNECTION_STATE_DISCONNECTED;

            Bundle extras = new Bundle();
            castDevice.putInBundle(extras);
            extras.putString("org.microg.gms.cast.PROTOCOL", discovered.protocol.name());

            int deviceType = castDevice.hasCapability(CastDevice.CAPABILITY_VIDEO_OUT)
                    ? MediaRouter.RouteInfo.DEVICE_TYPE_TV
                    : MediaRouter.RouteInfo.DEVICE_TYPE_SPEAKER;

            String description = castDevice.getStatusText();
            if (description == null || description.isEmpty()) {
                description = castDevice.getModelName();
            }

            MediaRouteDescriptor route = new MediaRouteDescriptor.Builder(
                    routeId,
                    castDevice.getFriendlyName())
                    .setDescription(description)
                    .addControlFilters(controlFilters)
                    .setDeviceType(deviceType)
                    .setPlaybackType(MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE)
                    .setVolumeHandling(MediaRouter.RouteInfo.PLAYBACK_VOLUME_VARIABLE)
                    .setVolumeMax(20)
                    .setVolume(volume)
                    .setEnabled(true)
                    .setExtras(extras)
                    .setConnectionState(connState)
                    .build();
            builder.addRoute(route);
        }
        setDescriptor(builder.build());
    }
}
