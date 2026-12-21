/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import androidx.annotation.NonNull;

import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.GoogleApi;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.api.internal.IStatusCallback;
import com.google.android.gms.nearby.connection.AdvertisingOptions;
import com.google.android.gms.nearby.connection.ConnectionInfo;
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback;
import com.google.android.gms.nearby.connection.ConnectionResolution;
import com.google.android.gms.nearby.connection.ConnectionsClient;
import com.google.android.gms.nearby.connection.ConnectionsOptions;
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo;
import com.google.android.gms.nearby.connection.DiscoveryOptions;
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback;
import com.google.android.gms.nearby.connection.Payload;
import com.google.android.gms.nearby.connection.PayloadCallback;
import com.google.android.gms.nearby.connection.PayloadTransferUpdate;
import com.google.android.gms.nearby.connection.internal.IConnectionLifecycleCallback;
import com.google.android.gms.nearby.connection.internal.IEndpointDiscoveryCallback;
import com.google.android.gms.nearby.connection.internal.INearbyConnectionsService;
import com.google.android.gms.nearby.connection.internal.IPayloadCallback;
import com.google.android.gms.nearby.connection.internal.ParcelablePayload;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

public class ConnectionsClientImpl extends GoogleApi<ConnectionsOptions> implements ConnectionsClient {
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public ConnectionsClientImpl(@NonNull Context context) {
        super(context, ConnectionsApiClient.API, new ConnectionsOptions(), Settings.DEFAULT_SETTINGS);
    }

    public ConnectionsClientImpl(@NonNull Activity activity) {
        super(activity, ConnectionsApiClient.API, new ConnectionsOptions(), new Settings.Builder().setLooper(activity.getMainLooper()).build());
    }

    private interface ServiceCall {
        void call(INearbyConnectionsService service, IStatusCallback callback) throws Exception;
    }

