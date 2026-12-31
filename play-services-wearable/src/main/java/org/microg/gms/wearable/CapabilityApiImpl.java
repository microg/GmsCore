/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.IntentFilter;
import android.net.Uri;
import android.os.Looper;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.wearable.CapabilityApi;
import com.google.android.gms.wearable.CapabilityInfo;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.AddLocalCapabilityResponse;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.GetAllCapabilitiesResponse;
import com.google.android.gms.wearable.internal.GetCapabilityResponse;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;
import com.google.android.gms.wearable.internal.RemoveLocalCapabilityResponse;

import org.microg.gms.common.GmsConnector;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public class CapabilityApiImpl implements CapabilityApi {
    public static Object scopedKey(Object listener, String capability) {
        return Arrays.asList(listener, capability);
    }

    @Override
    public PendingResult<Status> addCapabilityListener(GoogleApiClient client, final CapabilityListener listener, final String capability) {
        if (capability == null) throw new IllegalArgumentException("capability must not be null");
        final Looper looper = client != null ? client.getLooper() : Looper.getMainLooper();
        final CapabilityListener filtered = info -> {
            if (capability.equals(info.getName())) {
                listener.onCapabilityChanged(info);
            }
        };
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateCapabilityStub(scopedKey(listener, capability), filtered, looper);
            IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createCapabilityFilter(capability)};
            wearClient.getServiceInterface().addListener(new BaseWearableCallbacks() {
                @Override
                public void onStatus(Status status) {
                    resultProvider.onResultAvailable(status);
                }
            }, new AddListenerRequest(stub, filters, null, capability));
        });
    }

    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, final CapabilityListener listener, final Uri uri, final int filterType) {
        if (uri == null) throw new IllegalArgumentException("uri must not be null");
        final Looper looper = client != null ? client.getLooper() : Looper.getMainLooper();
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateCapabilityStub(listener, listener, looper);
            IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createFilter(ACTION_CAPABILITY_CHANGED, uri, filterType)};
            wearClient.getServiceInterface().addListener(new BaseWearableCallbacks() {
                @Override
                public void onStatus(Status status) {
                    resultProvider.onResultAvailable(status);
                }
            }, new AddListenerRequest(stub, filters, null, null));
        });
    }

    @Override
    public PendingResult<AddLocalCapabilityResult> addLocalCapability(GoogleApiClient client, final String capability) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, AddLocalCapabilityResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().addLocalCapability(new BaseWearableCallbacks() {
                    @Override
                    public void onAddLocalCapabilityResponse(AddLocalCapabilityResponse response) {
                        resultProvider.onResultAvailable(() -> new Status(response.statusCode));
                    }
                }, capability));
    }

    @Override
    public PendingResult<GetAllCapabilitiesResult> getAllCapabilities(GoogleApiClient client, final int nodeFilter) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, GetAllCapabilitiesResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().getAllCapabilities(new BaseWearableCallbacks() {
                    @Override
                    public void onGetAllCapabilitiesResponse(GetAllCapabilitiesResponse response) {
                        Map<String, CapabilityInfo> map = toCapabilityMap(response.capabilities);
                        resultProvider.onResultAvailable(new GetAllCapabilitiesResultImpl(new Status(response.statusCode), map));
                    }
                }, nodeFilter));
    }

    @Override
    public PendingResult<GetCapabilityResult> getCapability(GoogleApiClient client, final String capability, final int nodeFilter) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, GetCapabilityResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().getConnectedCapability(new BaseWearableCallbacks() {
                    @Override
                    public void onGetCapabilityResponse(GetCapabilityResponse response) {
                        resultProvider.onResultAvailable(new GetCapabilityResultImpl(new Status(response.statusCode), response.capabilityInfo));
                    }
                }, capability, nodeFilter));
    }

    @Override
    public PendingResult<Status> removeCapabilityListener(GoogleApiClient client, final CapabilityListener listener, final String capability) {
        return removeByKey(client, scopedKey(listener, capability));
    }

    @Override
    public PendingResult<Status> removeListener(GoogleApiClient client, final CapabilityListener listener) {
        return removeByKey(client, listener);
    }

    private PendingResult<Status> removeByKey(GoogleApiClient client, final Object key) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            IWearableListener stub = WearableListenerPool.INSTANCE.removeStub(key);
            if (stub == null) {
                resultProvider.onResultAvailable(new Status(WearableStatusCodes.UNKNOWN_LISTENER));
                return;
            }
            wearClient.getServiceInterface().removeListener(new BaseWearableCallbacks() {
                @Override
                public void onStatus(Status status) {
                    resultProvider.onResultAvailable(status);
                }
            }, new RemoveListenerRequest(stub));
        });
    }

    @Override
    public PendingResult<RemoveLocalCapabilityResult> removeLocalCapability(GoogleApiClient client, final String capability) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, RemoveLocalCapabilityResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().removeLocalCapability(new BaseWearableCallbacks() {
                    @Override
                    public void onRemoveLocalCapabilityResponse(RemoveLocalCapabilityResponse response) {
                        resultProvider.onResultAvailable(() -> new Status(response.statusCode));
                    }
                }, capability));
    }

    public static Map<String, CapabilityInfo> toCapabilityMap(Iterable<CapabilityInfoParcelable> list) {
        Map<String, CapabilityInfo> map = new HashMap<String, CapabilityInfo>();
        if (list != null) {
            for (CapabilityInfoParcelable item : list) {
                if (item != null && item.getName() != null) {
                    map.put(item.getName(), item);
                }
            }
        }
        return map;
    }

    public static class GetAllCapabilitiesResultImpl implements GetAllCapabilitiesResult {
        private final Status status;
        private final Map<String, CapabilityInfo> capabilities;

        public GetAllCapabilitiesResultImpl(Status status, Map<String, CapabilityInfo> capabilities) {
            this.status = status;
            this.capabilities = capabilities;
        }

        @Override
        public Map<String, CapabilityInfo> getAllCapabilities() {
            return capabilities;
        }

        @Override
        public Status getStatus() {
            return status;
        }
    }

    public static class GetCapabilityResultImpl implements GetCapabilityResult {
        private final Status status;
        private final CapabilityInfo capability;

        public GetCapabilityResultImpl(Status status, CapabilityInfo capability) {
            this.status = status;
            this.capability = capability;
        }

        @Override
        public CapabilityInfo getCapability() {
            return capability;
        }

        @Override
        public Status getStatus() {
            return status;
        }
    }
}
