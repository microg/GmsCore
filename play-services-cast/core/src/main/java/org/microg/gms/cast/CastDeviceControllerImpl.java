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
import android.os.Bundle;
import android.os.Parcelable;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.ApplicationStatus;
import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastDeviceStatus;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.JoinOptions;
import com.google.android.gms.cast.LaunchOptions;
import com.google.android.gms.cast.internal.ICastDeviceController;
import com.google.android.gms.cast.internal.ICastDeviceControllerListener;
import com.google.android.gms.common.internal.BinderWrapper;

public class CastDeviceControllerImpl extends ICastDeviceController.Stub implements CastReceiverBackend.Callback {
    private static final String TAG = "GmsCastDeviceController";

    private final Context context;
    private final String packageName;
    private final CastDevice castDevice;
    private final boolean notificationEnabled;
    private final long castFlags;
    private final boolean connectionlessClient;
    private final CastReceiverBackend backend;

    private volatile ICastDeviceControllerListener listener;
    private volatile boolean connectRequested;

    public CastDeviceControllerImpl(Context context, String packageName, Bundle extras) {
        this(context, packageName, extras, null);
    }

    public CastDeviceControllerImpl(
            Context context,
            String packageName,
            Bundle extras,
            CastReceiverBackend customBackend) {
        this.context = context;
        this.packageName = packageName != null ? packageName : (context != null ? context.getPackageName() : "com.google.android.gms");

        Bundle safeExtras = extras != null ? new Bundle(extras) : new Bundle();
        safeExtras.setClassLoader(CastDeviceControllerImpl.class.getClassLoader());

        this.castDevice = CastDevice.getFromBundle(safeExtras);
        this.notificationEnabled = safeExtras.getBoolean("com.google.android.gms.cast.EXTRA_CAST_FRAMEWORK_NOTIFICATION_ENABLED", false);
        this.castFlags = safeExtras.getLong("com.google.android.gms.cast.EXTRA_CAST_FLAGS", 0L);
        this.connectionlessClient = safeExtras.containsKey("connectionless_client_record_id");

        Parcelable rawListener = safeExtras.getParcelable("listener");
        if (rawListener instanceof BinderWrapper) {
            BinderWrapper wrapper = (BinderWrapper) rawListener;
            if (wrapper.binder != null) {
                this.listener = ICastDeviceControllerListener.Stub.asInterface(wrapper.binder);
            }
        }

        if (customBackend != null) {
            this.backend = customBackend;
        } else {
            this.backend = createBackendForDevice(this.castDevice, this.packageName);
        }

        // Classic Cast.API clients pass listener in GetServiceRequest extras and expect immediate connection;
        // connectionless Cast.API_CXLESS clients call registerListener() followed by connect().
        if (!this.connectionlessClient && this.listener != null && this.backend != null) {
            this.connectRequested = true;
            this.backend.connect();
        }
    }

    private CastReceiverBackend createBackendForDevice(CastDevice device, String senderPkg) {
        if (device == null) {
            return null;
        }
        CastDeviceRegistry.DiscoveredDevice discovered = CastDeviceRegistry.getInstance().resolveForCastDevice(device);
        if (discovered != null && discovered.protocol != CastDeviceRegistry.Protocol.CAST_V2) {
            return new RokuDialReceiverBackend(discovered, senderPkg, this);
        }
        String id = device.getDeviceId();
        if (id != null && id.startsWith("roku-")) {
            int port = device.getServicePort() > 0 ? device.getServicePort() : 8060;
            String baseUrl = "http://" + device.getAddress() + ":" + port;
            CastDeviceRegistry.DiscoveredDevice synthetic = new CastDeviceRegistry.DiscoveredDevice(
                    id, CastDeviceRegistry.Protocol.ROKU_ECP, device, baseUrl, null, baseUrl + "/query/device-info");
            return new RokuDialReceiverBackend(synthetic, senderPkg, this);
        }
        if (id != null && id.startsWith("dial-")) {
            int port = device.getServicePort() > 0 ? device.getServicePort() : 8008;
            String appUrl = "http://" + device.getAddress() + ":" + port + "/ws/apps";
            CastDeviceRegistry.DiscoveredDevice synthetic = new CastDeviceRegistry.DiscoveredDevice(
                    id, CastDeviceRegistry.Protocol.DIAL, device, null, appUrl, null);
            return new RokuDialReceiverBackend(synthetic, senderPkg, this);
        }
        return new CastV2ReceiverBackend(device, senderPkg, this);
    }