    private Task<Void> scheduleStatusTask(ServiceCall call) {
        return scheduleTask((ConnectionsApiClient client, TaskCompletionSource<Void> source) -> {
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
    public Task<Void> startAdvertising(
            @NonNull String name,
            @NonNull String serviceId,
            @NonNull ConnectionLifecycleCallback callback,
            @NonNull AdvertisingOptions options
    ) {
        return startAdvertising(name.getBytes(StandardCharsets.UTF_8), serviceId, callback, options);
    }

    @NonNull
    @Override
    public Task<Void> startAdvertising(
            @NonNull byte[] endpointInfo,
            @NonNull String serviceId,
            @NonNull ConnectionLifecycleCallback callback,
            @NonNull AdvertisingOptions options
    ) {
        IConnectionLifecycleCallback.Stub stub = wrapLifecycleCallback(callback);
        return scheduleStatusTask((service, statusCb) ->
                service.startAdvertising(endpointInfo, serviceId, options, stub, statusCb));
    }

    @Override
    public void stopAdvertising() {
        scheduleTask((ConnectionsApiClient client, TaskCompletionSource<Void> source) -> {
            try {
                client.getService().stopAdvertising();
                source.setResult(null);
            } catch (Exception e) {
                source.setException(e);
            }
        });
    }

    @NonNull
    @Override
    public Task<Void> startDiscovery(
            @NonNull String serviceId,
            @NonNull EndpointDiscoveryCallback callback,
            @NonNull DiscoveryOptions options
    ) {
        IEndpointDiscoveryCallback.Stub stub = new IEndpointDiscoveryCallback.Stub() {
            @Override
            public void onEndpointFound(String endpointId, String foundServiceId, String endpointName, byte[] endpointInfo) {
                DiscoveredEndpointInfo info = endpointInfo != null && endpointInfo.length > 0
                        ? new DiscoveredEndpointInfo(foundServiceId, endpointInfo)
                        : new DiscoveredEndpointInfo(foundServiceId, endpointName != null ? endpointName : "");
                mainHandler.post(() -> callback.onEndpointFound(endpointId, info));
            }

            @Override
            public void onEndpointLost(String endpointId) {
                mainHandler.post(() -> callback.onEndpointLost(endpointId));
            }
        };
        return scheduleStatusTask((service, statusCb) -> service.startDiscovery(serviceId, options, stub, statusCb));
    }

    @Override
    public void stopDiscovery() {
        scheduleTask((ConnectionsApiClient client, TaskCompletionSource<Void> source) -> {
            try {
                client.getService().stopDiscovery();
                source.setResult(null);
            } catch (Exception e) {
                source.setException(e);
            }
        });
    }

    @NonNull
    @Override
    public Task<Void> requestConnection(
            @NonNull String name,
            @NonNull String endpointId,
            @NonNull ConnectionLifecycleCallback callback
    ) {
        return requestConnection(name.getBytes(StandardCharsets.UTF_8), endpointId, callback);
    }

    @NonNull
    @Override
    public Task<Void> requestConnection(
            @NonNull byte[] endpointInfo,
            @NonNull String endpointId,
            @NonNull ConnectionLifecycleCallback callback
    ) {
        IConnectionLifecycleCallback.Stub stub = wrapLifecycleCallback(callback);
        return scheduleStatusTask((service, statusCb) ->
                service.requestConnection(endpointInfo, endpointId, stub, statusCb));
    }

    @NonNull
    @Override
    public Task<Void> acceptConnection(@NonNull String endpointId, @NonNull PayloadCallback callback) {
        IPayloadCallback.Stub stub = new IPayloadCallback.Stub() {
            @Override
            public void onPayloadReceived(String epId, ParcelablePayload wire) {
                Payload converted = toPublicPayload(wire);
                if (converted != null) {
                    mainHandler.post(() -> callback.onPayloadReceived(epId, converted));
                }
            }

            @Override
            public void onPayloadTransferUpdate(String epId, PayloadTransferUpdate update) {
                mainHandler.post(() -> callback.onPayloadTransferUpdate(epId, update));
            }
        };
        return scheduleStatusTask((service, statusCb) -> service.acceptConnection(endpointId, stub, statusCb));
    }

    @NonNull
    @Override
    public Task<Void> rejectConnection(@NonNull String endpointId) {
        return scheduleStatusTask((service, statusCb) -> service.rejectConnection(endpointId, statusCb));
    }

    @NonNull
    @Override
    public Task<Void> sendPayload(@NonNull String endpointId, @NonNull Payload payload) {
        return sendPayload(Collections.singletonList(endpointId), payload);
    }

    @NonNull
    @Override
    public Task<Void> sendPayload(@NonNull List<String> endpointIds, @NonNull Payload payload) {
        return scheduleStatusTask((service, statusCb) -> {
            ParcelablePayload wire = toParcelablePayload(payload);
            try {
                service.sendPayload(endpointIds, wire, statusCb);
            } finally {
                if (wire.filePfd != null) {
                    try {
                        wire.filePfd.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        });
    }

    @NonNull
    @Override
    public Task<Void> cancelPayload(long payloadId) {
        return scheduleStatusTask((service, statusCb) -> service.cancelPayload(payloadId, statusCb));
    }

    @Override
    public void disconnectFromEndpoint(@NonNull String endpointId) {
        scheduleTask((ConnectionsApiClient client, TaskCompletionSource<Void> source) -> {
            try {
                client.getService().disconnectFromEndpoint(endpointId);
                source.setResult(null);
            } catch (Exception e) {
                source.setException(e);
            }
        });
    }

    @Override
    public void stopAllEndpoints() {
        scheduleTask((ConnectionsApiClient client, TaskCompletionSource<Void> source) -> {
            try {
                client.getService().stopAllEndpoints();
                source.setResult(null);
            } catch (Exception e) {
                source.setException(e);
            }
        });
    }

    private IConnectionLifecycleCallback.Stub wrapLifecycleCallback(ConnectionLifecycleCallback callback) {
        return new IConnectionLifecycleCallback.Stub() {
            @Override
            public void onConnectionInitiated(
                    String endpointId,
                    String endpointName,
                    String authDigits,
                    String authToken,
                    byte[] rawAuthToken,
                    boolean isIncoming,
                    boolean isVerified,
                    byte[] endpointInfo
            ) {
                ConnectionInfo info = new ConnectionInfo(
                        endpointName != null ? endpointName : "",
                        authDigits != null ? authDigits : "",
                        authToken != null ? authToken : "",
                        rawAuthToken != null ? rawAuthToken : new byte[0],
                        isIncoming,
                        isVerified,
                        endpointInfo != null ? endpointInfo : new byte[0]
                );
                mainHandler.post(() -> callback.onConnectionInitiated(endpointId, info));
            }

            @Override
            public void onConnectionResult(String endpointId, Status status) {
                mainHandler.post(() -> callback.onConnectionResult(endpointId, new ConnectionResolution(status)));
            }

            @Override
            public void onDisconnected(String endpointId) {
                mainHandler.post(() -> callback.onDisconnected(endpointId));
            }
        };
    }

    private static ParcelablePayload toParcelablePayload(Payload payload) throws IOException {
        switch (payload.getType()) {
            case Payload.Type.BYTES:
                return new ParcelablePayload(
                        payload.getId(),
                        Payload.Type.BYTES,
                        payload.asBytes(),
                        null,
                        null,
                        payload.asBytes() != null ? payload.asBytes().length : 0L,
                        payload.getOffset(),
                        payload.isSensitive()
                );
            case Payload.Type.FILE: {
                Payload.File file = payload.asFile();
                ParcelFileDescriptor pfd = file != null ? file.asParcelFileDescriptor() : null;
                ParcelFileDescriptor dup = pfd != null ? pfd.dup() : null;
                String name = file != null && file.asJavaFile() != null ? file.asJavaFile().getName() : null;
                long size = file != null ? file.getSize() : 0L;
                return new ParcelablePayload(
                        payload.getId(),
                        Payload.Type.FILE,
                        null,
                        dup,
                        name,
                        size,
                        payload.getOffset(),
                        payload.isSensitive()
                );
            }
            case Payload.Type.STREAM: {
                Payload.Stream stream = payload.asStream();
                ParcelFileDescriptor pfd = stream != null ? stream.asParcelFileDescriptor() : null;
                ParcelFileDescriptor readEnd;
                if (pfd != null) {
                    readEnd = pfd.dup();
                } else if (stream != null) {
                    ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                    readEnd = pipe[0];
                    ParcelFileDescriptor writeEnd = pipe[1];
                    InputStream in = stream.asInputStream();
                    Thread pump = new Thread(() -> {
                        try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(writeEnd)) {
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = in.read(buf)) != -1) {
                                out.write(buf, 0, n);
                            }
                            out.flush();
                        } catch (IOException ignored) {
                        }
                    }, "NearbyStreamPump-" + payload.getId());
                    pump.setDaemon(true);
                    pump.start();
                } else {
                    readEnd = null;
                }
                return new ParcelablePayload(
                        payload.getId(),
                        Payload.Type.STREAM,
                        null,
                        readEnd,
                        null,
                        -1L,
                        payload.getOffset(),
                        payload.isSensitive()
                );
            }
            default:
                throw new IllegalArgumentException("Unsupported payload type: " + payload.getType());
        }
    }

    private static Payload toPublicPayload(ParcelablePayload wire) {
        switch (wire.type) {
            case Payload.Type.BYTES:
                return wire.bytes != null ? Payload.fromBytes(wire.bytes, wire.id) : null;
            case Payload.Type.FILE:
                return wire.filePfd != null ? Payload.fromFile(wire.filePfd, wire.id) : null;
            case Payload.Type.STREAM:
                return wire.filePfd != null ? Payload.fromStream(wire.filePfd, wire.id) : null;
            default:
                return null;
        }
    }
}
