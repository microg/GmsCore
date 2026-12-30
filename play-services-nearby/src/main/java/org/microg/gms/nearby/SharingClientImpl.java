/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;

import com.google.android.gms.common.api.Api;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.GoogleApi;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.api.internal.IStatusCallback;
import com.google.android.gms.nearby.sharing.ShareTarget;
import com.google.android.gms.nearby.sharing.ShareTargetDiscoveredCallback;
import com.google.android.gms.nearby.sharing.SharingClient;
import com.google.android.gms.nearby.sharing.TransferMetadata;
import com.google.android.gms.nearby.sharing.TransferUpdateCallback;
import com.google.android.gms.nearby.sharing.internal.IBooleanStatusCallback;
import com.google.android.gms.nearby.sharing.internal.IIntStatusCallback;
import com.google.android.gms.nearby.sharing.internal.IShareTargetDiscoveredCallback;
import com.google.android.gms.nearby.sharing.internal.IStringStatusCallback;
import com.google.android.gms.nearby.sharing.internal.ITransferUpdateCallback;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;

import org.microg.gms.common.api.PendingGoogleApiCall;

import java.util.HashMap;
import java.util.Map;

public class SharingClientImpl extends GoogleApi<Api.ApiOptions.NoOptions> implements SharingClient {
    private static final Api<Api.ApiOptions.NoOptions> API = new Api<>(
            (options, context, looper, clientSettings, callbacks, connectionFailedListener) ->
                    new SharingApiClient(context, callbacks, connectionFailedListener)
    );

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<TransferUpdateCallback, ITransferUpdateCallback> sendTransferCallbacks = new HashMap<>();
    private final Map<TransferUpdateCallback, ITransferUpdateCallback> receiveTransferCallbacks = new HashMap<>();

    public SharingClientImpl(Context context) {
        super(context, API, Api.ApiOptions.NO_OPTIONS);
    }

    private static IStatusCallback voidCallback(final TaskCompletionSource<Void> completionSource) {
        return new IStatusCallback.Stub() {
            @Override
            public void onResult(Status status) {
                if (status != null && status.isSuccess()) {
                    completionSource.trySetResult(null);
                } else {
                    completionSource.trySetException(
                            new ApiException(status != null ? status : Status.INTERNAL_ERROR)
                    );
                }
            }
        };
    }

    @Override
    public Task<Boolean> isEnabled() {
        return scheduleTask((PendingGoogleApiCall<Boolean, SharingApiClient>) (client, completionSource) ->
                client.service().isEnabled(new IBooleanStatusCallback.Stub() {
                    @Override
                    public void onResult(Status status, boolean value) {
                        if (status != null && status.isSuccess()) {
                            completionSource.trySetResult(value);
                        } else {
                            completionSource.trySetException(
                                    new ApiException(status != null ? status : Status.INTERNAL_ERROR)
                            );
                        }
                    }
                })
        );
    }