    @Override
    public void connect() {
        connectRequested = true;
        if (backend == null) {
            onConnected(CastStatusCodes.INTERNAL_ERROR);
            return;
        }
        backend.connect();
    }

    @Override
    public void disconnect() {
        connectRequested = false;
        if (backend != null) {
            backend.disconnect();
        }
    }

    @Override
    public void registerListener(ICastDeviceControllerListener newListener) {
        this.listener = newListener;
    }

    @Override
    public void unregisterListener() {
        this.listener = null;
    }

    @Override
    public void leaveApplication() {
        if (backend != null) {
            backend.leaveApplication();
        }
    }

    @Override
    public void stopApplication(String sessionId) {
        if (backend != null) {
            backend.stopApplication(sessionId);
        }
    }

    @Override
    public void requestStatus() {
        if (backend != null) {
            backend.requestStatus();
        }
    }

    @Override
    public void setVolume(double volume, double expectedVolume, boolean expectedMute) {
        if (backend != null) {
            backend.setVolume(volume);
        }
    }

    @Override
    public void setMute(boolean mute, double expectedVolume, boolean expectedMute) {
        if (backend != null) {
            backend.setMute(mute);
        }
    }

    @Override
    public void sendMessage(String namespace, String message, long requestId) {
        if (backend == null) {
            onSendMessageFailure(namespace, requestId, CastStatusCodes.NOT_ALLOWED);
            return;
        }
        backend.sendMessage(namespace, message, requestId);
    }

    @Override
    public void registerNamespace(String namespace) {
        if (backend != null) {
            backend.registerNamespace(namespace);
        }
    }

    @Override
    public void unregisterNamespace(String namespace) {
        if (backend != null) {
            backend.unregisterNamespace(namespace);
        }
    }

    @Override
    public void launchApplication(String applicationId, LaunchOptions launchOptions) {
        if (backend == null) {
            onApplicationConnectionFailure(CastStatusCodes.INTERNAL_ERROR);
            return;
        }
        backend.launchApplication(applicationId, launchOptions != null ? launchOptions : new LaunchOptions());
    }

    @Override
    public void joinApplication(String applicationId, String sessionId, JoinOptions joinOptions) {
        if (backend == null) {
            onApplicationConnectionFailure(CastStatusCodes.INTERNAL_ERROR);
            return;
        }
        backend.joinApplication(applicationId, sessionId, joinOptions != null ? joinOptions : new JoinOptions());
    }

    @Override
    public void onConnected(int statusCode) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onConnectedWithResult(statusCode);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onConnectedWithResult", e);
            }
        }
    }

    @Override
    public void onDisconnected(int statusCode) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onDisconnected(statusCode);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onDisconnected", e);
            }
        }
    }

    @Override
    public void onApplicationConnectionSuccess(ApplicationMetadata metadata, String applicationStatus, String sessionId, boolean wasLaunched) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onApplicationConnectionSuccess(metadata, applicationStatus, sessionId, wasLaunched);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onApplicationConnectionSuccess", e);
            }
        }
    }

    @Override
    public void onApplicationConnectionFailure(int statusCode) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onApplicationConnectionFailure(statusCode);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onApplicationConnectionFailure", e);
            }
        }
    }

    @Override
    public void onApplicationDisconnected(int statusCode) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onApplicationDisconnected(statusCode);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onApplicationDisconnected", e);
            }
        }
    }

    @Override
    public void onApplicationStatusChanged(ApplicationStatus status) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onApplicationStatusChanged(status);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onApplicationStatusChanged", e);
            }
        }
    }

    @Override
    public void onDeviceStatusChanged(CastDeviceStatus status) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onDeviceStatusChanged(status);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onDeviceStatusChanged", e);
            }
        }
    }

    @Override
    public void onTextMessageReceived(String namespace, String message) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onTextMessageReceived(namespace, message);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onTextMessageReceived", e);
            }
        }
    }

    @Override
    public void onBinaryMessageReceived(String namespace, byte[] payload) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onBinaryMessageReceived(namespace, payload);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onBinaryMessageReceived", e);
            }
        }
    }

    @Override
    public void onSendMessageSuccess(String namespace, long requestId) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onSendMessageSuccess(namespace, requestId);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onSendMessageSuccess", e);
            }
        }
    }

    @Override
    public void onSendMessageFailure(String namespace, long requestId, int statusCode) {
        ICastDeviceControllerListener target = this.listener;
        if (target != null) {
            try {
                target.onSendMessageFailure(namespace, requestId, statusCode);
            } catch (RemoteException e) {
                Log.w(TAG, "Error delivering onSendMessageFailure", e);
            }
        }
    }
}
