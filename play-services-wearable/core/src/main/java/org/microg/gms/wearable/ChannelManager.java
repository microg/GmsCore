/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.ChannelEventParcelable;
import com.google.android.gms.wearable.internal.ChannelParcelable;
import com.google.android.gms.wearable.internal.ChannelReceiveFileResponse;
import com.google.android.gms.wearable.internal.ChannelSendFileResponse;
import com.google.android.gms.wearable.internal.CloseChannelResponse;
import com.google.android.gms.wearable.internal.GetChannelInputStreamResponse;
import com.google.android.gms.wearable.internal.GetChannelOutputStreamResponse;
import com.google.android.gms.wearable.internal.IChannelStreamCallbacks;
import com.google.android.gms.wearable.internal.IWearableCallbacks;
import com.google.android.gms.wearable.internal.OpenChannelResponse;

import org.microg.gms.common.PackageUtils;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.ChannelControlRequest;
import org.microg.wearable.proto.ChannelDataAckRequest;
import org.microg.wearable.proto.ChannelDataHeader;
import org.microg.wearable.proto.ChannelDataRequest;
import org.microg.wearable.proto.ChannelRequest;
import org.microg.wearable.proto.Request;
import org.microg.wearable.proto.RootMessage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import okio.ByteString;

public class ChannelManager {
    private static final String TAG = "GmsWearChannel";

    public static final int EVENT_CHANNEL_OPENED = 1;
    public static final int EVENT_CHANNEL_CLOSED = 2;
    public static final int EVENT_INPUT_CLOSED = 3;
    public static final int EVENT_OUTPUT_CLOSED = 4;

    public static final int CLOSE_REASON_NORMAL = 0;
    public static final int CLOSE_REASON_DISCONNECTED = 1;
    public static final int CLOSE_REASON_REMOTE_CLOSE = 2;
    public static final int CLOSE_REASON_LOCAL_CLOSE = 3;

    public static final int MAX_CHANNELS_PER_PEER = 8;
    public static final long OPEN_TIMEOUT_MS = 15_000L;
    private static final int STREAM_CHUNK_BYTES = 16 * 1024;
    private static final int CHANNEL_PROTOCOL_VERSION = 2;

    private final WearableImpl wearable;
    private final Handler timeoutHandler;
    private final ExecutorService ioExecutor = Executors.newCachedThreadPool();
    private final AtomicLong nextChannelId = new AtomicLong(1L);
    private final AtomicInteger nextRequestSeq = new AtomicInteger(1);

    private final Object lock = new Object();
    private final Map<String, ChannelState> channelsByToken = new HashMap<>();
    private final Map<ChannelKey, ChannelState> channelsByKey = new HashMap<>();

    public ChannelManager(WearableImpl wearable) {
        this.wearable = wearable;
        this.timeoutHandler = new Handler(Looper.getMainLooper());
    }

    public static String buildToken(String peerNodeId, long channelId, boolean localIsOperator) {
        return "ch:" + peerNodeId + ":" + channelId + ":" + (localIsOperator ? "1" : "0");
    }

