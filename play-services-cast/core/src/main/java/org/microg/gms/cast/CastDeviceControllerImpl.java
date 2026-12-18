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
import com.google.android.gms.common.images.WebImage;
import com.google.android.gms.common.internal.BinderWrapper;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

import su.litvak.chromecast.api.v2.Application;
import su.litvak.chromecast.api.v2.ChromeCast;
import su.litvak.chromecast.api.v2.ChromeCastConnectionEvent;
import su.litvak.chromecast.api.v2.ChromeCastConnectionEventListener;
import su.litvak.chromecast.api.v2.ChromeCastRawMessage;
import su.litvak.chromecast.api.v2.ChromeCastRawMessageListener;
import su.litvak.chromecast.api.v2.ChromeCastSpontaneousEvent;
import su.litvak.chromecast.api.v2.ChromeCastSpontaneousEventListener;
import su.litvak.chromecast.api.v2.Namespace;

public class CastDeviceControllerImpl extends ICastDeviceController.Stub implements
        ChromeCastConnectionEventListener,
        ChromeCastSpontaneousEventListener,
        ChromeCastRawMessageListener {
    private static final String TAG = "GmsCastDeviceController";
    static final int DEFAULT_CAST_PORT = 8009;

    private final Context context;
    private final String packageName;
    private final CastDevice castDevice;
    final boolean notificationEnabled;
    final long castFlags;
    private final ChromeCast chromecast;
    private final ExecutorService executor;
    private final Set<String> registeredNamespaces = Collections.synchronizedSet(new HashSet<String>());

    private volatile ICastDeviceControllerListener listener;
    private volatile String sessionId;
    private volatile String runningAppId;
    private volatile boolean connected;
    private volatile boolean disconnected;

    public CastDeviceControllerImpl(Context context, String packageName, Bundle extras) {
        this.context = context;
        this.packageName = packageName;
        this.executor = createExecutor();

        CastDevice device = null;
        boolean notifEnabled = false;
        long flags = 0L;
        ICastDeviceControllerListener initialListener = null;

        if (extras != null) {
            extras.setClassLoader(BinderWrapper.class.getClassLoader());
            device = CastDevice.getFromBundle(extras);
            notifEnabled = extras.getBoolean("com.google.android.gms.cast.EXTRA_CAST_FRAMEWORK_NOTIFICATION_ENABLED", false);
            flags = extras.getLong("com.google.android.gms.cast.EXTRA_CAST_FLAGS", 0L);
            Object rawListener = extras.get("listener");
            if (rawListener instanceof BinderWrapper) {
                BinderWrapper listenerWrapper = (BinderWrapper) rawListener;
                if (listenerWrapper.binder != null) {
                    initialListener = ICastDeviceControllerListener.Stub.asInterface(listenerWrapper.binder);
                }
            }
        }

        this.castDevice = device;
        this.notificationEnabled = notifEnabled;
        this.castFlags = flags;
        this.listener = initialListener;

        if (device != null && device.getAddress() != null && !device.getAddress().isEmpty()) {
            int port = device.getServicePort() > 0 ? device.getServicePort() : DEFAULT_CAST_PORT;
            this.chromecast = new ChromeCast(device.getAddress(), port);
            this.chromecast.registerListener(this);
            this.chromecast.registerRawMessageListener(this);
            this.chromecast.registerConnectionListener(this);
        } else {
            this.chromecast = null;
            Log.w(TAG, "CastDeviceControllerImpl created without a valid CastDevice address");
        }
    }

    CastDeviceControllerImpl(Context context, String packageName, CastDevice castDevice,
                             ChromeCast chromecast, ICastDeviceControllerListener listener,
                             ExecutorService executor) {
        this.context = context;
        this.packageName = packageName;
        this.castDevice = castDevice;
        this.notificationEnabled = false;
        this.castFlags = 0L;
        this.chromecast = chromecast;
        this.listener = listener;
        this.executor = executor != null ? executor : createExecutor();
        if (this.chromecast != null) {
            this.chromecast.registerListener(this);
            this.chromecast.registerRawMessageListener(this);
            this.chromecast.registerConnectionListener(this);
        }
    }

    private static ExecutorService createExecutor() {
        return Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "GmsCastController");
                thread.setDaemon(true);
                return thread;
            }
        });
    }

    private void submitTask(final Runnable task) {
        if (executor.isShutdown()) {
            return;
        }
        try {
            executor.execute(task);
        } catch (RuntimeException ex) {
            Log.w(TAG, "Failed to submit Cast task", ex);
        }
    }

    private boolean ensureConnected() {
        if (chromecast == null) {
            return false;
        }
        if (chromecast.isConnected()) {
            connected = true;
            return true;
        }
        try {
            chromecast.connect();
            connected = true;
            disconnected = false;
            return true;
        } catch (IOException | GeneralSecurityException e) {
            Log.w(TAG, "Failed to connect to Cast device", e);
            connected = false;
            return false;
        }
    }

    static double clampVolume(double volume) {
        if (Double.isNaN(volume)) {
            return 0.0;
        }
        if (volume < 0.0) {
            return 0.0;
        }
        if (volume > 1.0) {
            return 1.0;
        }
        return volume;
    }

    protected ApplicationMetadata createMetadataFromApplication(Application app) {
        if (app == null) {
            return null;
        }
        ApplicationMetadata metadata = new ApplicationMetadata();
        metadata.applicationId = app.id;
        metadata.name = app.name;
        metadata.images = new ArrayList<WebImage>();
        metadata.namespaces = new ArrayList<String>();
        if (app.namespaces != null) {
            for (Namespace namespace : app.namespaces) {
                if (namespace != null && namespace.name != null) {
                    metadata.namespaces.add(namespace.name);
                }
            }
        }
        if (this.packageName != null) {
            metadata.senderAppIdentifier = this.packageName;
        } else if (this.context != null) {
            metadata.senderAppIdentifier = this.context.getPackageName();
        }
        return metadata;
    }

    CastDeviceStatus createDeviceStatus(su.litvak.chromecast.api.v2.Status status) {
        if (status == null) {
            return null;
        }
        Application app = status.getRunningApp();
        ApplicationMetadata metadata = createMetadataFromApplication(app);
        double volume = 0.0;
        boolean muted = false;
        double stepInterval = Double.NaN;
        if (status.volume != null) {
            if (status.volume.level != null) {
                volume = status.volume.level.doubleValue();
            }
            muted = status.volume.muted;
            if (status.volume.stepInterval != null) {
                stepInterval = status.volume.stepInterval.doubleValue();
            }
        }
        int activeInputState = status.activeInput ? 1 : 0;
        int standbyState = status.standBy ? 1 : 0;
        return new CastDeviceStatus(volume, muted, activeInputState, metadata, standbyState, stepInterval);
    }

    static Application findMatchingApplication(su.litvak.chromecast.api.v2.Status status, String applicationId, String targetSessionId) {
        if (status == null) {
            return null;
        }
        List<Application> apps = status.applications;
        if (apps != null && !apps.isEmpty()) {
            for (Application app : apps) {
                if (app == null) {
                    continue;
                }
                boolean sessionMatches = targetSessionId == null || targetSessionId.isEmpty()
                        || targetSessionId.equals(app.sessionId);
                boolean appMatches = applicationId == null || applicationId.isEmpty()
                        || applicationId.equals(app.id);
                if (sessionMatches && appMatches) {
                    if ((applicationId == null || applicationId.isEmpty())
                            && (targetSessionId == null || targetSessionId.isEmpty())
                            && app.isIdleScreen) {
                        continue;
                    }
                    return app;
                }
            }
        }
        Application running = status.getRunningApp();
        if (running == null) {
            return null;
        }
        boolean sessionMatches = targetSessionId == null || targetSessionId.isEmpty()
                || targetSessionId.equals(running.sessionId);
        boolean appMatches = applicationId == null || applicationId.isEmpty()
                || applicationId.equals(running.id);
        if (sessionMatches && appMatches) {
            if ((applicationId == null || applicationId.isEmpty())
                    && (targetSessionId == null || targetSessionId.isEmpty())
                    && running.isIdleScreen) {
                return null;
            }
            return running;
        }
        return null;
    }

    private void dispatchStatus(su.litvak.chromecast.api.v2.Status status) {
        if (status == null) {
            return;
        }
        Application app = status.getRunningApp();
        if (app != null) {
            notifyApplicationStatusChanged(new ApplicationStatus(app.statusText));
        }
        CastDeviceStatus deviceStatus = createDeviceStatus(status);
        if (deviceStatus != null) {
            notifyDeviceStatusChanged(deviceStatus);
        }
    }

    @Override
    public void connectionEventReceived(ChromeCastConnectionEvent event) {
        if (event == null) {
            return;
        }
        if (!event.isConnected()) {
            connected = false;
            notifyDisconnected(disconnected ? CastStatusCodes.SUCCESS : CastStatusCodes.NETWORK_ERROR);
        }
    }

    @Override
    public void spontaneousEventReceived(ChromeCastSpontaneousEvent event) {
        if (event == null || event.getType() == null) {
            return;
        }
        switch (event.getType()) {
            case MEDIA_STATUS:
                break;
            case STATUS:
                Object data = event.getData();
                if (data instanceof su.litvak.chromecast.api.v2.Status) {
                    dispatchStatus((su.litvak.chromecast.api.v2.Status) data);
                }
                break;
            case APPEVENT:
                break;
            case CLOSE:
                this.sessionId = null;
                this.runningAppId = null;
                notifyApplicationDisconnected(CastStatusCodes.SUCCESS);
                break;
            default:
                break;
        }
    }

    @Override
    public void rawMessageReceived(ChromeCastRawMessage message, Long requestId) {
        if (message == null || message.getPayloadType() == null) {
            return;
        }
        String namespace = message.getNamespace();
        switch (message.getPayloadType()) {
            case STRING:
                notifyTextMessageReceived(namespace, message.getPayloadUtf8());
                break;
            case BINARY:
                notifyBinaryMessageReceived(namespace, message.getPayloadBinary());
                break;
            default:
                break;
        }
    }

    @Override
    public void registerListener(ICastDeviceControllerListener listener) {
        this.listener = listener;
    }

    @Override
    public void unregisterListener() {
        this.listener = null;
    }

    @Override
    public void connect() {
        submitTask(new Runnable() {
            @Override
            public void run() {
                if (chromecast == null) {
                    notifyConnectedWithResult(CastStatusCodes.INVALID_REQUEST);
                    return;
                }
                if (!ensureConnected()) {
                    notifyConnectedWithResult(CastStatusCodes.NETWORK_ERROR);
                    return;
                }
                notifyConnectedWithResult(CastStatusCodes.SUCCESS);
                try {
                    dispatchStatus(chromecast.getStatus());
                } catch (IOException e) {
                    Log.d(TAG, "Unable to fetch initial Cast device status: " + e.getMessage());
                }
            }
        });
    }

    @Override
    public void disconnect() {
        disconnected = true;
        connected = false;
        sessionId = null;
        runningAppId = null;
        registeredNamespaces.clear();

        submitTask(new Runnable() {
            @Override
            public void run() {
                if (chromecast != null) {
                    chromecast.unregisterListener(CastDeviceControllerImpl.this);
                    chromecast.unregisterRawMessageListener(CastDeviceControllerImpl.this);
                    chromecast.unregisterConnectionListener(CastDeviceControllerImpl.this);
                    try {
                        if (chromecast.isConnected()) {
                            chromecast.disconnect();
                        }
                    } catch (IOException e) {
                        Log.w(TAG, "Error disconnecting chromecast: " + e.getMessage());
                    }
                }
                notifyDisconnected(CastStatusCodes.SUCCESS);
                executor.shutdown();
            }
        });
    }

    @Override
    public void leaveApplication() {
        submitTask(new Runnable() {
            @Override
            public void run() {
                sessionId = null;
                runningAppId = null;
                notifyApplicationDisconnected(CastStatusCodes.SUCCESS);
            }
        });
    }

    @Override
    public void stopApplication(final String targetSessionId) {
        submitTask(new Runnable() {
            @Override
            public void run() {
                if (!ensureConnected()) {
                    notifyStopApplicationFailed(CastStatusCodes.NETWORK_ERROR);
                    return;
                }
                try {
                    String effectiveSessionId = (targetSessionId != null && !targetSessionId.isEmpty())
                            ? targetSessionId : sessionId;
                    if (effectiveSessionId == null || effectiveSessionId.isEmpty()) {
                        Application runningApp = chromecast.getRunningApp();
                        if (runningApp != null) {
                            effectiveSessionId = runningApp.sessionId;
                        }
                    }
                    if (effectiveSessionId != null && !effectiveSessionId.isEmpty()) {
                        chromecast.stopSession(effectiveSessionId);
                    }
                    sessionId = null;
                    runningAppId = null;
                    notifyApplicationDisconnected(CastStatusCodes.SUCCESS);
                } catch (IOException e) {
                    Log.w(TAG, "Error stopping cast application: " + e.getMessage());
                    notifyStopApplicationFailed(CastStatusCodes.NETWORK_ERROR);
                }
            }
        });
    }

    @Override
    public void requestStatus() {
        submitTask(new Runnable() {
            @Override
            public void run() {
                if (!ensureConnected()) {
                    return;
                }
                try {
                    dispatchStatus(chromecast.getStatus());
                } catch (IOException e) {
                    Log.w(TAG, "Error requesting cast status: " + e.getMessage());
                }
            }
        });
    }

    @Override
    public void setVolume(final double volume, final double expectedVolume, final boolean expectedMute) {
        submitTask(new Runnable() {
            @Override
            public void run() {
                if (!ensureConnected()) {
                    return;
                }
                try {
                    chromecast.setVolume((float) clampVolume(volume));
                    dispatchStatus(chromecast.getStatus());
                } catch (IOException e) {
                    Log.w(TAG, "Error setting cast volume: " + e.getMessage());
                }
            }
        });
    }

    @Override
    public void setMute(final boolean mute, final double expectedVolume, final boolean expectedMute) {
        submitTask(new Runnable() {
            @Override
            public void run() {
                if (!ensureConnected()) {
                    return;
                }
                try {
                    chromecast.setMuted(mute);
                    dispatchStatus(chromecast.getStatus());
                } catch (IOException e) {
                    Log.w(TAG, "Error setting cast mute state: " + e.getMessage());
                }
            }
        });
    }

    @Override
    public void sendMessage(final String namespace, final String message, final long requestId) {
        submitTask(new Runnable() {
            @Override
            public void run() {
                if (namespace == null || namespace.isEmpty() || message == null) {
                    notifySendMessageFailure(namespace != null ? namespace : "", requestId, CastStatusCodes.INVALID_REQUEST);
                    return;
                }
                if (!ensureConnected()) {
                    notifySendMessageFailure(namespace, requestId, CastStatusCodes.NETWORK_ERROR);
                    return;
                }
                try {
                    chromecast.sendRawRequest(namespace, message, requestId);
                    notifySendMessageSuccess(namespace, requestId);
                } catch (IOException e) {
                    Log.w(TAG, "Error sending cast message: " + e.getMessage());
                    notifySendMessageFailure(namespace, requestId, CastStatusCodes.NETWORK_ERROR);
                }
            }
        });
    }

    @Override
    public void registerNamespace(String namespace) {
        if (namespace != null && !namespace.isEmpty()) {
            registeredNamespaces.add(namespace);
        }
    }

    @Override
    public void unregisterNamespace(String namespace) {
        if (namespace != null) {
            registeredNamespaces.remove(namespace);
        }
    }

    Set<String> getRegisteredNamespaces() {
        return Collections.unmodifiableSet(new HashSet<String>(registeredNamespaces));
    }

    String getCurrentSessionId() {
        return sessionId;
    }

    @Override
    public void launchApplication(final String applicationId, final LaunchOptions launchOptions) {
        submitTask(new Runnable() {
            @Override
            public void run() {
                if (applicationId == null || applicationId.isEmpty()) {
                    notifyApplicationConnectionFailure(CastStatusCodes.INVALID_REQUEST);
                    return;
                }
                if (!ensureConnected()) {
                    notifyApplicationConnectionFailure(CastStatusCodes.NETWORK_ERROR);
                    return;
                }
                try {
                    boolean relaunch = launchOptions != null && launchOptions.getRelaunchIfRunning();
                    Application app = null;
                    boolean wasLaunched = true;

                    if (!relaunch) {
                        Application runningApp = chromecast.getRunningApp();
                        if (runningApp != null && applicationId.equals(runningApp.id)) {
                            app = runningApp;
                            wasLaunched = false;
                        }
                    }

                    if (app == null) {
                        app = chromecast.launchApp(applicationId);
                        wasLaunched = true;
                    }

                    if (app == null) {
                        notifyApplicationConnectionFailure(CastStatusCodes.APPLICATION_NOT_FOUND);
                        return;
                    }

                    sessionId = app.sessionId;
                    runningAppId = app.id;
                    ApplicationMetadata metadata = createMetadataFromApplication(app);
                    notifyApplicationConnectionSuccess(metadata, app.statusText, app.sessionId, wasLaunched);
                    try {
                        dispatchStatus(chromecast.getStatus());
                    } catch (IOException ignored) {
                    }
                } catch (IOException e) {
                    Log.w(TAG, "Error launching cast application: " + e.getMessage());
                    notifyApplicationConnectionFailure(CastStatusCodes.NETWORK_ERROR);
                }
            }
        });
    }

    @Override
    public void joinApplication(final String applicationId, final String targetSessionId, final JoinOptions joinOptions) {
        submitTask(new Runnable() {
            @Override
            public void run() {
                if (!ensureConnected()) {
                    notifyApplicationConnectionFailure(CastStatusCodes.NETWORK_ERROR);
                    return;
                }
                try {
                    su.litvak.chromecast.api.v2.Status status = chromecast.getStatus();
                    Application matched = findMatchingApplication(status, applicationId, targetSessionId);
                    if (matched == null) {
                        notifyApplicationConnectionFailure(CastStatusCodes.APPLICATION_NOT_RUNNING);
                        return;
                    }
                    sessionId = matched.sessionId;
                    runningAppId = matched.id;
                    ApplicationMetadata metadata = createMetadataFromApplication(matched);
                    notifyApplicationConnectionSuccess(metadata, matched.statusText, matched.sessionId, false);
                    dispatchStatus(status);
                } catch (IOException e) {
                    Log.w(TAG, "Error joining cast application: " + e.getMessage());
                    notifyApplicationConnectionFailure(CastStatusCodes.NETWORK_ERROR);
                }
            }
        });
    }

    private void notifyDisconnected(int reason) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onDisconnected(reason);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onDisconnected: " + ex.getMessage());
            }
        }
    }

    private void notifyConnectedWithResult(int statusCode) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onConnectedWithResult(statusCode);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onConnectedWithResult: " + ex.getMessage());
            }
        }
    }

    private void notifyConnectionSuspended(int cause) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onConnectionSuspended(cause);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onConnectionSuspended: " + ex.getMessage());
            }
        }
    }

    private void notifyApplicationConnectionSuccess(ApplicationMetadata applicationMetadata, String applicationStatus, String appSessionId, boolean wasLaunched) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onApplicationConnectionSuccess(applicationMetadata, applicationStatus, appSessionId, wasLaunched);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onApplicationConnectionSuccess: " + ex.getMessage());
            }
        }
    }

    private void notifyApplicationConnectionFailure(int statusCode) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onApplicationConnectionFailure(statusCode);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onApplicationConnectionFailure: " + ex.getMessage());
            }
        }
    }

    private void notifyTextMessageReceived(String namespace, String message) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onTextMessageReceived(namespace, message);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onTextMessageReceived: " + ex.getMessage());
            }
        }
    }

    private void notifyBinaryMessageReceived(String namespace, byte[] data) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onBinaryMessageReceived(namespace, data);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onBinaryMessageReceived: " + ex.getMessage());
            }
        }
    }

    private void notifyApplicationDisconnectFailed(int statusCode) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onApplicationDisconnectFailed(statusCode);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onApplicationDisconnectFailed: " + ex.getMessage());
            }
        }
    }

    private void notifyStopApplicationFailed(int statusCode) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onStopApplicationFailed(statusCode);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onStopApplicationFailed: " + ex.getMessage());
            }
        }
    }

    private void notifyApplicationDisconnected(int statusCode) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onApplicationDisconnected(statusCode);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onApplicationDisconnected: " + ex.getMessage());
            }
        }
    }

    private void notifySendMessageFailure(String namespace, long requestId, int statusCode) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onSendMessageFailure(namespace, requestId, statusCode);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onSendMessageFailure: " + ex.getMessage());
            }
        }
    }

    private void notifySendMessageSuccess(String namespace, long requestId) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onSendMessageSuccess(namespace, requestId);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onSendMessageSuccess: " + ex.getMessage());
            }
        }
    }

    private void notifyApplicationStatusChanged(ApplicationStatus applicationStatus) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onApplicationStatusChanged(applicationStatus);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onApplicationStatusChanged: " + ex.getMessage());
            }
        }
    }

    private void notifyDeviceStatusChanged(CastDeviceStatus deviceStatus) {
        ICastDeviceControllerListener currentListener = this.listener;
        if (currentListener != null) {
            try {
                currentListener.onDeviceStatusChanged(deviceStatus);
            } catch (RemoteException ex) {
                Log.e(TAG, "Error calling onDeviceStatusChanged: " + ex.getMessage());
            }
        }
    }
}
