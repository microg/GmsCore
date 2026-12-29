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

package org.microg.gms.wearable;

import android.content.IntentFilter;
import android.net.Uri;
import android.os.PatternMatcher;
import android.os.RemoteException;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.wearable.CapabilityApi;
import com.google.android.gms.wearable.CapabilityInfo;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.internal.AddLocalCapabilityResponse;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.GetCapabilityResponse;
import com.google.android.gms.wearable.internal.GetAllCapabilitiesResponse;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;
import com.google.android.gms.wearable.internal.RemoveLocalCapabilityResponse;

import org.microg.gms.common.GmsConnector;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

public class CapabilityApiImpl implements CapabilityApi {
    /**
     * Maps a registered {@link CapabilityListener} to the {@link IWearableListener} bridge that
     * was handed to the service, so {@link #removeListener} can unregister the same bridge.
     */
    private static final Map<Object, IWearableListener> LISTENER_BRIDGES =
            Collections.synchronizedMap(new WeakHashMap<Object, IWearableListener>());

    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, final CapabilityListener listener, Uri uri, int filterType) {
        BaseWearableListener bridge = new BaseWearableListener() {
            @Override
            public void onConnectedCapabilityChanged(CapabilityInfoParcelable capabilityInfo) {
                listener.onCapabilityChanged(capabilityInfo);
            }
        };
        LISTENER_BRIDGES.put(listener, bridge);
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, Status>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<Status> resultProvider) throws RemoteException {
                client.getServiceInterface().addListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) throws RemoteException {
                        resultProvider.onResultAvailable(status);
                    }
                }, new AddListenerRequest(bridge, new IntentFilter[] { buildCapabilityFilter(uri, filterType) }, null));
            }
        });
    }

    @Override
    public PendingResult<Status> addCapabilityListener(GoogleApiClient client, CapabilityListener listener, String capability) {
        return addListener(client, listener, Uri.parse("wear://*/" + capability), FILTER_LITERAL);
    }

    @Override
    public PendingResult<AddLocalCapabilityResult> addLocalCapability(GoogleApiClient client, final String capability) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, AddLocalCapabilityResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<AddLocalCapabilityResult> resultProvider) throws RemoteException {
                client.getServiceInterface().addLocalCapability(new BaseWearableCallbacks() {
                    @Override
                    public void onAddLocalCapabilityResponse(AddLocalCapabilityResponse response) throws RemoteException {
                        resultProvider.onResultAvailable(new AddLocalCapabilityResultImpl(response.getStatus()));
                    }
                }, capability);
            }
        });
    }

    @Override
    public PendingResult<GetAllCapabilitiesResult> getAllCapabilities(GoogleApiClient client, final int nodeFilter) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, GetAllCapabilitiesResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<GetAllCapabilitiesResult> resultProvider) throws RemoteException {
                client.getServiceInterface().getAllCapabilities(new BaseWearableCallbacks() {
                    @Override
                    public void onGetAllCapabilitiesResponse(GetAllCapabilitiesResponse response) throws RemoteException {
                        resultProvider.onResultAvailable(new GetAllCapabilitiesResultImpl(response));
                    }
                }, nodeFilter);
            }
        });
    }

    @Override
    public PendingResult<GetCapabilityResult> getCapability(GoogleApiClient client, final String capability, final int nodeFilter) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, GetCapabilityResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<GetCapabilityResult> resultProvider) throws RemoteException {
                client.getServiceInterface().getConnectedCapability(new BaseWearableCallbacks() {
                    @Override
                    public void onGetCapabilityResponse(GetCapabilityResponse response) throws RemoteException {
                        resultProvider.onResultAvailable(new GetCapabilityResultImpl(response));
                    }
                }, capability, nodeFilter);
            }
        });
    }

    @Override
    public PendingResult<Status> removeCapabilityListener(GoogleApiClient client, CapabilityListener listener, String capability) {
        // The service keys registered listeners by binder, so the per-capability filter that
        // accompanied this listener's registration is removed along with the listener itself.
        return removeListener(client, listener);
    }

    @Override
    public PendingResult<Status> removeListener(GoogleApiClient client, CapabilityListener listener) {
        IWearableListener bridge = LISTENER_BRIDGES.remove(listener);
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, Status>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<Status> resultProvider) throws RemoteException {
                client.getServiceInterface().removeListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) throws RemoteException {
                        resultProvider.onResultAvailable(status);
                    }
                }, new RemoveListenerRequest(bridge != null ? bridge : new BaseWearableListener() {
                }));
            }
        });
    }

    @Override
    public PendingResult<RemoveLocalCapabilityResult> removeLocalCapability(GoogleApiClient client, final String capability) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, RemoveLocalCapabilityResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<RemoveLocalCapabilityResult> resultProvider) throws RemoteException {
                client.getServiceInterface().removeLocalCapability(new BaseWearableCallbacks() {
                    @Override
                    public void onRemoveLocalCapabilityResponse(RemoveLocalCapabilityResponse response) throws RemoteException {
                        resultProvider.onResultAvailable(new RemoveLocalCapabilityResultImpl(response.getStatus()));
                    }
                }, capability);
            }
        });
    }

    private static IntentFilter buildCapabilityFilter(Uri uri, int filterType) {
        IntentFilter filter = new IntentFilter(ACTION_CAPABILITY_CHANGED);
        String host = uri != null ? uri.getHost() : null;
        String path = uri != null ? uri.getPath() : null;
        if (host == null && (path == null || "/".equals(path))) {
            return filter;
        }
        filter.addDataScheme("wear");
        if (host != null) {
            filter.addDataAuthority(host, null);
        }
        if (path != null && !"/".equals(path)) {
            filter.addDataPath(path, filterType == FILTER_PREFIX ? PatternMatcher.PATTERN_PREFIX : PatternMatcher.PATTERN_LITERAL);
        }
        return filter;
    }

    public static class AddLocalCapabilityResultImpl implements AddLocalCapabilityResult {
        private final int statusCode;

        public AddLocalCapabilityResultImpl(int statusCode) {
            this.statusCode = statusCode;
        }

        @Override
        public Status getStatus() {
            return new Status(statusCode);
        }
    }

    public static class GetAllCapabilitiesResultImpl implements GetAllCapabilitiesResult {
        private final GetAllCapabilitiesResponse response;

        public GetAllCapabilitiesResultImpl(GetAllCapabilitiesResponse response) {
            this.response = response;
        }

        @Override
        public Map<String, CapabilityInfo> getAllCapabilities() {
            Map<String, CapabilityInfo> result = new LinkedHashMap<>();
            if (response.capabilities != null) {
                for (CapabilityInfoParcelable capabilityInfo : response.capabilities) {
                    result.put(capabilityInfo.getName(), capabilityInfo);
                }
            }
            return result;
        }

        @Override
        public Status getStatus() {
            return new Status(response.statusCode);
        }
    }

    public static class GetCapabilityResultImpl implements GetCapabilityResult {
        private final GetCapabilityResponse response;

        public GetCapabilityResultImpl(GetCapabilityResponse response) {
            this.response = response;
        }

        @Override
        public CapabilityInfo getCapability() {
            return response.getCapabilityInfo();
        }

        @Override
        public Status getStatus() {
            return new Status(response.getStatus());
        }
    }

    public static class RemoveLocalCapabilityResultImpl implements RemoveLocalCapabilityResult {
        private final int statusCode;

        public RemoveLocalCapabilityResultImpl(int statusCode) {
            this.statusCode = statusCode;
        }

        @Override
        public Status getStatus() {
            return new Status(statusCode);
        }
    }
}