    public void openChannel(String packageName, String targetNodeId, String path, IWearableCallbacks callbacks) {
        if (targetNodeId == null || targetNodeId.isEmpty() || path == null || path.isEmpty()) {
            deliverOpenResponse(callbacks, CommonStatusCodes.DEVELOPER_ERROR, null);
            return;
        }
        WearableConnection connection = wearable.getActiveConnection(targetNodeId);
        if (connection == null) {
            deliverOpenResponse(callbacks, WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, null);
            return;
        }

        String sigDigest = safeSignatureDigest(packageName);
        long channelId = nextChannelId.getAndIncrement();
        String token = buildToken(targetNodeId, channelId, true);
        ChannelKey key = new ChannelKey(targetNodeId, channelId, true);

        ChannelState state = new ChannelState(token, key, packageName, sigDigest, targetNodeId, path, true);
        state.pendingOpenCallback = callbacks;

        synchronized (lock) {
            if (countChannelsForPeerLocked(targetNodeId) >= MAX_CHANNELS_PER_PEER) {
                deliverOpenResponse(callbacks, CommonStatusCodes.ERROR, null);
                return;
            }
            channelsByToken.put(token, state);
            channelsByKey.put(key, state);
        }

        Runnable timeoutTask = () -> {
            IWearableCallbacks timedOutCb = null;
            synchronized (lock) {
                if (!state.openAcknowledged && !state.closed) {
                    state.closed = true;
                    timedOutCb = state.pendingOpenCallback;
                    state.pendingOpenCallback = null;
                    channelsByToken.remove(state.token);
                    channelsByKey.remove(state.key);
                }
            }
            if (timedOutCb != null) {
                deliverOpenResponse(timedOutCb, CommonStatusCodes.TIMEOUT, null);
            }
        };
        state.openTimeoutRunnable = timeoutTask;
        timeoutHandler.postDelayed(timeoutTask, OPEN_TIMEOUT_MS);

        ChannelControlRequest control = new ChannelControlRequest.Builder()
                .type(ChannelControlRequest.Type.CHANNEL_CONTROL_OPEN.getValue())
                .channelId(channelId)
                .fromChannelOperator(true)
                .packageName(packageName)
                .signatureDigest(sigDigest)
                .path(path)
                .isReliable(true)
                .build();

        if (!sendChannelProto(connection, targetNodeId, packageName, sigDigest, path,
                new ChannelRequest.Builder()
                        .channelControlRequest(control)
                        .version(CHANNEL_PROTOCOL_VERSION)
                        .origin(1)
                        .build())) {
            timeoutHandler.removeCallbacks(timeoutTask);
            synchronized (lock) {
                channelsByToken.remove(token);
                channelsByKey.remove(key);
                state.closed = true;
                state.pendingOpenCallback = null;
            }
            deliverOpenResponse(callbacks, WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, null);
        }
    }

    public void closeChannel(String packageName, String token, int errorCode, IWearableCallbacks callbacks) {
        ChannelState state;
        synchronized (lock) {
            state = channelsByToken.get(token);
            if (state == null || !state.packageName.equals(packageName)) {
                deliverCloseResponse(callbacks, WearableStatusCodes.INVALID_TARGET_NODE);
                return;
            }
            if (state.closed) {
                deliverCloseResponse(callbacks, CommonStatusCodes.SUCCESS);
                return;
            }
            state.closed = true;
            channelsByToken.remove(token);
            channelsByKey.remove(state.key);
        }

        if (state.openTimeoutRunnable != null) {
            timeoutHandler.removeCallbacks(state.openTimeoutRunnable);
        }
        state.closeStreams();

        WearableConnection connection = wearable.getActiveConnection(state.peerNodeId);
        if (connection != null) {
            ChannelControlRequest closeCtrl = new ChannelControlRequest.Builder()
                    .type(ChannelControlRequest.Type.CHANNEL_CONTROL_CLOSE.getValue())
                    .channelId(state.key.channelId)
                    .fromChannelOperator(state.localIsOperator)
                    .packageName(state.packageName)
                    .signatureDigest(state.signatureDigest)
                    .path(state.path)
                    .closeErrorCode(errorCode)
                    .build();
            sendChannelProto(connection, state.peerNodeId, state.packageName, state.signatureDigest, state.path,
                    new ChannelRequest.Builder()
                            .channelControlRequest(closeCtrl)
                            .version(CHANNEL_PROTOCOL_VERSION)
                            .origin(1)
                            .build());
        }

        notifyChannelEvent(state, EVENT_CHANNEL_CLOSED, CLOSE_REASON_LOCAL_CLOSE, errorCode);
        deliverCloseResponse(callbacks, CommonStatusCodes.SUCCESS);
    }

