/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework;

import android.content.Context;
import android.os.Bundle;
import android.os.RemoteException;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.Cast;
import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.LaunchOptions;
import com.google.android.gms.cast.framework.media.RemoteMediaClient;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;

import org.microg.gms.cast.CastDynamiteModule;
import org.microg.gms.common.Constants;
import org.microg.gms.common.PublicApi;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

@PublicApi
public class CastSession extends Session {
    private static final String TAG = "GmsCastSession";

    private final Context context;
    private final CastOptions castOptions;
    private final ICastSession delegate;
    private final Set<Cast.Listener> castListeners = new CopyOnWriteArraySet<>();

    private GoogleApiClient apiClient;
    private CastDevice castDevice;
    private RemoteMediaClient remoteMediaClient;
    private ApplicationMetadata applicationMetadata;
    private String applicationStatus;

    private final ICastConnectionController connectionController = new ICastConnectionController.Stub() {
        @Override
        public void joinApplication(String applicationId, String sessionId) {
            GoogleApiClient client = apiClient;
            if (client == null || !client.isConnected()) return;
            Cast.CastApi.joinApplication(client, applicationId, sessionId)
                    .setResultCallback(CastSession.this::handleApplicationConnectionResult);
        }

        @Override
        public void launchApplication(String applicationId, LaunchOptions launchOptions) {
            GoogleApiClient client = apiClient;
            if (client == null || !client.isConnected()) return;
            Cast.CastApi.launchApplication(client, applicationId, launchOptions != null ? launchOptions : new LaunchOptions())
                    .setResultCallback(CastSession.this::handleApplicationConnectionResult);
        }

        @Override
        public void stopApplication(String sessionId) {
            GoogleApiClient client = apiClient;
            if (client == null || !client.isConnected()) return;
            if (sessionId != null && !sessionId.isEmpty()) {
                Cast.CastApi.stopApplication(client, sessionId);
            } else {
                Cast.CastApi.stopApplication(client);
            }
        }

        @Override
        public void onDisconnected(int statusCode) {
            cleanupConnection(statusCode);
        }

        @Override
        public int getSupportedVersion() {
            return Constants.GMS_VERSION_CODE;
        }
    };

    public CastSession(Context context, String category, String sessionId, CastOptions castOptions) {
        super(context, category, sessionId);
        this.context = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.castOptions = castOptions;
        this.delegate = CastDynamiteModule.newCastSession(this.context, castOptions, getWrappedObject(), connectionController);
    }

    @Override
    protected void onStarting(Bundle routeInfoExtra) {
        this.castDevice = CastDevice.getFromBundle(routeInfoExtra);
    }

    @Override
    protected void onResuming(Bundle routeInfoExtra) {
        this.castDevice = CastDevice.getFromBundle(routeInfoExtra);
    }

    @Override
    protected void start(Bundle routeInfoExtra) {
        connectToDevice(routeInfoExtra);
    }

    @Override
    protected void resume(Bundle routeInfoExtra) {
        connectToDevice(routeInfoExtra);
    }

    @Override
    protected void end(boolean stopCasting) {
        if (delegate != null) {
            try {
                delegate.disconnectFromDevice(stopCasting, 0);
                return;
            } catch (RemoteException e) {
                Log.w(TAG, "RemoteException ending CastSession", e);
            }
        }
        if (stopCasting && apiClient != null && apiClient.isConnected()) {
            Cast.CastApi.stopApplication(apiClient);
        }
        cleanupConnection(0);
        notifySessionEnded(0);
    }

    @Override
    protected void onRouteChanged(Bundle routeInfoExtra) {
        CastDevice updated = CastDevice.getFromBundle(routeInfoExtra);
        if (updated != null) {
            this.castDevice = updated;
        }
    }