    @Override
    public Task<Void> setEnabled(final boolean enabled) {
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().setEnabled(enabled, voidCallback(completionSource))
        );
    }

    @Override
    public Task<Integer> getVisibility() {
        return scheduleTask((PendingGoogleApiCall<Integer, SharingApiClient>) (client, completionSource) ->
                client.service().getVisibility(new IIntStatusCallback.Stub() {
                    @Override
                    public void onResult(Status status, int value) {
                        if (status != null && status.isSuccess()) {
                            completionSource.trySetResult(value);
                        } else {
                            completionSource.trySetException(
                                    new ApiException(status != null ? status : Status.INTERNAL_ERROR)
                            );
                        }
                    }
                })
        );
    }

    @Override
    public Task<Void> setVisibility(final int visibility) {
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().setVisibility(visibility, voidCallback(completionSource))
        );
    }

    @Override
    public Task<String> getDeviceName() {
        return scheduleTask((PendingGoogleApiCall<String, SharingApiClient>) (client, completionSource) ->
                client.service().getDeviceName(new IStringStatusCallback.Stub() {
                    @Override
                    public void onResult(Status status, String value) {
                        if (status != null && status.isSuccess()) {
                            completionSource.trySetResult(value);
                        } else {
                            completionSource.trySetException(
                                    new ApiException(status != null ? status : Status.INTERNAL_ERROR)
                            );
                        }
                    }
                })
        );
    }

    @Override
    public Task<Void> setDeviceName(@NonNull final String deviceName) {
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().setDeviceName(deviceName, voidCallback(completionSource))
        );
    }

    @Override
    public Task<Void> registerSendSurface(
            @NonNull final TransferUpdateCallback transferCallback,
            @NonNull final ShareTargetDiscoveredCallback discoveryCallback,
            final int state
    ) {
        final ITransferUpdateCallback transferBinder = wrapTransferCallback(transferCallback);
        final IShareTargetDiscoveredCallback discoveryBinder = wrapDiscoveryCallback(discoveryCallback);
        synchronized (sendTransferCallbacks) {
            sendTransferCallbacks.put(transferCallback, transferBinder);
        }
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().registerSendSurface(
                        transferBinder,
                        discoveryBinder,
                        state,
                        voidCallback(completionSource)
                )
        );
    }

    @Override
    public Task<Void> unregisterSendSurface(@NonNull final TransferUpdateCallback transferCallback) {
        final ITransferUpdateCallback binder;
        synchronized (sendTransferCallbacks) {
            binder = sendTransferCallbacks.remove(transferCallback);
        }
        if (binder == null) {
            TaskCompletionSource<Void> done = new TaskCompletionSource<>();
            done.setResult(null);
            return done.getTask();
        }
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().unregisterSendSurface(binder, voidCallback(completionSource))
        );
    }

    @Override
    public Task<Void> registerReceiveSurface(
            @NonNull final TransferUpdateCallback transferCallback,
            final int state
    ) {
        final ITransferUpdateCallback transferBinder = wrapTransferCallback(transferCallback);
        synchronized (receiveTransferCallbacks) {
            receiveTransferCallbacks.put(transferCallback, transferBinder);
        }
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().registerReceiveSurface(transferBinder, state, voidCallback(completionSource))
        );
    }

    @Override
    public Task<Void> unregisterReceiveSurface(@NonNull final TransferUpdateCallback transferCallback) {
        final ITransferUpdateCallback binder;
        synchronized (receiveTransferCallbacks) {
            binder = receiveTransferCallbacks.remove(transferCallback);
        }
        if (binder == null) {
            TaskCompletionSource<Void> done = new TaskCompletionSource<>();
            done.setResult(null);
            return done.getTask();
        }
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().unregisterReceiveSurface(binder, voidCallback(completionSource))
        );
    }

    @Override
    public Task<Void> send(@NonNull final ShareTarget target, @NonNull final Intent shareIntent) {
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().send(target, shareIntent, voidCallback(completionSource))
        );
    }

    @Override
    public Task<Void> accept(@NonNull final ShareTarget target) {
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().accept(target, voidCallback(completionSource))
        );
    }

    @Override
    public Task<Void> reject(@NonNull final ShareTarget target) {
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().reject(target, voidCallback(completionSource))
        );
    }

    @Override
    public Task<Void> cancel(@NonNull final ShareTarget target) {
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().cancel(target, voidCallback(completionSource))
        );
    }

    @Override
    public Task<Void> open(@NonNull final ShareTarget target) {
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().open(target, voidCallback(completionSource))
        );
    }

    @Override
    public Task<Void> setQrCodeUrl(@NonNull final String qrCodeUrl) {
        return scheduleTask((PendingGoogleApiCall<Void, SharingApiClient>) (client, completionSource) ->
                client.service().setQrCodeUrl(qrCodeUrl, voidCallback(completionSource))
        );
    }

    @Override
    public Task<String> getQrCodeUrl() {
        return scheduleTask((PendingGoogleApiCall<String, SharingApiClient>) (client, completionSource) ->
                client.service().getQrCodeUrl(new IStringStatusCallback.Stub() {
                    @Override
                    public void onResult(Status status, String value) {
                        if (status != null && status.isSuccess()) {
                            completionSource.trySetResult(value);
                        } else {
                            completionSource.trySetException(
                                    new ApiException(status != null ? status : Status.INTERNAL_ERROR)
                            );
                        }
                    }
                })
        );
    }

    private ITransferUpdateCallback wrapTransferCallback(final TransferUpdateCallback callback) {
        return new ITransferUpdateCallback.Stub() {
            @Override
            public void onTransferUpdate(final ShareTarget target, final TransferMetadata metadata) {
                if (target == null || metadata == null) return;
                mainHandler.post(() -> callback.onTransferUpdate(target, metadata));
            }
        };
    }

    private IShareTargetDiscoveredCallback wrapDiscoveryCallback(final ShareTargetDiscoveredCallback callback) {
        return new IShareTargetDiscoveredCallback.Stub() {
            @Override
            public void onShareTargetDiscovered(final ShareTarget target) {
                if (target == null) return;
                mainHandler.post(() -> callback.onShareTargetDiscovered(target));
            }

            @Override
            public void onShareTargetUpdated(final ShareTarget target) {
                if (target == null) return;
                mainHandler.post(() -> callback.onShareTargetUpdated(target));
            }

            @Override
            public void onShareTargetLost(final ShareTarget target) {
                if (target == null) return;
                mainHandler.post(() -> callback.onShareTargetLost(target));
            }
        };
    }
}