    public void getChannelInputStream(String packageName, String token, IChannelStreamCallbacks streamCallbacks, IWearableCallbacks callbacks) {
        ChannelState state = getOpenChannelForPackage(packageName, token);
        if (state == null) {
            deliverInputStreamResponse(callbacks, WearableStatusCodes.INVALID_TARGET_NODE, null);
            return;
        }
        try {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            synchronized (state.streamLock) {
                if (state.closed) {
                    closeQuietly(pipe[0]);
                    closeQuietly(pipe[1]);
                    deliverInputStreamResponse(callbacks, WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, null);
                    return;
                }
                state.inputStreamCallbacks = streamCallbacks;
                state.inboundPipeWrite = pipe[1];
                state.inboundOutputStream = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]);
                for (byte[] buffered : state.bufferedInboundChunks) {
                    state.inboundOutputStream.write(buffered);
                }
                state.bufferedInboundChunks.clear();
                if (state.inboundEof) {
                    state.inboundOutputStream.flush();
                    closeQuietly(state.inboundOutputStream);
                    state.inboundOutputStream = null;
                    state.inboundPipeWrite = null;
                }
            }
            deliverInputStreamResponse(callbacks, CommonStatusCodes.SUCCESS, pipe[0]);
        } catch (IOException e) {
            Log.w(TAG, "Failed to create channel input pipe", e);
            deliverInputStreamResponse(callbacks, CommonStatusCodes.INTERNAL_ERROR, null);
        }
    }

    public void getChannelOutputStream(String packageName, String token, IChannelStreamCallbacks streamCallbacks, IWearableCallbacks callbacks) {
        ChannelState state = getOpenChannelForPackage(packageName, token);
        if (state == null) {
            deliverOutputStreamResponse(callbacks, WearableStatusCodes.INVALID_TARGET_NODE, null);
            return;
        }
        try {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            synchronized (state.streamLock) {
                if (state.closed) {
                    closeQuietly(pipe[0]);
                    closeQuietly(pipe[1]);
                    deliverOutputStreamResponse(callbacks, WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, null);
                    return;
                }
                state.outputStreamCallbacks = streamCallbacks;
                state.outboundPipeRead = pipe[0];
            }
            deliverOutputStreamResponse(callbacks, CommonStatusCodes.SUCCESS, pipe[1]);
            startOutboundPump(state, pipe[0], 0L, -1L, null);
        } catch (IOException e) {
            Log.w(TAG, "Failed to create channel output pipe", e);
            deliverOutputStreamResponse(callbacks, CommonStatusCodes.INTERNAL_ERROR, null);
        }
    }

    public void writeChannelInputToFd(String packageName, String token, ParcelFileDescriptor fd, IWearableCallbacks callbacks) {
        ChannelState state = getOpenChannelForPackage(packageName, token);
        if (state == null || fd == null) {
            closeQuietly(fd);
            deliverReceiveFileResponse(callbacks, WearableStatusCodes.INVALID_TARGET_NODE);
            return;
        }
        try {
            synchronized (state.streamLock) {
                state.inboundPipeWrite = fd;
                state.inboundOutputStream = new ParcelFileDescriptor.AutoCloseOutputStream(fd);
                for (byte[] buffered : state.bufferedInboundChunks) {
                    state.inboundOutputStream.write(buffered);
                }
                state.bufferedInboundChunks.clear();
                if (state.inboundEof) {
                    state.inboundOutputStream.flush();
                    closeQuietly(state.inboundOutputStream);
                    state.inboundOutputStream = null;
                    state.inboundPipeWrite = null;
                }
            }
            deliverReceiveFileResponse(callbacks, CommonStatusCodes.SUCCESS);
        } catch (IOException e) {
            Log.w(TAG, "Failed attaching receive file descriptor", e);
            closeQuietly(fd);
            deliverReceiveFileResponse(callbacks, CommonStatusCodes.INTERNAL_ERROR);
        }
    }

    public void readChannelOutputFromFd(String packageName, String token, ParcelFileDescriptor fd, long startOffset, long length, IWearableCallbacks callbacks) {
        ChannelState state = getOpenChannelForPackage(packageName, token);
        if (state == null || fd == null) {
            closeQuietly(fd);
            deliverSendFileResponse(callbacks, WearableStatusCodes.INVALID_TARGET_NODE);
            return;
        }
        startOutboundPump(state, fd, Math.max(0L, startOffset), length, callbacks);
    }

    public void notifyChannelFlushed(String packageName, String token, IWearableCallbacks callbacks) {
        ChannelState state = getOpenChannelForPackage(packageName, token);
        if (callbacks == null) return;
        try {
            if (state == null) {
                callbacks.onStatus(new Status(WearableStatusCodes.INVALID_TARGET_NODE));
            } else {
                callbacks.onStatus(Status.SUCCESS);
            }
        } catch (RemoteException ignored) {
        }
    }

    public void handleChannelRequest(String peerNodeId, Request outerRequest) {
        if (outerRequest == null || outerRequest.request == null || peerNodeId == null) return;
        ChannelRequest inner = outerRequest.request;
        if (inner.channelControlRequest != null) {
            handleControlRequest(peerNodeId, outerRequest, inner.channelControlRequest);
        } else if (inner.channelDataRequest != null) {
            handleDataRequest(peerNodeId, inner.channelDataRequest);
        } else if (inner.channelDataAckRequest != null) {
            handleDataAckRequest(peerNodeId, inner.channelDataAckRequest);
        }
    }

    private void handleControlRequest(String peerNodeId, Request outerRequest, ChannelControlRequest control) {
        int type = control.type != null ? control.type : 0;
        long channelId = control.channelId != null ? control.channelId : 0L;
        boolean fromOperator = control.fromChannelOperator != null && control.fromChannelOperator;
        // If remote says fromChannelOperator == true, then local is NOT operator (false), and vice versa.
        boolean localIsOperator = !fromOperator;
        ChannelKey key = new ChannelKey(peerNodeId, channelId, localIsOperator);

        if (type == ChannelControlRequest.Type.CHANNEL_CONTROL_OPEN.getValue()) {
            String pkg = control.packageName != null ? control.packageName : outerRequest.packageName;
            String sig = control.signatureDigest != null ? control.signatureDigest : outerRequest.signatureDigest;
            String path = control.path != null ? control.path : outerRequest.path;
            if (pkg == null || path == null) return;

            String token = buildToken(peerNodeId, channelId, false);
            ChannelState state = new ChannelState(token, key, pkg, sig, peerNodeId, path, false);
            state.openAcknowledged = true;

            synchronized (lock) {
                if (countChannelsForPeerLocked(peerNodeId) >= MAX_CHANNELS_PER_PEER) {
                    Log.w(TAG, "Rejecting inbound channel open: limit reached for " + peerNodeId);
                    sendCloseToPeer(peerNodeId, channelId, false, pkg, sig, path, CommonStatusCodes.ERROR);
                    return;
                }
                channelsByToken.put(token, state);
                channelsByKey.put(key, state);
            }

            WearableConnection connection = wearable.getActiveConnection(peerNodeId);
            if (connection != null) {
                ChannelControlRequest ack = new ChannelControlRequest.Builder()
                        .type(ChannelControlRequest.Type.CHANNEL_CONTROL_OPEN_ACK.getValue())
                        .channelId(channelId)
                        .fromChannelOperator(false)
                        .packageName(pkg)
                        .signatureDigest(sig)
                        .path(path)
                        .build();
                sendChannelProto(connection, peerNodeId, pkg, sig, path,
                        new ChannelRequest.Builder()
                                .channelControlRequest(ack)
                                .version(CHANNEL_PROTOCOL_VERSION)
                                .origin(1)
                                .build());
            }
            notifyChannelEvent(state, EVENT_CHANNEL_OPENED, CLOSE_REASON_NORMAL, 0);
        } else if (type == ChannelControlRequest.Type.CHANNEL_CONTROL_OPEN_ACK.getValue()) {
            ChannelState state;
            IWearableCallbacks openCb = null;
            synchronized (lock) {
                state = channelsByKey.get(key);
                if (state != null && !state.closed) {
                    state.openAcknowledged = true;
                    openCb = state.pendingOpenCallback;
                    state.pendingOpenCallback = null;
                }
            }
            if (state != null && state.openTimeoutRunnable != null) {
                timeoutHandler.removeCallbacks(state.openTimeoutRunnable);
            }
            if (openCb != null) {
                deliverOpenResponse(openCb, CommonStatusCodes.SUCCESS,
                        new ChannelParcelable(state.token, state.peerNodeId, state.path));
            }
        } else if (type == ChannelControlRequest.Type.CHANNEL_CONTROL_CLOSE.getValue()) {
            ChannelState state;
            IWearableCallbacks openCb = null;
            synchronized (lock) {
                state = channelsByKey.remove(key);
                if (state != null) {
                    channelsByToken.remove(state.token);
                    state.closed = true;
                    openCb = state.pendingOpenCallback;
                    state.pendingOpenCallback = null;
                }
            }
            if (state != null) {
                if (state.openTimeoutRunnable != null) {
                    timeoutHandler.removeCallbacks(state.openTimeoutRunnable);
                }
                int closeError = control.closeErrorCode != null ? control.closeErrorCode : 0;
                state.notifyStreamCallbacksClosed(CLOSE_REASON_REMOTE_CLOSE, closeError);
                state.closeStreams();
                if (openCb != null) {
                    deliverOpenResponse(openCb, CommonStatusCodes.CANCELED, null);
                }
                notifyChannelEvent(state, EVENT_CHANNEL_CLOSED, CLOSE_REASON_REMOTE_CLOSE, closeError);
            }
        }
    }

    private void handleDataRequest(String peerNodeId, ChannelDataRequest dataRequest) {
        ChannelDataHeader header = dataRequest.header;
        if (header == null || header.channelId == null) return;
        boolean fromOperator = header.fromChannelOperator != null && header.fromChannelOperator;
        ChannelKey key = new ChannelKey(peerNodeId, header.channelId, !fromOperator);

        ChannelState state;
        synchronized (lock) {
            state = channelsByKey.get(key);
        }
        if (state == null || state.closed) return;

        byte[] payload = dataRequest.payload != null ? dataRequest.payload.toByteArray() : new byte[0];
        boolean isFinal = dataRequest.finalMessage != null && dataRequest.finalMessage;

        synchronized (state.streamLock) {
            if (state.inboundOutputStream != null) {
                try {
                    if (payload.length > 0) {
                        state.inboundOutputStream.write(payload);
                        state.inboundOutputStream.flush();
                    }
                    if (isFinal) {
                        state.inboundEof = true;
                        closeQuietly(state.inboundOutputStream);
                        state.inboundOutputStream = null;
                        state.inboundPipeWrite = null;
                    }
                } catch (IOException e) {
                    Log.w(TAG, "Error writing inbound channel bytes", e);
                    closeQuietly(state.inboundOutputStream);
                    state.inboundOutputStream = null;
                    state.inboundPipeWrite = null;
                }
            } else {
                if (payload.length > 0 && state.bufferedInboundBytes + payload.length <= 2 * 1024 * 1024) {
                    state.bufferedInboundChunks.add(payload);
                    state.bufferedInboundBytes += payload.length;
                }
                if (isFinal) {
                    state.inboundEof = true;
                }
            }
        }

        // Send flow-control ack back to peer
        WearableConnection connection = wearable.getActiveConnection(peerNodeId);
        if (connection != null) {
            ChannelDataHeader ackHeader = new ChannelDataHeader.Builder()
                    .channelId(header.channelId)
                    .fromChannelOperator(state.localIsOperator)
                    .requestId(header.requestId)
                    .build();
            ChannelDataAckRequest ack = new ChannelDataAckRequest.Builder()
                    .header(ackHeader)
                    .finalMessage(isFinal)
                    .build();
            sendChannelProto(connection, peerNodeId, state.packageName, state.signatureDigest, state.path,
                    new ChannelRequest.Builder()
                            .channelDataAckRequest(ack)
                            .version(CHANNEL_PROTOCOL_VERSION)
                            .origin(1)
                            .build());
        }

        if (isFinal) {
            notifyChannelEvent(state, EVENT_INPUT_CLOSED, CLOSE_REASON_NORMAL, 0);
        }
    }

    private void handleDataAckRequest(String peerNodeId, ChannelDataAckRequest ack) {
        ChannelDataHeader header = ack.header;
        if (header == null || header.channelId == null) return;
        boolean fromOperator = header.fromChannelOperator != null && header.fromChannelOperator;
        ChannelKey key = new ChannelKey(peerNodeId, header.channelId, !fromOperator);
        ChannelState state;
        synchronized (lock) {
            state = channelsByKey.get(key);
        }
        if (state == null) return;
        synchronized (state.ackLock) {
            if (header.requestId != null && header.requestId > state.lastAckedRequestId) {
                state.lastAckedRequestId = header.requestId;
            }
            state.ackLock.notifyAll();
        }
    }

    public void onPeerDisconnected(String peerNodeId) {
        if (peerNodeId == null) return;
        List<ChannelState> affected = new ArrayList<>();
        synchronized (lock) {
            List<String> tokensToRemove = new ArrayList<>();
            for (ChannelState state : channelsByToken.values()) {
                if (peerNodeId.equals(state.peerNodeId)) {
                    tokensToRemove.add(state.token);
                    affected.add(state);
                }
            }
            for (String token : tokensToRemove) {
                ChannelState removed = channelsByToken.remove(token);
                if (removed != null) {
                    channelsByKey.remove(removed.key);
                    removed.closed = true;
                }
            }
        }
        for (ChannelState state : affected) {
            if (state.openTimeoutRunnable != null) {
                timeoutHandler.removeCallbacks(state.openTimeoutRunnable);
            }
            IWearableCallbacks pendingOpen = state.pendingOpenCallback;
            state.pendingOpenCallback = null;
            if (pendingOpen != null) {
                deliverOpenResponse(pendingOpen, WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, null);
            }
            state.notifyStreamCallbacksClosed(CLOSE_REASON_DISCONNECTED, 0);
            state.closeStreams();
            notifyChannelEvent(state, EVENT_CHANNEL_CLOSED, CLOSE_REASON_DISCONNECTED, 0);
        }
    }

    public void shutdown() {
        List<ChannelState> all;
        synchronized (lock) {
            all = new ArrayList<>(channelsByToken.values());
            channelsByToken.clear();
            channelsByKey.clear();
        }
        for (ChannelState state : all) {
            state.closed = true;
            if (state.openTimeoutRunnable != null) {
                timeoutHandler.removeCallbacks(state.openTimeoutRunnable);
            }
            state.closeStreams();
        }
        ioExecutor.shutdownNow();
    }

    private void startOutboundPump(
            ChannelState state,
            ParcelFileDescriptor readFd,
            long startOffset,
            long maxLength,
            IWearableCallbacks sendFileCallback
    ) {
        ioExecutor.execute(() -> {
            int statusCode = CommonStatusCodes.SUCCESS;
            try (InputStream is = new ParcelFileDescriptor.AutoCloseInputStream(readFd)) {
                if (startOffset > 0L) {
                    long remainingSkip = startOffset;
                    while (remainingSkip > 0L) {
                        long skipped = is.skip(remainingSkip);
                        if (skipped <= 0L) break;
                        remainingSkip -= skipped;
                    }
                }
                byte[] buffer = new byte[STREAM_CHUNK_BYTES];
                long totalSent = 0L;
                while (!state.closed) {
                    int toRead = buffer.length;
                    if (maxLength >= 0L) {
                        long remaining = maxLength - totalSent;
                        if (remaining <= 0L) break;
                        toRead = (int) Math.min(toRead, remaining);
                    }
                    int read = is.read(buffer, 0, toRead);
                    if (read < 0) break;
                    if (read == 0) continue;

                    WearableConnection connection = wearable.getActiveConnection(state.peerNodeId);
                    if (connection == null) {
                        statusCode = WearableStatusCodes.TARGET_NODE_NOT_CONNECTED;
                        break;
                    }
                    long reqId = state.nextDataRequestId.getAndIncrement();
                    ChannelDataHeader header = new ChannelDataHeader.Builder()
                            .channelId(state.key.channelId)
                            .fromChannelOperator(state.localIsOperator)
                            .requestId(reqId)
                            .build();
                    ChannelDataRequest chunk = new ChannelDataRequest.Builder()
                            .header(header)
                            .payload(ByteString.of(buffer, 0, read))
                            .finalMessage(false)
                            .build();
                    if (!sendChannelProto(connection, state.peerNodeId, state.packageName, state.signatureDigest, state.path,
                            new ChannelRequest.Builder()
                                    .channelDataRequest(chunk)
                                    .version(CHANNEL_PROTOCOL_VERSION)
                                    .origin(1)
                                    .build())) {
                        statusCode = WearableStatusCodes.TARGET_NODE_NOT_CONNECTED;
                        break;
                    }
                    totalSent += read;
                    waitForFlowControlWindow(state, reqId);
                }

                // Send EOF marker
                if (statusCode == CommonStatusCodes.SUCCESS && !state.closed) {
                    WearableConnection connection = wearable.getActiveConnection(state.peerNodeId);
                    if (connection != null) {
                        long eofReqId = state.nextDataRequestId.getAndIncrement();
                        ChannelDataHeader header = new ChannelDataHeader.Builder()
                                .channelId(state.key.channelId)
                                .fromChannelOperator(state.localIsOperator)
                                .requestId(eofReqId)
                                .build();
                        ChannelDataRequest eof = new ChannelDataRequest.Builder()
                                .header(header)
                                .payload(ByteString.EMPTY)
                                .finalMessage(true)
                                .build();
                        sendChannelProto(connection, state.peerNodeId, state.packageName, state.signatureDigest, state.path,
                                new ChannelRequest.Builder()
                                        .channelDataRequest(eof)
                                        .version(CHANNEL_PROTOCOL_VERSION)
                                        .origin(1)
                                        .build());
                    }
                    notifyChannelEvent(state, EVENT_OUTPUT_CLOSED, CLOSE_REASON_NORMAL, 0);
                }
            } catch (IOException e) {
                Log.w(TAG, "Outbound channel stream error", e);
                statusCode = CommonStatusCodes.INTERNAL_ERROR;
            } finally {
                if (sendFileCallback != null) {
                    deliverSendFileResponse(sendFileCallback, statusCode);
                }
            }
        });
    }

    private void waitForFlowControlWindow(ChannelState state, long sentRequestId) {
        // Allow up to 4 in-flight chunks before waiting briefly for peer acks.
        synchronized (state.ackLock) {
            long deadline = System.currentTimeMillis() + 2_000L;
            while (!state.closed && sentRequestId - state.lastAckedRequestId > 4L) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0L) break;
                try {
                    state.ackLock.wait(remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private void sendCloseToPeer(String peerNodeId, long channelId, boolean fromOperator, String pkg, String sig, String path, int errorCode) {
        WearableConnection connection = wearable.getActiveConnection(peerNodeId);
        if (connection == null) return;
        ChannelControlRequest closeCtrl = new ChannelControlRequest.Builder()
                .type(ChannelControlRequest.Type.CHANNEL_CONTROL_CLOSE.getValue())
                .channelId(channelId)
                .fromChannelOperator(fromOperator)
                .packageName(pkg)
                .signatureDigest(sig)
                .path(path)
                .closeErrorCode(errorCode)
                .build();
        sendChannelProto(connection, peerNodeId, pkg, sig, path,
                new ChannelRequest.Builder()
                        .channelControlRequest(closeCtrl)
                        .version(CHANNEL_PROTOCOL_VERSION)
                        .origin(1)
                        .build());
    }

    private boolean sendChannelProto(
            WearableConnection connection,
            String targetNodeId,
            String packageName,
            String signatureDigest,
            String path,
            ChannelRequest channelRequest
    ) {
        try {
            Request outer = new Request.Builder()
                    .requestId(nextRequestSeq.getAndIncrement())
                    .packageName(packageName)
                    .signatureDigest(signatureDigest)
                    .targetNodeId(targetNodeId)
                    .sourceNodeId(wearable.getLocalNodeId())
                    .path(path)
                    .request(channelRequest)
                    .generation(1)
                    .build();
            connection.writeMessage(new RootMessage.Builder().channelRequest(outer).build());
            return true;
        } catch (IOException e) {
            Log.w(TAG, "Failed writing channel message to " + targetNodeId, e);
            return false;
        }
    }

    private ChannelState getOpenChannelForPackage(String packageName, String token) {
        if (token == null || packageName == null) return null;
        synchronized (lock) {
            ChannelState state = channelsByToken.get(token);
            if (state == null || state.closed || !packageName.equals(state.packageName)) {
                return null;
            }
            return state;
        }
    }

    private int countChannelsForPeerLocked(String peerNodeId) {
        int count = 0;
        for (ChannelState s : channelsByToken.values()) {
            if (!s.closed && peerNodeId.equals(s.peerNodeId)) {
                count++;
            }
        }
        return count;
    }

    private void notifyChannelEvent(ChannelState state, int eventType, int closeReason, int appErrorCode) {
        ChannelEventParcelable event = new ChannelEventParcelable();
        event.channel = new ChannelParcelable(state.token, state.peerNodeId, state.path);
        event.eventType = eventType;
        event.closeReason = closeReason;
        event.appSpecificErrorCode = appErrorCode;
        wearable.sendChannelEvent(state.packageName, state.token, state.path, event);
    }

    private String safeSignatureDigest(String packageName) {
        try {
            return PackageUtils.firstSignatureDigest(wearable.getContext(), packageName);
        } catch (Exception e) {
            return "";
        }
    }

    private void deliverOpenResponse(IWearableCallbacks callbacks, int statusCode, ChannelParcelable channel) {
        if (callbacks == null) return;
        try {
            callbacks.onOpenChannelResponse(new OpenChannelResponse(statusCode, channel));
        } catch (RemoteException ignored) {
        }
    }

    private void deliverCloseResponse(IWearableCallbacks callbacks, int statusCode) {
        if (callbacks == null) return;
        try {
            callbacks.onCloseChannelResponse(new CloseChannelResponse(statusCode));
        } catch (RemoteException ignored) {
        }
    }

    private void deliverInputStreamResponse(IWearableCallbacks callbacks, int statusCode, ParcelFileDescriptor pfd) {
        if (callbacks == null) {
            closeQuietly(pfd);
            return;
        }
        try {
            callbacks.onGetChannelInputStreamResponse(new GetChannelInputStreamResponse(statusCode, pfd));
        } catch (RemoteException ignored) {
        } finally {
            closeQuietly(pfd);
        }
    }

    private void deliverOutputStreamResponse(IWearableCallbacks callbacks, int statusCode, ParcelFileDescriptor pfd) {
        if (callbacks == null) {
            closeQuietly(pfd);
            return;
        }
        try {
            callbacks.onGetChannelOutputStreamResponse(new GetChannelOutputStreamResponse(statusCode, pfd, true));
        } catch (RemoteException ignored) {
        } finally {
            closeQuietly(pfd);
        }
    }

    private void deliverReceiveFileResponse(IWearableCallbacks callbacks, int statusCode) {
        if (callbacks == null) return;
        try {
            callbacks.onChannelReceiveFileResponse(new ChannelReceiveFileResponse(statusCode));
        } catch (RemoteException ignored) {
        }
    }

    private void deliverSendFileResponse(IWearableCallbacks callbacks, int statusCode) {
        if (callbacks == null) return;
        try {
            callbacks.onChannelSendFileResponse(new ChannelSendFileResponse(statusCode));
        } catch (RemoteException ignored) {
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static final class ChannelKey {
        final String peerNodeId;
        final long channelId;
        final boolean localIsOperator;

        ChannelKey(String peerNodeId, long channelId, boolean localIsOperator) {
            this.peerNodeId = peerNodeId;
            this.channelId = channelId;
            this.localIsOperator = localIsOperator;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ChannelKey)) return false;
            ChannelKey other = (ChannelKey) o;
            return channelId == other.channelId
                    && localIsOperator == other.localIsOperator
                    && peerNodeId.equals(other.peerNodeId);
        }

        @Override
        public int hashCode() {
            int result = peerNodeId.hashCode();
            result = 31 * result + (int) (channelId ^ (channelId >>> 32));
            result = 31 * result + (localIsOperator ? 1 : 0);
            return result;
        }
    }

    private static final class ChannelState {
        final String token;
        final ChannelKey key;
        final String packageName;
        final String signatureDigest;
        final String peerNodeId;
        final String path;
        final boolean localIsOperator;

        final Object streamLock = new Object();
        final Object ackLock = new Object();
        final AtomicLong nextDataRequestId = new AtomicLong(1L);
        final List<byte[]> bufferedInboundChunks = new ArrayList<>();

        volatile boolean openAcknowledged;
        volatile boolean closed;
        volatile long lastAckedRequestId;
        int bufferedInboundBytes;
        boolean inboundEof;

        IWearableCallbacks pendingOpenCallback;
        Runnable openTimeoutRunnable;
        IChannelStreamCallbacks inputStreamCallbacks;
        IChannelStreamCallbacks outputStreamCallbacks;
        ParcelFileDescriptor inboundPipeWrite;
        OutputStream inboundOutputStream;
        ParcelFileDescriptor outboundPipeRead;

        ChannelState(String token, ChannelKey key, String packageName, String signatureDigest,
                     String peerNodeId, String path, boolean localIsOperator) {
            this.token = token;
            this.key = key;
            this.packageName = packageName;
            this.signatureDigest = signatureDigest;
            this.peerNodeId = peerNodeId;
            this.path = path;
            this.localIsOperator = localIsOperator;
        }

        void notifyStreamCallbacksClosed(int closeReason, int appErrorCode) {
            IChannelStreamCallbacks inCb;
            IChannelStreamCallbacks outCb;
            synchronized (streamLock) {
                inCb = inputStreamCallbacks;
                outCb = outputStreamCallbacks;
                inputStreamCallbacks = null;
                outputStreamCallbacks = null;
            }
            if (inCb != null) {
                try {
                    inCb.onChannelUnexpectedlyClosed(closeReason, appErrorCode);
                } catch (RemoteException ignored) {
                }
            }
            if (outCb != null) {
                try {
                    outCb.onChannelUnexpectedlyClosed(closeReason, appErrorCode);
                } catch (RemoteException ignored) {
                }
            }
        }

        void closeStreams() {
            synchronized (streamLock) {
                closeQuietly(inboundOutputStream);
                inboundOutputStream = null;
                closeQuietly(inboundPipeWrite);
                inboundPipeWrite = null;
                closeQuietly(outboundPipeRead);
                outboundPipeRead = null;
                bufferedInboundChunks.clear();
                bufferedInboundBytes = 0;
            }
            synchronized (ackLock) {
                ackLock.notifyAll();
            }
        }
    }
}