    private void connectToDevice(Bundle routeInfoExtra) {
        CastDevice device = CastDevice.getFromBundle(routeInfoExtra);
        if (device == null) {
            notifyFailedToStartSession(CastStatusCodes.INVALID_REQUEST);
            return;
        }
        this.castDevice = device;

        if (this.apiClient != null) {
            this.apiClient.disconnect();
            this.apiClient = null;
        }

        Cast.Listener internalCastListener = new Cast.Listener() {
            @Override
            public void onApplicationStatusChanged() {
                if (apiClient != null && apiClient.isConnected()) {
                    applicationStatus = Cast.CastApi.getApplicationStatus(apiClient);
                }
                for (Cast.Listener l : castListeners) {
                    l.onApplicationStatusChanged();
                }
            }

            @Override
            public void onApplicationMetadataChanged(ApplicationMetadata metadata) {
                applicationMetadata = metadata;
                for (Cast.Listener l : castListeners) {
                    l.onApplicationMetadataChanged(metadata);
                }
            }

            @Override
            public void onApplicationDisconnected(int statusCode) {
                cleanupConnection(statusCode);
                for (Cast.Listener l : castListeners) {
                    l.onApplicationDisconnected(statusCode);
                }
                if (delegate != null) {
                    try {
                        delegate.disconnectFromDevice(false, statusCode);
                    } catch (RemoteException ignored) {
                    }
                }
            }

            @Override
            public void onActiveInputStateChanged(int activeInputState) {
                for (Cast.Listener l : castListeners) {
                    l.onActiveInputStateChanged(activeInputState);
                }
            }

            @Override
            public void onStandbyStateChanged(int standbyState) {
                for (Cast.Listener l : castListeners) {
                    l.onStandbyStateChanged(standbyState);
                }
            }

            @Override
            public void onVolumeChanged() {
                for (Cast.Listener l : castListeners) {
                    l.onVolumeChanged();
                }
            }
        };

        GoogleApiClient.ConnectionCallbacks connCallbacks = new GoogleApiClient.ConnectionCallbacks() {
            @Override
            public void onConnected(@Nullable Bundle connectionHint) {
                setupRemoteMediaClient();
                if (delegate != null) {
                    try {
                        delegate.onConnected(connectionHint);
                    } catch (RemoteException e) {
                        Log.w(TAG, "Failed notifying delegate.onConnected", e);
                    }
                }
            }

            @Override
            public void onConnectionSuspended(int cause) {
                if (delegate != null) {
                    try {
                        delegate.onConnectionSuspended(cause);
                    } catch (RemoteException ignored) {
                    }
                }
            }
        };

        GoogleApiClient.OnConnectionFailedListener failedListener = (@NonNull ConnectionResult result) -> {
            if (delegate != null) {
                try {
                    delegate.onConnectionFailed(result);
                } catch (RemoteException ignored) {
                }
            } else {
                notifyFailedToStartSession(result.getErrorCode());
            }
        };

        Bundle extras = new Bundle();
        boolean notifEnabled = castOptions != null
                && castOptions.getCastMediaOptions() != null
                && castOptions.getCastMediaOptions().getNotificationOptions() != null;
        extras.putBoolean("com.google.android.gms.cast.EXTRA_CAST_FRAMEWORK_NOTIFICATION_ENABLED", notifEnabled);

        Cast.CastOptions apiOptions = new Cast.CastOptions.Builder(device, internalCastListener)
                .setExtras(extras)
                .build();

        this.apiClient = new GoogleApiClient.Builder(context)
                .addApi(Cast.API, apiOptions)
                .addConnectionCallbacks(connCallbacks)
                .addOnConnectionFailedListener(failedListener)
                .build();
        this.apiClient.connect();
    }

    private void setupRemoteMediaClient() {
        if (apiClient == null) return;
        this.remoteMediaClient = new RemoteMediaClient((namespace, payload, callback) -> {
            GoogleApiClient client = apiClient;
            if (client == null || !client.isConnected()) {
                if (callback != null) {
                    callback.onResult(new Status(CastStatusCodes.NOT_ALLOWED));
                }
                return;
            }
            PendingResult<Status> pending = Cast.CastApi.sendMessage(client, namespace, payload);
            if (callback != null) {
                pending.setResultCallback(callback);
            }
        });
        try {
            Cast.CastApi.setMessageReceivedCallbacks(apiClient, RemoteMediaClient.NAMESPACE, remoteMediaClient);
        } catch (IOException e) {
            Log.w(TAG, "Failed registering RemoteMediaClient callback", e);
        }
    }

