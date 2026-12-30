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
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.ApplicationStatus;
import com.google.android.gms.cast.Cast;
import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastDeviceStatus;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.JoinOptions;
import com.google.android.gms.cast.LaunchOptions;
import com.google.android.gms.cast.internal.ICastDeviceController;
import com.google.android.gms.cast.internal.ICastDeviceControllerListener;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Result;
import com.google.android.gms.common.api.ResultCallback;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.api.internal.ConnectionCallbacks;
import com.google.android.gms.common.api.internal.OnConnectionFailedListener;
import com.google.android.gms.common.internal.BinderWrapper;
import com.google.android.gms.common.internal.GetServiceRequest;
import com.google.android.gms.common.internal.IGmsServiceBroker;

import org.microg.gms.common.GmsClient;
import org.microg.gms.common.GmsService;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public class CastClientImpl extends GmsClient<ICastDeviceController> {
    private static final String TAG = "GmsCastClient";

    private final Looper looper;
    private final Handler handler;
    private final CastDevice castDevice;
    private final Cast.Listener castListener;
    private final Cast.CastOptions options;

    private final Map<String, Cast.MessageReceivedCallback> messageCallbacks = new ConcurrentHashMap<>();
    private final Map<Long, SimplePendingResult<Status>> pendingMessages = new ConcurrentHashMap<>();
    private final AtomicLong requestIdGenerator = new AtomicLong(1);

    private volatile ApplicationMetadata applicationMetadata;
    private volatile String applicationStatus;
    private volatile String lastApplicationId;
    private volatile String lastSessionId;
    private volatile double volume = 0.0;
    private volatile boolean mute = false;
    private volatile int activeInputState = Cast.ACTIVE_INPUT_STATE_UNKNOWN;
    private volatile int standbyState = Cast.STANDBY_STATE_UNKNOWN;
    private volatile boolean firstDeviceStatusReceived = false;

    private final Object appConnectionLock = new Object();
    private SimplePendingResult<Cast.ApplicationConnectionResult> pendingAppConnection;
    private SimplePendingResult<Status> pendingStopOrLeave;

    private final ICastDeviceControllerListener controllerListener = new ICastDeviceControllerListener.Stub() {
        @Override
        public void onDisconnected(int statusCode) {
            handler.post(() -> {
                resetAppState();
                if (callbacks != null) {
                    callbacks.onConnectionSuspended(statusCode);
                }
            });
        }

        @Override
        public void onApplicationConnectionSuccess(ApplicationMetadata metadata, String appStatus, String sessionId, boolean wasLaunched) {
            applicationMetadata = metadata;
            applicationStatus = appStatus;
            if (metadata != null) {
                lastApplicationId = metadata.getApplicationId();
            }
            lastSessionId = sessionId;
            SimplePendingResult<Cast.ApplicationConnectionResult> pending;
            synchronized (appConnectionLock) {
                pending = pendingAppConnection;
                pendingAppConnection = null;
            }
            if (pending != null) {
                pending.complete(new ApplicationConnectionResultImpl(
                        new Status(CastStatusCodes.SUCCESS), metadata, appStatus, sessionId, wasLaunched));
            }
        }

        @Override
        public void onApplicationConnectionFailure(int statusCode) {
            SimplePendingResult<Cast.ApplicationConnectionResult> pending;
            synchronized (appConnectionLock) {
                pending = pendingAppConnection;
                pendingAppConnection = null;
            }
            if (pending != null) {
                pending.complete(new ApplicationConnectionResultImpl(new Status(statusCode)));
            }
        }

        @Override
        public void onStatusReceived(String status, double vol, boolean isMute) {
            handler.post(() -> updateStatusFields(status, vol, isMute, activeInputState, standbyState, applicationMetadata));
        }

        @Override
        public void onTextMessageReceived(String namespace, String message) {
            Cast.MessageReceivedCallback cb = namespace != null ? messageCallbacks.get(namespace) : null;
            if (cb != null) {
                handler.post(() -> cb.onMessageReceived(castDevice, namespace, message));
            }
        }

        @Override
        public void onBinaryMessageReceived(String namespace, byte[] data) {
        }

        @Override
        public void onApplicationDisconnectFailed(int statusCode) {
            completeStopOrLeave(statusCode);
        }

        @Override
        public void onStopApplicationFailed(int statusCode) {
            completeStopOrLeave(statusCode);
        }

        @Override
        public void onApplicationDisconnected(int statusCode) {
            lastSessionId = null;
            lastApplicationId = null;
            applicationMetadata = null;
            completeStopOrLeave(CastStatusCodes.SUCCESS);
            if (castListener != null) {
                handler.post(() -> castListener.onApplicationDisconnected(statusCode));
            }
        }

        @Override
        public void onSendMessageFailure(String namespace, long requestId, int statusCode) {
            SimplePendingResult<Status> pending = pendingMessages.remove(requestId);
            if (pending != null) {
                pending.complete(new Status(statusCode));
            }
        }

        @Override
        public void onSendMessageSuccess(String namespace, long requestId) {
            SimplePendingResult<Status> pending = pendingMessages.remove(requestId);
            if (pending != null) {
                pending.complete(new Status(CastStatusCodes.SUCCESS));
            }
        }

        @Override
        public void onApplicationStatusChanged(ApplicationStatus statusObj) {
            if (statusObj == null) return;
            String newStatus = statusObj.getApplicationStatus();
            handler.post(() -> {
                if (!Objects.equals(applicationStatus, newStatus)) {
                    applicationStatus = newStatus;
                    if (castListener != null) {
                        castListener.onApplicationStatusChanged();
                    }
                }
            });
        }

        @Override
        public void onDeviceStatusChanged(CastDeviceStatus deviceStatus) {
            if (deviceStatus == null) return;
            handler.post(() -> updateStatusFields(
                    applicationStatus,
                    deviceStatus.getVolume(),
                    deviceStatus.isMute(),
                    deviceStatus.getActiveInputState(),
                    deviceStatus.getStandbyState(),
                    deviceStatus.getApplicationMetadata()
            ));
        }

        @Override
        public void onConnectedWithResult(int statusCode) {
        }

        @Override
        public void onConnectionSuspended(int cause) {
            if (callbacks != null) {
                handler.post(() -> callbacks.onConnectionSuspended(cause));
            }
        }
    };

    public CastClientImpl(Context context, Cast.CastOptions options, ConnectionCallbacks callbacks, OnConnectionFailedListener connectionFailedListener) {
        this(context, Looper.getMainLooper(), options, callbacks, connectionFailedListener);
    }

    public CastClientImpl(Context context, Looper looper, Cast.CastOptions options, ConnectionCallbacks callbacks, OnConnectionFailedListener connectionFailedListener) {
        super(context, callbacks, connectionFailedListener, GmsService.CAST.ACTION);
        this.serviceId = GmsService.CAST.SERVICE_ID;
        this.looper = looper != null ? looper : Looper.getMainLooper();
        this.handler = new Handler(this.looper);
        this.options = options;
        this.castDevice = options != null ? options.getCastDevice() : null;
        this.castListener = options != null ? options.getCastListener() : null;
    }

    @Override
    protected void onConnectedToBroker(IGmsServiceBroker broker, GmsCallbacks callbacks) throws RemoteException {
        GetServiceRequest request = new GetServiceRequest(serviceId);
        request.packageName = packageName;
        request.account = account;

        Bundle bundle = new Bundle();
        if (castDevice != null) {
            castDevice.putInBundle(bundle);
        }
        if (options != null) {
            bundle.putLong("com.google.android.gms.cast.EXTRA_CAST_FLAGS", options.getCastFlags());
            if (options.getExtras() != null) {
                bundle.putAll(options.getExtras());
            }
        }
        bundle.putParcelable("listener", new BinderWrapper(controllerListener.asBinder()));
        if (lastApplicationId != null) {
            bundle.putString("last_application_id", lastApplicationId);
            if (lastSessionId != null) {
                bundle.putString("last_session_id", lastSessionId);
            }
        }
        request.extras = bundle;
        broker.getService(callbacks, request);
    }

    @Override
    protected ICastDeviceController interfaceFromBinder(IBinder binder) {
        return ICastDeviceController.Stub.asInterface(binder);
    }

    @Override
    public synchronized void disconnect() {
        if (isConnected()) {
            try {
                getServiceInterface().disconnect();
            } catch (Exception e) {
                Log.w(TAG, "Error disconnecting Cast controller", e);
            }
        }
        resetAppState();
        super.disconnect();
    }

    private void resetAppState() {
        firstDeviceStatusReceived = false;
        activeInputState = Cast.ACTIVE_INPUT_STATE_UNKNOWN;
        standbyState = Cast.STANDBY_STATE_UNKNOWN;
        applicationMetadata = null;
        applicationStatus = null;
        volume = 0.0;
        mute = false;
    }

    private void completeStopOrLeave(int statusCode) {
        SimplePendingResult<Status> pending;
        synchronized (appConnectionLock) {
            pending = pendingStopOrLeave;
            pendingStopOrLeave = null;
        }
        if (pending != null) {
            pending.complete(new Status(statusCode));
        }
    }

    private void updateStatusFields(String newAppStatus, double newVol, boolean newMute, int newActiveInput, int newStandby, ApplicationMetadata newMetadata) {
        boolean first = !firstDeviceStatusReceived;
        firstDeviceStatusReceived = true;

        if (!Double.isNaN(newVol)) {
            boolean volChanged = Math.abs(newVol - volume) > 1e-7 || newMute != mute;
            volume = newVol;
            mute = newMute;
            if ((volChanged || first) && castListener != null) {
                castListener.onVolumeChanged();
            }
        }

        boolean activeChanged = newActiveInput != activeInputState;
        activeInputState = newActiveInput;
        if ((activeChanged || first) && castListener != null) {
            castListener.onActiveInputStateChanged(activeInputState);
        }

        boolean standbyChanged = newStandby != standbyState;
        standbyState = newStandby;
        if ((standbyChanged || first) && castListener != null) {
            castListener.onStandbyStateChanged(standbyState);
        }

        if (!Objects.equals(applicationMetadata, newMetadata)) {
            applicationMetadata = newMetadata;
            if (castListener != null) {
                castListener.onApplicationMetadataChanged(applicationMetadata);
            }
        }

        if (!Objects.equals(applicationStatus, newAppStatus)) {
            applicationStatus = newAppStatus;
            if (castListener != null) {
                castListener.onApplicationStatusChanged();
            }
        }
    }

    public CastDevice getCastDevice() {
        return castDevice;
    }

    public int getActiveInputState() {
        return activeInputState;
    }

    public int getStandbyState() {
        return standbyState;
    }

    public double getVolume() {
        return volume;
    }

    public boolean isMute() {
        return mute;
    }

    public ApplicationMetadata getApplicationMetadata() {
        return applicationMetadata;
    }

    public String getApplicationStatus() {
        return applicationStatus;
    }

    public void setVolume(double newVolume) throws IOException {
        if (Double.isInfinite(newVolume) || Double.isNaN(newVolume)) {
            throw new IllegalArgumentException("Volume cannot be " + newVolume);
        }
        try {
            getServiceInterface().setVolume(newVolume, volume, mute);
        } catch (RemoteException | IllegalStateException e) {
            throw new IOException("Failed to set volume", e);
        }
    }

    public void setMute(boolean isMute) throws IOException {
        try {
            getServiceInterface().setMute(isMute, volume, mute);
        } catch (RemoteException | IllegalStateException e) {
            throw new IOException("Failed to set mute", e);
        }
    }

    public void requestStatus() throws IOException {
        try {
            getServiceInterface().requestStatus();
        } catch (RemoteException | IllegalStateException e) {
            throw new IOException("Failed to request status", e);
        }
    }

    public void setMessageReceivedCallbacks(String namespace, Cast.MessageReceivedCallback callback) throws IOException {
        validateNamespace(namespace);
        removeMessageReceivedCallbacks(namespace);
        if (callback != null) {
            messageCallbacks.put(namespace, callback);
            try {
                getServiceInterface().registerNamespace(namespace);
            } catch (RemoteException | IllegalStateException e) {
                messageCallbacks.remove(namespace);
                throw new IOException("Failed to register namespace", e);
            }
        }
    }

    public void removeMessageReceivedCallbacks(String namespace) throws IOException {
        validateNamespace(namespace);
        Cast.MessageReceivedCallback removed = messageCallbacks.remove(namespace);
        if (removed != null) {
            try {
                getServiceInterface().unregisterNamespace(namespace);
            } catch (RemoteException | IllegalStateException e) {
                throw new IOException("Failed to unregister namespace", e);
            }
        }
    }

    public PendingResult<Status> sendMessage(String namespace, String message) {
        validateNamespace(namespace);
        if (message == null) {
            throw new IllegalArgumentException("The message payload cannot be null");
        }
        if (message.length() > Cast.MAX_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("Message exceeds maximum size");
        }
        SimplePendingResult<Status> pending = new SimplePendingResult<>(handler);
        long reqId = requestIdGenerator.getAndIncrement();
        pendingMessages.put(reqId, pending);
        try {
            getServiceInterface().sendMessage(namespace, message, reqId);
        } catch (RemoteException | IllegalStateException e) {
            pendingMessages.remove(reqId);
            pending.complete(new Status(CastStatusCodes.NETWORK_ERROR));
        }
        return pending;
    }

    public PendingResult<Cast.ApplicationConnectionResult> launchApplication(String applicationId, LaunchOptions launchOptions) {
        SimplePendingResult<Cast.ApplicationConnectionResult> pending = new SimplePendingResult<>(handler);
        synchronized (appConnectionLock) {
            if (pendingAppConnection != null) {
                pendingAppConnection.complete(new ApplicationConnectionResultImpl(new Status(CastStatusCodes.CANCELED)));
            }
            pendingAppConnection = pending;
        }
        try {
            getServiceInterface().launchApplication(applicationId, launchOptions != null ? launchOptions : new LaunchOptions());
        } catch (RemoteException | IllegalStateException e) {
            synchronized (appConnectionLock) {
                if (pendingAppConnection == pending) pendingAppConnection = null;
            }
            pending.complete(new ApplicationConnectionResultImpl(new Status(CastStatusCodes.NETWORK_ERROR)));
        }
        return pending;
    }

    public PendingResult<Cast.ApplicationConnectionResult> joinApplication(String applicationId, String sessionId, JoinOptions joinOptions) {
        SimplePendingResult<Cast.ApplicationConnectionResult> pending = new SimplePendingResult<>(handler);
        synchronized (appConnectionLock) {
            if (pendingAppConnection != null) {
                pendingAppConnection.complete(new ApplicationConnectionResultImpl(new Status(CastStatusCodes.CANCELED)));
            }
            pendingAppConnection = pending;
        }
        try {
            getServiceInterface().joinApplication(applicationId, sessionId, joinOptions != null ? joinOptions : new JoinOptions());
        } catch (RemoteException | IllegalStateException e) {
            synchronized (appConnectionLock) {
                if (pendingAppConnection == pending) pendingAppConnection = null;
            }
            pending.complete(new ApplicationConnectionResultImpl(new Status(CastStatusCodes.NETWORK_ERROR)));
        }
        return pending;
    }

    public PendingResult<Status> leaveApplication() {
        SimplePendingResult<Status> pending = new SimplePendingResult<>(handler);
        synchronized (appConnectionLock) {
            if (pendingStopOrLeave != null) {
                pending.complete(new Status(CastStatusCodes.INVALID_REQUEST));
                return pending;
            }
            pendingStopOrLeave = pending;
        }
        try {
            getServiceInterface().leaveApplication();
        } catch (RemoteException | IllegalStateException e) {
            synchronized (appConnectionLock) {
                if (pendingStopOrLeave == pending) pendingStopOrLeave = null;
            }
            pending.complete(new Status(CastStatusCodes.NETWORK_ERROR));
        }
        return pending;
    }

    public PendingResult<Status> stopApplication(String sessionId) {
        SimplePendingResult<Status> pending = new SimplePendingResult<>(handler);
        synchronized (appConnectionLock) {
            if (pendingStopOrLeave != null) {
                pending.complete(new Status(CastStatusCodes.INVALID_REQUEST));
                return pending;
            }
            pendingStopOrLeave = pending;
        }
        try {
            getServiceInterface().stopApplication(sessionId != null ? sessionId : (lastSessionId != null ? lastSessionId : ""));
        } catch (RemoteException | IllegalStateException e) {
            synchronized (appConnectionLock) {
                if (pendingStopOrLeave == pending) pendingStopOrLeave = null;
            }
            pending.complete(new Status(CastStatusCodes.NETWORK_ERROR));
        }
        return pending;
    }

    public static void validateNamespace(String namespace) {
        if (namespace == null || namespace.isEmpty()) {
            throw new IllegalArgumentException("Namespace cannot be null or empty");
        }
        if (namespace.length() > Cast.MAX_NAMESPACE_LENGTH) {
            throw new IllegalArgumentException("Invalid namespace length");
        }
        if (!namespace.startsWith("urn:x-cast:") || namespace.length() == "urn:x-cast:".length()) {
            throw new IllegalArgumentException("Namespace must begin with the prefix \"urn:x-cast:\" and have non-empty suffix");
        }
    }

    public static final class ApplicationConnectionResultImpl implements Cast.ApplicationConnectionResult {
        private final Status status;
        private final ApplicationMetadata metadata;
        private final String appStatus;
        private final String sessionId;
        private final boolean wasLaunched;

        public ApplicationConnectionResultImpl(Status status) {
            this(status, null, null, null, false);
        }

        public ApplicationConnectionResultImpl(Status status, ApplicationMetadata metadata, String appStatus, String sessionId, boolean wasLaunched) {
            this.status = status;
            this.metadata = metadata;
            this.appStatus = appStatus;
            this.sessionId = sessionId;
            this.wasLaunched = wasLaunched;
        }

        @Override
        public Status getStatus() {
            return status;
        }

        @Override
        public ApplicationMetadata getApplicationMetadata() {
            return metadata;
        }

        @Override
        public String getApplicationStatus() {
            return appStatus;
        }

        @Override
        public String getSessionId() {
            return sessionId;
        }

        @Override
        public boolean getWasLaunched() {
            return wasLaunched;
        }
    }

    static final class SimplePendingResult<R extends Result> extends PendingResult<R> {
        private final Object lock = new Object();
        private final CountDownLatch latch = new CountDownLatch(1);
        private final Handler handler;
        private R result;
        private boolean canceled;
        private ResultCallback<R> callback;

        SimplePendingResult(Handler handler) {
            this.handler = handler;
        }

        void complete(R res) {
            ResultCallback<R> cb;
            synchronized (lock) {
                if (canceled || latch.getCount() == 0) {
                    return;
                }
                this.result = res;
                this.latch.countDown();
                cb = this.callback;
                this.callback = null;
            }
            if (cb != null) {
                deliver(cb, res);
            }
        }

        private void deliver(ResultCallback<R> cb, R res) {
            if (handler != null) {
                handler.post(() -> cb.onResult(res));
            } else {
                cb.onResult(res);
            }
        }

        @Override
        public R await() {
            try {
                latch.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            synchronized (lock) {
                return result;
            }
        }

        @Override
        public R await(long time, TimeUnit units) {
            try {
                latch.await(time, units);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            synchronized (lock) {
                return result;
            }
        }

        @Override
        public void cancel() {
            synchronized (lock) {
                canceled = true;
                callback = null;
                latch.countDown();
            }
        }

        @Override
        public boolean isCanceled() {
            synchronized (lock) {
                return canceled;
            }
        }

        @Override
        public void setResultCallback(ResultCallback<R> cb) {
            R readyResult = null;
            synchronized (lock) {
                if (canceled) return;
                if (latch.getCount() == 0) {
                    readyResult = result;
                } else {
                    this.callback = cb;
                }
            }
            if (readyResult != null && cb != null) {
                deliver(cb, readyResult);
            }
        }

        @Override
        public void setResultCallback(ResultCallback<R> cb, long time, TimeUnit units) {
            setResultCallback(cb);
        }
    }
}
