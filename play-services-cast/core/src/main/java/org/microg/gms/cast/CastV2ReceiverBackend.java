/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import android.util.Log;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.ApplicationStatus;
import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastDeviceStatus;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.JoinOptions;
import com.google.android.gms.cast.LaunchOptions;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import su.litvak.chromecast.api.v2.Application;
import su.litvak.chromecast.api.v2.ChromeCast;
import su.litvak.chromecast.api.v2.ChromeCastConnectionEvent;
import su.litvak.chromecast.api.v2.ChromeCastConnectionEventListener;
import su.litvak.chromecast.api.v2.ChromeCastRawMessage;
import su.litvak.chromecast.api.v2.ChromeCastRawMessageListener;
import su.litvak.chromecast.api.v2.ChromeCastSpontaneousEvent;
import su.litvak.chromecast.api.v2.ChromeCastSpontaneousEventListener;
import su.litvak.chromecast.api.v2.Namespace;
import su.litvak.chromecast.api.v2.Status;

public class CastV2ReceiverBackend implements
        CastReceiverBackend,
        ChromeCastConnectionEventListener,
        ChromeCastSpontaneousEventListener,
        ChromeCastRawMessageListener {

    private static final String TAG = "GmsCastV2Backend";

    private final CastDevice castDevice;
    private final String senderPackageName;
    private final Callback callback;
    private final ChromeCast chromecast;
    private final ExecutorService ioExecutor;
    private final Set<String> registeredNamespaces = java.util.Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    private volatile boolean connected;
    private volatile String activeSessionId;
    private volatile double lastVolume = 1.0;
    private volatile boolean lastMuted = false;

    public CastV2ReceiverBackend(CastDevice castDevice, String senderPackageName, Callback callback) {
        this.castDevice = castDevice;
        this.senderPackageName = senderPackageName != null ? senderPackageName : "com.google.android.gms";
        this.callback = callback;
        int port = castDevice.getServicePort() > 0 ? castDevice.getServicePort() : 8009;
        this.chromecast = new ChromeCast(castDevice.getAddress(), port);
        this.chromecast.registerListener(this);
        this.chromecast.registerRawMessageListener(this);
        this.chromecast.registerConnectionListener(this);
        this.ioExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "CastV2Io-" + castDevice.getDeviceId());
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public void connect() {
        ioExecutor.execute(() -> {
            try {
                if (!chromecast.isConnected()) {
                    chromecast.connect();
                }
                connected = true;
                callback.onConnected(CastStatusCodes.SUCCESS);
                syncStatusInternal();
            } catch (IOException | GeneralSecurityException e) {
                Log.w(TAG, "Failed connecting to Cast v2 device " + castDevice.getAddress() + ": " + e.getMessage());
                connected = false;
                callback.onConnected(CastStatusCodes.NETWORK_ERROR);
            }
        });
    }

    @Override
    public void disconnect() {
        ioExecutor.execute(() -> {
            connected = false;
            try {
                if (chromecast.isConnected()) {
                    chromecast.disconnect();
                }
            } catch (IOException e) {
                Log.d(TAG, "Disconnect warning: " + e.getMessage());
            } finally {
                ioExecutor.shutdown();
            }
        });
    }

    @Override
    public void launchApplication(String applicationId, LaunchOptions launchOptions) {
        ioExecutor.execute(() -> {
            try {
                ensureConnected();
                boolean relaunchIfRunning = launchOptions != null && launchOptions.getRelaunchIfRunning();
                if (!relaunchIfRunning) {
                    Status status = chromecast.getStatus();
                    Application running = status != null ? status.getRunningApp() : null;
                    if (running != null && Objects.equals(running.id, applicationId)) {
                        activeSessionId = running.sessionId;
                        ApplicationMetadata metadata = toMetadata(running);
                        callback.onApplicationConnectionSuccess(
                                metadata,
                                running.statusText != null ? running.statusText : "",
                                running.sessionId,
                                false
                        );
                        emitDeviceStatus(status);
                        return;
                    }
                }
                Application launched = chromecast.launchApp(applicationId);
                if (launched == null) {
                    callback.onApplicationConnectionFailure(CastStatusCodes.APPLICATION_NOT_FOUND);
                    return;
                }
                activeSessionId = launched.sessionId;
                callback.onApplicationConnectionSuccess(
                        toMetadata(launched),
                        launched.statusText != null ? launched.statusText : "",
                        launched.sessionId,
                        true
                );
                syncStatusInternal();
            } catch (Exception e) {
                Log.w(TAG, "Error launching Cast v2 app " + applicationId + ": " + e.getMessage());
                callback.onApplicationConnectionFailure(CastStatusCodes.NETWORK_ERROR);
            }
        });
    }

    @Override
    public void joinApplication(String applicationId, String sessionId, JoinOptions joinOptions) {
        ioExecutor.execute(() -> {
            try {
                ensureConnected();
                Status status = chromecast.getStatus();
                Application running = status != null ? status.getRunningApp() : null;
                if (running != null) {
                    boolean appMatches = (applicationId == null || applicationId.isEmpty() || Objects.equals(applicationId, running.id));
                    boolean sessionMatches = (sessionId == null || sessionId.isEmpty() || Objects.equals(sessionId, running.sessionId));
                    if (appMatches && sessionMatches) {
                        activeSessionId = running.sessionId;
                        callback.onApplicationConnectionSuccess(
                                toMetadata(running),
                                running.statusText != null ? running.statusText : "",
                                running.sessionId,
                                false
                        );
                        emitDeviceStatus(status);
                        return;
                    }
                }
                if (applicationId != null && !applicationId.isEmpty()) {
                    Application launched = chromecast.launchApp(applicationId);
                    if (launched != null) {
                        activeSessionId = launched.sessionId;
                        callback.onApplicationConnectionSuccess(
                                toMetadata(launched),
                                launched.statusText != null ? launched.statusText : "",
                                launched.sessionId,
                                true
                        );
                        syncStatusInternal();
                        return;
                    }
                }
                callback.onApplicationConnectionFailure(CastStatusCodes.APPLICATION_NOT_RUNNING);
            } catch (Exception e) {
                Log.w(TAG, "Error joining Cast v2 app " + applicationId + ": " + e.getMessage());
                callback.onApplicationConnectionFailure(CastStatusCodes.NETWORK_ERROR);
            }
        });
    }

    @Override
    public void leaveApplication() {
        ioExecutor.execute(() -> {
            activeSessionId = null;
            callback.onApplicationDisconnected(CastStatusCodes.SUCCESS);
        });
    }

    @Override
    public void stopApplication(String sessionId) {
        ioExecutor.execute(() -> {
            try {
                ensureConnected();
                String targetSession = (sessionId != null && !sessionId.isEmpty()) ? sessionId : activeSessionId;
                if (targetSession != null && !targetSession.isEmpty()) {
                    chromecast.stopSession(targetSession);
                } else {
                    chromecast.stopApp();
                }
                activeSessionId = null;
                callback.onApplicationDisconnected(CastStatusCodes.SUCCESS);
            } catch (Exception e) {
                Log.w(TAG, "Error stopping Cast v2 session: " + e.getMessage());
            }
        });
    }

    @Override
    public void requestStatus() {
        ioExecutor.execute(this::syncStatusInternal);
    }

    @Override
    public void setVolume(double volume) {
        ioExecutor.execute(() -> {
            try {
                ensureConnected();
                float clamped = (float) Math.max(0.0, Math.min(1.0, volume));
                chromecast.setVolume(clamped);
                lastVolume = clamped;
                syncStatusInternal();
            } catch (Exception e) {
                Log.w(TAG, "Error setting Cast v2 volume: " + e.getMessage());
            }
        });
    }

    @Override
    public void setMute(boolean muted) {
        ioExecutor.execute(() -> {
            try {
                ensureConnected();
                chromecast.setMuted(muted);
                lastMuted = muted;
                syncStatusInternal();
            } catch (Exception e) {
                Log.w(TAG, "Error setting Cast v2 mute: " + e.getMessage());
            }
        });
    }

    @Override
    public void sendMessage(String namespace, String message, long requestId) {
        ioExecutor.execute(() -> {
            try {
                ensureConnected();
                chromecast.sendRawRequest(namespace, message, requestId);
                callback.onSendMessageSuccess(namespace, requestId);
            } catch (Exception e) {
                Log.w(TAG, "Error sending Cast v2 message on " + namespace + ": " + e.getMessage());
                callback.onSendMessageFailure(namespace, requestId, CastStatusCodes.NETWORK_ERROR);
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

    @Override
    public void connectionEventReceived(ChromeCastConnectionEvent event) {
        if (!event.isConnected() && connected) {
            connected = false;
            callback.onDisconnected(CastStatusCodes.SUCCESS);
        }
    }

    @Override
    public void spontaneousEventReceived(ChromeCastSpontaneousEvent event) {
        switch (event.getType()) {
            case STATUS:
                Status status = (Status) event.getData();
                emitDeviceStatus(status);
                break;
            case CLOSE:
                activeSessionId = null;
                callback.onApplicationDisconnected(CastStatusCodes.SUCCESS);
                break;
            default:
                break;
        }
    }

    @Override
    public void rawMessageReceived(ChromeCastRawMessage message, Long requestId) {
        if (message == null) return;
        switch (message.getPayloadType()) {
            case STRING:
                callback.onTextMessageReceived(message.getNamespace(), message.getPayloadUtf8());
                break;
            case BINARY:
                callback.onBinaryMessageReceived(message.getNamespace(), message.getPayloadBinary());
                break;
        }
    }

    private void ensureConnected() throws IOException, GeneralSecurityException {
        if (!chromecast.isConnected()) {
            chromecast.connect();
            connected = true;
        }
    }

    private void syncStatusInternal() {
        try {
            if (!chromecast.isConnected()) return;
            Status status = chromecast.getStatus();
            emitDeviceStatus(status);
        } catch (IOException e) {
            Log.d(TAG, "Failed polling Cast v2 status: " + e.getMessage());
        }
    }

    private void emitDeviceStatus(Status status) {
        if (status == null) return;
        Application app = status.getRunningApp();
        ApplicationMetadata metadata = toMetadata(app);
        if (app != null) {
            callback.onApplicationStatusChanged(new ApplicationStatus(app.statusText != null ? app.statusText : ""));
        }
        double level = status.volume != null && status.volume.level != null ? status.volume.level : lastVolume;
        boolean muted = status.volume != null && status.volume.muted;
        lastVolume = level;
        lastMuted = muted;
        int activeInputState = status.activeInput ? CastStatusCodes.SUCCESS + 1 : 0;
        int standbyState = status.standBy ? 1 : 0;
        double stepInterval = status.volume != null && status.volume.increment != null ? status.volume.increment : 0.05;
        CastDeviceStatus deviceStatus = new CastDeviceStatus(
                level,
                muted,
                activeInputState,
                metadata,
                standbyState,
                null,
                stepInterval
        );
        callback.onDeviceStatusChanged(deviceStatus);
    }

    private ApplicationMetadata toMetadata(Application app) {
        if (app == null) return null;
        ApplicationMetadata metadata = new ApplicationMetadata();
        metadata.applicationId = app.id;
        metadata.name = app.name;
        metadata.images = new ArrayList<>();

        metadata.namespaces = new ArrayList<>();
        if (app.namespaces != null) {
            for (Namespace ns : app.namespaces) {
                if (ns != null && ns.name != null) {
                    metadata.namespaces.add(ns.name);
                }
            }
        }
        metadata.senderAppIdentifier = senderPackageName;
        return metadata;
    }
}