    private void handleApplicationConnectionResult(Cast.ApplicationConnectionResult result) {
        if (result == null) return;
        Status status = result.getStatus();
        if (status != null && status.isSuccess()) {
            this.applicationMetadata = result.getApplicationMetadata();
            this.applicationStatus = result.getApplicationStatus();
            if (remoteMediaClient != null) {
                remoteMediaClient.requestStatus();
            }
            if (delegate != null) {
                try {
                    delegate.onApplicationConnectionSuccess(
                            result.getApplicationMetadata(),
                            result.getApplicationStatus(),
                            result.getSessionId(),
                            result.getWasLaunched()
                    );
                } catch (RemoteException e) {
                    Log.w(TAG, "Failed calling onApplicationConnectionSuccess", e);
                }
            }
        } else {
            int code = status != null ? status.getStatusCode() : CastStatusCodes.UNKNOWN_ERROR;
            if (delegate != null) {
                try {
                    delegate.onApplicationConnectionFailure(code);
                } catch (RemoteException e) {
                    Log.w(TAG, "Failed calling onApplicationConnectionFailure", e);
                }
            }
        }
    }

    private void cleanupConnection(int statusCode) {
        if (apiClient != null) {
            if (remoteMediaClient != null) {
                try {
                    Cast.CastApi.removeMessageReceivedCallbacks(apiClient, RemoteMediaClient.NAMESPACE);
                } catch (Exception ignored) {
                }
            }
            apiClient.disconnect();
            apiClient = null;
        }
        remoteMediaClient = null;
        applicationMetadata = null;
        applicationStatus = null;
    }

    @Nullable
    public CastDevice getCastDevice() {
        return castDevice;
    }

    @Nullable
    public RemoteMediaClient getRemoteMediaClient() {
        return remoteMediaClient;
    }

    @Nullable
    public ApplicationMetadata getApplicationMetadata() {
        if (apiClient != null && apiClient.isConnected()) {
            ApplicationMetadata live = Cast.CastApi.getApplicationMetadata(apiClient);
            if (live != null) {
                applicationMetadata = live;
            }
        }
        return applicationMetadata;
    }

    @Nullable
    public String getApplicationStatus() {
        if (apiClient != null && apiClient.isConnected()) {
            applicationStatus = Cast.CastApi.getApplicationStatus(apiClient);
        }
        return applicationStatus;
    }

    public int getActiveInputState() {
        return (apiClient != null && apiClient.isConnected())
                ? Cast.CastApi.getActiveInputState(apiClient)
                : Cast.ACTIVE_INPUT_STATE_UNKNOWN;
    }

    public int getStandbyState() {
        return (apiClient != null && apiClient.isConnected())
                ? Cast.CastApi.getStandbyState(apiClient)
                : Cast.STANDBY_STATE_UNKNOWN;
    }

    public void setVolume(double volume) throws IOException {
        if (apiClient != null && apiClient.isConnected()) {
            Cast.CastApi.setVolume(apiClient, volume);
        }
    }

    public double getVolume() {
        return (apiClient != null && apiClient.isConnected()) ? Cast.CastApi.getVolume(apiClient) : 0.0;
    }

    public void setMute(boolean mute) throws IOException {
        if (apiClient != null && apiClient.isConnected()) {
            Cast.CastApi.setMute(apiClient, mute);
        }
    }

    public boolean isMute() {
        return apiClient != null && apiClient.isConnected() && Cast.CastApi.isMute(apiClient);
    }

    public PendingResult<Status> sendMessage(String namespace, String message) {
        if (apiClient == null || !apiClient.isConnected()) {
            return null;
        }
        return Cast.CastApi.sendMessage(apiClient, namespace, message);
    }

    public void setMessageReceivedCallbacks(String namespace, Cast.MessageReceivedCallback callbacks) throws IOException {
        if (apiClient != null && apiClient.isConnected()) {
            Cast.CastApi.setMessageReceivedCallbacks(apiClient, namespace, callbacks);
        }
    }

    public void removeMessageReceivedCallbacks(String namespace) throws IOException {
        if (apiClient != null && apiClient.isConnected()) {
            Cast.CastApi.removeMessageReceivedCallbacks(apiClient, namespace);
        }
    }

    public void addCastListener(Cast.Listener listener) {
        if (listener != null) {
            castListeners.add(listener);
        }
    }

    public void removeCastListener(Cast.Listener listener) {
        if (listener != null) {
            castListeners.remove(listener);
        }
    }
}
