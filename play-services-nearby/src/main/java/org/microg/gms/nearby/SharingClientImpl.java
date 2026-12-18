/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;

import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.GoogleApi;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.api.internal.IStatusCallback;
import com.google.android.gms.nearby.sharing.Attachment;
import com.google.android.gms.nearby.sharing.DiscoveryOptions;
import com.google.android.gms.nearby.sharing.FileAttachment;
import com.google.android.gms.nearby.sharing.ShareTarget;
import com.google.android.gms.nearby.sharing.ShareTargetDiscoveredCallback;
import com.google.android.gms.nearby.sharing.SharingClient;
import com.google.android.gms.nearby.sharing.SharingOptions;
import com.google.android.gms.nearby.sharing.TextAttachment;
import com.google.android.gms.nearby.sharing.TransferMetadata;
import com.google.android.gms.nearby.sharing.TransferUpdateCallback;
import com.google.android.gms.nearby.sharing.WifiCredentialsAttachment;
import com.google.android.gms.nearby.sharing.internal.IIntegerCallback;
import com.google.android.gms.nearby.sharing.internal.IIsEnabledCallback;
import com.google.android.gms.nearby.sharing.internal.INearbySharingService;
import com.google.android.gms.nearby.sharing.internal.IShareTargetDiscoveredCallback;
import com.google.android.gms.nearby.sharing.internal.IStringCallback;
import com.google.android.gms.nearby.sharing.internal.ITransferUpdateCallback;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.tasks.Tasks;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public class SharingClientImpl extends GoogleApi<SharingOptions> implements SharingClient {
    private static final String GMS_PACKAGE = "com.google.android.gms";
    private static final String QUICK_SHARE_ACTIVITY = "org.microg.gms.nearby.sharing.ui.QuickShareShareActivity";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<TransferUpdateCallback, ITransferUpdateCallback.Stub> transferStubs = new WeakHashMap<>();

    public SharingClientImpl(@NonNull Context context) {
        super(context, SharingApiClient.API, new SharingOptions(), Settings.DEFAULT_SETTINGS);
    }

    public SharingClientImpl(@NonNull Activity activity) {
        super(activity, SharingApiClient.API, new SharingOptions(), new Settings.Builder().setLooper(activity.getMainLooper()).build());
    }

    private interface ServiceCall {
        void call(INearbySharingService service, IStatusCallback callback) throws Exception;
    }

    private Task<Void> scheduleStatusTask(ServiceCall call) {
        return scheduleTask((SharingApiClient client, TaskCompletionSource<Void> source) -> {
            try {
                call.call(client.getService(), new IStatusCallback.Stub() {
                    @Override
                    public void onResult(Status status) {
                        if (status.isSuccess()) {
                            source.setResult(null);
                        } else {
                            source.setException(new ApiException(status));
                        }
                    }
                });
            } catch (Exception e) {
                source.setException(e);
            }
        });
    }

    @NonNull
    @Override
    public Task<Boolean> isEnabled() {
        return scheduleTask((SharingApiClient client, TaskCompletionSource<Boolean> source) -> {
            try {
                client.getService().isEnabled(new IIsEnabledCallback.Stub() {
                    @Override
                    public void onResult(Status status, boolean enabled) {
                        if (status.isSuccess()) {
                            source.setResult(enabled);
                        } else {
                            source.setException(new ApiException(status));
                        }
                    }
                });
            } catch (Exception e) {
                source.setException(e);
            }
        });
    }

    @NonNull
    @Override
    public Task<Void> setEnabled(boolean enabled) {
        return scheduleStatusTask((service, cb) -> service.setEnabled(enabled, cb));
    }

    @NonNull
    @Override
    public Task<String> getDeviceName() {
        return scheduleTask((SharingApiClient client, TaskCompletionSource<String> source) -> {
            try {
                client.getService().getDeviceName(new IStringCallback.Stub() {
                    @Override
                    public void onResult(Status status, String value) {
                        if (status.isSuccess()) {
                            source.setResult(value != null ? value : "");
                        } else {
                            source.setException(new ApiException(status));
                        }
                    }
                });
            } catch (Exception e) {
                source.setException(e);
            }
        });
    }

    @NonNull
    @Override
    public Task<Void> setDeviceName(@NonNull CharSequence deviceName) {
        return scheduleStatusTask((service, cb) -> service.setDeviceName(deviceName.toString(), cb));
    }

    @NonNull
    @Override
    public Task<Integer> getVisibility() {
        return scheduleTask((SharingApiClient client, TaskCompletionSource<Integer> source) -> {
            try {
                client.getService().getVisibility(new IIntegerCallback.Stub() {
                    @Override
                    public void onResult(Status status, int value) {
                        if (status.isSuccess()) {
                            source.setResult(value);
                        } else {
                            source.setException(new ApiException(status));
                        }
                    }
                });
            } catch (Exception e) {
                source.setException(e);
            }
        });
    }

    @NonNull
    @Override
    public Task<Void> setVisibility(int visibility) {
        return scheduleStatusTask((service, cb) -> service.setVisibility(visibility, cb));
    }

    @NonNull
    @Override
    public Task<Void> registerSendSurface(
            @NonNull TransferUpdateCallback transferCallback,
            @NonNull ShareTargetDiscoveredCallback discoveryCallback,
            int state
    ) {
        return registerSendSurface(transferCallback, discoveryCallback, state, new DiscoveryOptions.Builder().build());
    }

    @NonNull
    @Override
    public Task<Void> registerSendSurface(
            @NonNull TransferUpdateCallback transferCallback,
            @NonNull ShareTargetDiscoveredCallback discoveryCallback,
            int state,
            @NonNull DiscoveryOptions options
    ) {
        ITransferUpdateCallback.Stub transferStub = wrapTransferCallback(transferCallback);
        IShareTargetDiscoveredCallback.Stub discoveryStub = new IShareTargetDiscoveredCallback.Stub() {
            @Override
            public void onShareTargetDiscovered(ShareTarget shareTarget) {
                mainHandler.post(() -> discoveryCallback.onShareTargetDiscovered(shareTarget));
            }

            @Override
            public void onShareTargetLost(ShareTarget shareTarget) {
                mainHandler.post(() -> discoveryCallback.onShareTargetLost(shareTarget));
            }

            @Override
            public void onShareTargetUpdated(ShareTarget shareTarget) {
                mainHandler.post(() -> discoveryCallback.onShareTargetUpdated(shareTarget));
            }
        };
        return scheduleStatusTask((service, cb) ->
                service.registerSendSurface(transferStub, discoveryStub, state, options, cb));
    }

    @NonNull
    @Override
    public Task<Void> unregisterSendSurface(@NonNull TransferUpdateCallback transferCallback) {
        ITransferUpdateCallback.Stub stub = transferStubs.get(transferCallback);
        if (stub == null) {
            return Tasks.forResult(null);
        }
        return scheduleStatusTask((service, cb) -> service.unregisterSendSurface(stub, cb));
    }

    @NonNull
    @Override
    public Task<Void> registerReceiveSurface(@NonNull TransferUpdateCallback transferCallback, int state) {
        ITransferUpdateCallback.Stub transferStub = wrapTransferCallback(transferCallback);
        return scheduleStatusTask((service, cb) -> service.registerReceiveSurface(transferStub, state, cb));
    }

    @NonNull
    @Override
    public Task<Void> unregisterReceiveSurface(@NonNull TransferUpdateCallback transferCallback) {
        ITransferUpdateCallback.Stub stub = transferStubs.get(transferCallback);
        if (stub == null) {
            return Tasks.forResult(null);
        }
        return scheduleStatusTask((service, cb) -> service.unregisterReceiveSurface(stub, cb));
    }

    @NonNull
    @Override
    public Task<Void> sendPayload(@NonNull ShareTarget shareTarget, @NonNull List<Attachment> attachments) {
        List<FileAttachment> files = new ArrayList<>();
        List<TextAttachment> texts = new ArrayList<>();
        List<WifiCredentialsAttachment> wifis = new ArrayList<>();
        for (Attachment attachment : attachments) {
            if (attachment instanceof FileAttachment) {
                files.add((FileAttachment) attachment);
            } else if (attachment instanceof TextAttachment) {
                texts.add((TextAttachment) attachment);
            } else if (attachment instanceof WifiCredentialsAttachment) {
                wifis.add((WifiCredentialsAttachment) attachment);
            }
        }
        return scheduleStatusTask((service, cb) -> service.sendPayload(shareTarget, files, texts, wifis, cb));
    }

    @NonNull
    @Override
    public Task<Void> accept(@NonNull ShareTarget shareTarget) {
        return scheduleStatusTask((service, cb) -> service.accept(shareTarget, cb));
    }

    @NonNull
    @Override
    public Task<Void> reject(@NonNull ShareTarget shareTarget) {
        return scheduleStatusTask((service, cb) -> service.reject(shareTarget, cb));
    }

    @NonNull
    @Override
    public Task<Void> cancel(@NonNull ShareTarget shareTarget) {
        return scheduleStatusTask((service, cb) -> service.cancel(shareTarget, cb));
    }

    @NonNull
    public Task<String> getQrCodeUrl() {
        return scheduleTask((SharingApiClient client, TaskCompletionSource<String> source) -> {
            try {
                client.getService().getQrCodeUrl(new IStringCallback.Stub() {
                    @Override
                    public void onResult(Status status, String value) {
                        if (status.isSuccess()) {
                            source.setResult(value != null ? value : "");
                        } else {
                            source.setException(new ApiException(status));
                        }
                    }
                });
            } catch (Exception e) {
                source.setException(e);
            }
        });
    }

    @NonNull
    public Task<Void> setScannedQrCodeUrl(String qrUrl) {
        return scheduleStatusTask((service, cb) -> service.setScannedQrCodeUrl(qrUrl, cb));
    }

    @NonNull
    @Override
    public Task<Intent> getSendSurfaceIntent() {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(GMS_PACKAGE, QUICK_SHARE_ACTIVITY));
        return Tasks.forResult(intent);
    }

    private ITransferUpdateCallback.Stub wrapTransferCallback(TransferUpdateCallback callback) {
        synchronized (transferStubs) {
            ITransferUpdateCallback.Stub existing = transferStubs.get(callback);
            if (existing != null) return existing;
            ITransferUpdateCallback.Stub created = new ITransferUpdateCallback.Stub() {
                @Override
                public void onTransferUpdate(ShareTarget shareTarget, TransferMetadata transferMetadata) {
                    mainHandler.post(() -> callback.onTransferUpdate(shareTarget, transferMetadata));
                }
            };
            transferStubs.put(callback, created);
            return created;
        }
    }
}
