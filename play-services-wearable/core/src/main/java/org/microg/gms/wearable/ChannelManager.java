/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.Log;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.wearable.ChannelApi;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.ChannelEventParcelable;
import com.google.android.gms.wearable.internal.ChannelParcelable;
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

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import okio.ByteString;

/**
 * Manages bidirectional Wear OS Channel streams and file transfers multiplexed over WearableConnection.
 */
public final class ChannelManager {
    private static final String TAG = "GmsWearChannel";
    public static final int CONTROL_OPEN = 1;
    public static final int CONTROL_OPEN_ACK = 2;
    public static final int CONTROL_CLOSE = 3;
    private static final int STREAM_CHUNK_SIZE = 32 * 1024;
    private static final int MAX_BUFFERED_INBOUND_BYTES = 2 * 1024 * 1024;
    private static final long OPEN_TIMEOUT_MS = 15000L;

    private final WearableImpl wearable;
    private final Handler handler;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, ChannelEntry> channelsByToken = new HashMap<String, ChannelEntry>();

    public ChannelManager(WearableImpl wearable, Handler handler) {
        this.wearable = wearable;
        this.handler = handler;
    }

    public synchronized void openChannel(String callerPackage, String targetNodeId, String path, IWearableCallbacks callbacks) throws RemoteException {
        if (TextUtils.isEmpty(targetNodeId) || TextUtils.isEmpty(path) || !path.startsWith("/")) {
            callbacks.onOpenChannelResponse(new OpenChannelResponse(CommonStatusCodes.DEVELOPER_ERROR, null));
            return;
        }
        WearableConnection conn = wearable.getActiveConnection(targetNodeId);
        if (conn == null) {
            callbacks.onOpenChannelResponse(new OpenChannelResponse(WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, null));
            return;
        }
        String sig = PackageUtils.firstSignatureDigest(wearable.getContext(), callerPackage);
        if (TextUtils.isEmpty(sig)) {
            callbacks.onOpenChannelResponse(new OpenChannelResponse(CommonStatusCodes.ERROR, null));
            return;
        }
        long channelId;
        do {
            channelId = random.nextLong() & Long.MAX_VALUE;
        } while (channelId == 0L || findEntry(conn, channelId, true) != null);

        final ChannelEntry entry = new ChannelEntry(conn, callerPackage, sig, targetNodeId, path, channelId, true);
        entry.pendingOpenCallbacks = callbacks;
        channelsByToken.put(entry.parcelable.token, entry);

        try {
            entry.sendControl(CONTROL_OPEN, 0);
            if (handler != null) {
                handler.postDelayed(() -> {
                    synchronized (ChannelManager.this) {
                        if (entry.pendingOpenCallbacks != null) {
                            finishChannelLocked(entry, ChannelApi.ChannelListener.CLOSE_REASON_DISCONNECTED, 0);
                        }
                    }
                }, OPEN_TIMEOUT_MS);
            }
        } catch (IOException e) {
            finishChannelLocked(entry, ChannelApi.ChannelListener.CLOSE_REASON_DISCONNECTED, 0);
        }
    }

    public synchronized int closeChannel(String callerPackage, String token, int errorCode) {
        ChannelEntry entry = findOwned(callerPackage, token);
        if (entry == null) return CommonStatusCodes.ERROR;
        try {
            entry.sendControl(CONTROL_CLOSE, errorCode);
        } catch (IOException e) {
            Log.w(TAG, "Failed sending channel close control frame", e);
        }
        finishChannelLocked(entry, ChannelApi.ChannelListener.CLOSE_REASON_LOCAL_CLOSE, errorCode);
        return CommonStatusCodes.SUCCESS;
    }

    public synchronized ParcelFileDescriptor getInputStream(String callerPackage, String token, IChannelStreamCallbacks streamCallbacks) throws IOException {
        final ChannelEntry entry = requireOpenOwned(callerPackage, token);
        if (entry.inputAcquired) throw new IOException("Channel input stream already acquired");
        entry.inputAcquired = true;
        entry.inputCallbacks = streamCallbacks;

        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        entry.localInputWriteFd = pipe[1];
        new Thread(() -> {
            OutputStream pipeOut = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]);
            try {
                entry.pumpInboundTo(pipeOut);
            } catch (IOException ignored) {
                entry.notifyPeerInputClosedEarly();
            } finally {
                try {
                    pipeOut.close();
                } catch (IOException ignored) {
                }
            }
        }, "WearChIn-" + entry.channelId).start();
        return pipe[0];
    }

    public synchronized ParcelFileDescriptor getOutputStream(String callerPackage, String token, IChannelStreamCallbacks streamCallbacks) throws IOException {
        final ChannelEntry entry = requireOpenOwned(callerPackage, token);
        if (entry.outputAcquired) throw new IOException("Channel output stream already acquired");
        entry.outputAcquired = true;
        entry.outputCallbacks = streamCallbacks;

        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        entry.localOutputReadFd = pipe[0];
        startOutboundPump(entry, pipe[0], 0L, -1L);
        return pipe[1];
    }

    public synchronized void receiveFile(String callerPackage, String token, ParcelFileDescriptor destFd) throws IOException {
        if (destFd == null) throw new IOException("Missing destination fd");
        final ChannelEntry entry = requireOpenOwned(callerPackage, token);
        if (entry.inputAcquired) throw new IOException("Channel input stream already acquired");
        entry.inputAcquired = true;
        final ParcelFileDescriptor dupFd = destFd.dup();
        entry.localInputWriteFd = dupFd;
        new Thread(() -> {
            int reason = ChannelApi.ChannelListener.CLOSE_REASON_NORMAL;
            OutputStream fileOut = new ParcelFileDescriptor.AutoCloseOutputStream(dupFd);
            try {
                entry.pumpInboundTo(fileOut);
            } catch (IOException e) {
                Log.w(TAG, "Failed writing channel stream to destination file", e);
                reason = ChannelApi.ChannelListener.CLOSE_REASON_DISCONNECTED;
            } finally {
                try {
                    fileOut.close();
                } catch (IOException ignored) {
                }
                entry.reportHalfClose(ChannelEventParcelable.INPUT_CLOSED, reason, 0);
            }
        }, "WearChRecvFile-" + entry.channelId).start();
    }

    public synchronized void sendFile(String callerPackage, String token, ParcelFileDescriptor srcFd, long startOffset, long length) throws IOException {
        if (srcFd == null) throw new IOException("Missing source fd");
        if (startOffset < 0L || length < -1L) throw new IOException("Invalid file slice");
        final ChannelEntry entry = requireOpenOwned(callerPackage, token);
        if (entry.outputAcquired) throw new IOException("Channel output stream already acquired");
        entry.outputAcquired = true;
        ParcelFileDescriptor dupFd = srcFd.dup();
        entry.localOutputReadFd = dupFd;
        startOutboundPump(entry, dupFd, startOffset, length);
    }

    private void startOutboundPump(final ChannelEntry entry, final ParcelFileDescriptor readFd, final long startOffset, final long length) {
        new Thread(() -> {
            InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(readFd);
            try {
                long skipRemaining = startOffset;
                while (skipRemaining > 0) {
                    long skipped = in.skip(skipRemaining);
                    if (skipped <= 0) {
                        if (in.read() == -1) throw new EOFException("startOffset past EOF");
                        skipped = 1;
                    }
                    skipRemaining -= skipped;
                }
                byte[] buf = new byte[STREAM_CHUNK_SIZE];
                long remaining = length;
                while (!entry.aborted && !entry.remoteClosedInput && remaining != 0L) {
                    int maxRead = remaining < 0L ? buf.length : (int) Math.min(buf.length, remaining);
                    int n = in.read(buf, 0, maxRead);
                    if (n == -1) break;
                    if (remaining > 0L) remaining -= n;
                    entry.sendDataChunk(ByteString.of(buf, 0, n), false);
                }
                if (!entry.aborted && !entry.remoteClosedInput) {
                    entry.sendDataChunk(ByteString.EMPTY, true);
                    entry.reportHalfClose(ChannelEventParcelable.OUTPUT_CLOSED, ChannelApi.ChannelListener.CLOSE_REASON_NORMAL, 0);
                }
            } catch (IOException e) {
                if (!entry.aborted) {
                    synchronized (ChannelManager.this) {
                        try {
                            entry.sendControl(CONTROL_CLOSE, 0);
                        } catch (IOException ignored) {
                        }
                        finishChannelLocked(entry, ChannelApi.ChannelListener.CLOSE_REASON_DISCONNECTED, 0);
                    }
                }
            } finally {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }, "WearChOut-" + entry.channelId).start();
    }

    public synchronized void onChannelRequest(WearableConnection connection, String peerNodeId, Request envelope) throws IOException {
        if (envelope == null || envelope.request == null) return;
        if (!TextUtils.isEmpty(envelope.targetNodeId) && !wearable.getLocalNodeId().equals(envelope.targetNodeId)) {
            return;
        }
        ChannelRequest packet = envelope.request;
        ChannelControlRequest ctrl = packet.channelControlRequest;
        ChannelDataRequest dataReq = packet.channelDataRequest;
        ChannelDataAckRequest ackReq = packet.channelDataAckRequest;

        ChannelDataHeader header = dataReq != null ? dataReq.header : (ackReq != null ? ackReq.header : null);
        Long id = ctrl != null ? ctrl.channelId : (header != null ? header.channelId : null);
        Boolean fromOperator = ctrl != null ? ctrl.fromChannelOperator : (header != null ? header.fromChannelOperator : null);
        if (id == null || fromOperator == null) return;

        ChannelEntry entry = findEntry(connection, id, !fromOperator);
        if (ctrl != null && Integer.valueOf(CONTROL_OPEN).equals(ctrl.type)) {
            if (!fromOperator || TextUtils.isEmpty(ctrl.path) || TextUtils.isEmpty(ctrl.packageName)) return;
            String localSig = wearable.resolvePackageSignatureDigest(ctrl.packageName, ctrl.signatureDigest);
            if (localSig == null || (ctrl.signatureDigest != null && !ctrl.signatureDigest.equals(localSig))) {
                Log.w(TAG, "Rejecting channel open for untrusted/missing package " + ctrl.packageName);
                return;
            }
            if (entry == null) {
                entry = new ChannelEntry(connection, ctrl.packageName, localSig, peerNodeId, ctrl.path, id, false);
                entry.accepted = true;
                channelsByToken.put(entry.parcelable.token, entry);
                entry.sendControl(CONTROL_OPEN_ACK, 0);
                dispatchChannelEvent(entry.ownerPackage, new ChannelEventParcelable(entry.parcelable, ChannelEventParcelable.CHANNEL_OPENED, 0, 0));
            } else {
                entry.sendControl(CONTROL_OPEN_ACK, 0);
            }
            return;
        }

        if (entry == null) return;
        if (ctrl != null) {
            if (Integer.valueOf(CONTROL_OPEN_ACK).equals(ctrl.type)) {
                if (entry.isOpener && !entry.accepted) {
                    entry.accepted = true;
                    IWearableCallbacks cb = entry.pendingOpenCallbacks;
                    entry.pendingOpenCallbacks = null;
                    if (cb != null) {
                        try {
                            cb.onOpenChannelResponse(new OpenChannelResponse(CommonStatusCodes.SUCCESS, entry.parcelable));
                        } catch (RemoteException e) {
                            finishChannelLocked(entry, ChannelApi.ChannelListener.CLOSE_REASON_LOCAL_CLOSE, 0);
                        }
                    }
                }
            } else if (Integer.valueOf(CONTROL_CLOSE).equals(ctrl.type)) {
                int err = ctrl.closeErrorCode != null ? ctrl.closeErrorCode : 0;
                finishChannelLocked(entry, ChannelApi.ChannelListener.CLOSE_REASON_REMOTE_CLOSE, err);
            }
        } else if (entry.accepted) {
            if (dataReq != null) {
                entry.enqueueInbound(dataReq);
            } else if (ackReq != null) {
                entry.handleAck(ackReq);
            }
        }
    }

    public synchronized void onConnectionClosed(WearableConnection connection) {
        for (ChannelEntry entry : new ArrayList<ChannelEntry>(channelsByToken.values())) {
            if (entry.connection == connection) {
                finishChannelLocked(entry, ChannelApi.ChannelListener.CLOSE_REASON_DISCONNECTED, 0);
            }
        }
    }

    public synchronized void stop() {
        for (ChannelEntry entry : new ArrayList<ChannelEntry>(channelsByToken.values())) {
            finishChannelLocked(entry, ChannelApi.ChannelListener.CLOSE_REASON_DISCONNECTED, 0);
        }
    }

    private ChannelEntry findEntry(WearableConnection conn, long channelId, boolean isOpener) {
        for (ChannelEntry entry : channelsByToken.values()) {
            if (entry.connection == conn && entry.channelId == channelId && entry.isOpener == isOpener) {
                return entry;
            }
        }
        return null;
    }

    private ChannelEntry findOwned(String callerPackage, String token) {
        ChannelEntry entry = channelsByToken.get(token);
        return (entry != null && entry.ownerPackage.equals(callerPackage)) ? entry : null;
    }

    private ChannelEntry requireOpenOwned(String callerPackage, String token) throws IOException {
        ChannelEntry entry = findOwned(callerPackage, token);
        if (entry == null || !entry.accepted) {
            throw new IOException("Unknown or unopened channel token: " + token);
        }
        return entry;
    }

    private void finishChannelLocked(ChannelEntry entry, int closeReason, int appError) {
        if (channelsByToken.remove(entry.parcelable.token) == null) return;
        entry.abort(closeReason, appError);
        IWearableCallbacks openCb = entry.pendingOpenCallbacks;
        entry.pendingOpenCallbacks = null;
        if (openCb != null) {
            try {
                int status = closeReason == ChannelApi.ChannelListener.CLOSE_REASON_DISCONNECTED
                        ? WearableStatusCodes.TARGET_NODE_NOT_CONNECTED
                        : CommonStatusCodes.ERROR;
                openCb.onOpenChannelResponse(new OpenChannelResponse(status, null));
            } catch (RemoteException ignored) {
            }
        }
        if (entry.accepted) {
            dispatchChannelEvent(entry.ownerPackage, new ChannelEventParcelable(entry.parcelable, ChannelEventParcelable.CHANNEL_CLOSED, closeReason, appError));
        }
    }

    private void dispatchChannelEvent(final String packageName, final ChannelEventParcelable event) {
        if (handler != null) {
            handler.post(() -> wearable.dispatchChannelEvent(packageName, event));
        } else {
            wearable.dispatchChannelEvent(packageName, event);
        }
    }

    private final class ChannelEntry {
        final WearableConnection connection;
        final String ownerPackage;
        final String signatureDigest;
        final long channelId;
        final boolean isOpener;
        final ChannelParcelable parcelable;

        final Object inboundLock = new Object();
        final Deque<byte[]> inboundChunks = new ArrayDeque<byte[]>();
        int bufferedBytes = 0;
        boolean inboundEof = false;
        volatile boolean aborted = false;
        volatile boolean remoteClosedInput = false;
        boolean accepted = false;
        boolean inputAcquired = false;
        boolean outputAcquired = false;
        boolean inputCloseReported = false;
        boolean outputCloseReported = false;
        long nextOutboundRequestId = 1L;

        IWearableCallbacks pendingOpenCallbacks;
        IChannelStreamCallbacks inputCallbacks;
        IChannelStreamCallbacks outputCallbacks;
        ParcelFileDescriptor localInputWriteFd;
        ParcelFileDescriptor localOutputReadFd;

        ChannelEntry(WearableConnection connection, String ownerPackage, String signatureDigest, String peerNodeId, String path, long channelId, boolean isOpener) {
            this.connection = connection;
            this.ownerPackage = ownerPackage;
            this.signatureDigest = signatureDigest;
            this.channelId = channelId;
            this.isOpener = isOpener;
            this.parcelable = new ChannelParcelable(UUID.randomUUID().toString(), peerNodeId, path);
        }

        void sendPacket(ChannelRequest packet) throws IOException {
            Request req = new Request.Builder()
                    .requestId(1)
                    .packageName(ownerPackage)
                    .signatureDigest(signatureDigest)
                    .targetNodeId(parcelable.nodeId)
                    .sourceNodeId(wearable.getLocalNodeId())
                    .path("")
                    .unknown5(0)
                    .generation(0)
                    .deliveryMode(1)
                    .request(packet)
                    .build();
            connection.writeMessage(new RootMessage.Builder().channelRequest(req).build());
        }

        void sendControl(int controlType, int closeErrorCode) throws IOException {
            sendPacket(new ChannelRequest.Builder()
                    .version(0)
                    .origin(0)
                    .channelControlRequest(new ChannelControlRequest.Builder()
                            .type(controlType)
                            .channelId(channelId)
                            .fromChannelOperator(isOpener)
                            .packageName(ownerPackage)
                            .signatureDigest(signatureDigest)
                            .path(parcelable.path)
                            .closeErrorCode(closeErrorCode)
                            .supportsHalfClose(true)
                            .build())
                    .build());
        }

        synchronized void sendDataChunk(ByteString payload, boolean finalMessage) throws IOException {
            long reqId = nextOutboundRequestId++;
            ChannelDataHeader header = new ChannelDataHeader.Builder()
                    .channelId(channelId)
                    .fromChannelOperator(isOpener)
                    .requestId(reqId)
                    .build();
            sendPacket(new ChannelRequest.Builder()
                    .version(0)
                    .origin(0)
                    .channelDataRequest(new ChannelDataRequest.Builder()
                            .header(header)
                            .payload(payload)
                            .finalMessage(finalMessage)
                            .build())
                    .build());
        }

        void enqueueInbound(ChannelDataRequest req) throws IOException {
            byte[] payload = req.payload != null ? req.payload.toByteArray() : new byte[0];
            boolean isFinal = Boolean.TRUE.equals(req.finalMessage);
            synchronized (inboundLock) {
                if (aborted) return;
                if (bufferedBytes + payload.length > MAX_BUFFERED_INBOUND_BYTES) {
                    throw new IOException("Channel inbound buffer overflow");
                }
                if (payload.length > 0) {
                    inboundChunks.addLast(payload);
                    bufferedBytes += payload.length;
                }
                if (isFinal) {
                    inboundEof = true;
                }
                inboundLock.notifyAll();
            }
            if (req.header != null) {
                sendPacket(new ChannelRequest.Builder()
                        .version(0)
                        .origin(0)
                        .channelDataAckRequest(new ChannelDataAckRequest.Builder()
                                .header(req.header)
                                .finalMessage(false)
                                .build())
                        .build());
            }
            if (isFinal && !inputAcquired) {
                reportHalfClose(ChannelEventParcelable.INPUT_CLOSED, ChannelApi.ChannelListener.CLOSE_REASON_NORMAL, 0);
            }
        }

        void handleAck(ChannelDataAckRequest ack) {
            if (Boolean.TRUE.equals(ack.finalMessage)) {
                remoteClosedInput = true;
                closeQuietly(localOutputReadFd);
                reportHalfClose(ChannelEventParcelable.OUTPUT_CLOSED, ChannelApi.ChannelListener.CLOSE_REASON_NORMAL, 0);
            }
        }

        void notifyPeerInputClosedEarly() {
            try {
                sendPacket(new ChannelRequest.Builder()
                        .version(0)
                        .origin(0)
                        .channelDataAckRequest(new ChannelDataAckRequest.Builder()
                                .header(new ChannelDataHeader.Builder()
                                        .channelId(channelId)
                                        .fromChannelOperator(isOpener)
                                        .requestId(0L)
                                        .build())
                                .finalMessage(true)
                                .build())
                        .build());
            } catch (IOException ignored) {
            }
        }

        void pumpInboundTo(OutputStream out) throws IOException {
            while (true) {
                byte[] chunk;
                boolean reachedNormalEof = false;
                synchronized (inboundLock) {
                    while (inboundChunks.isEmpty() && !inboundEof && !aborted) {
                        try {
                            inboundLock.wait();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException("Channel read interrupted", e);
                        }
                    }
                    if (aborted) {
                        throw new IOException("Channel aborted");
                    }
                    chunk = inboundChunks.pollFirst();
                    if (chunk != null) {
                        bufferedBytes -= chunk.length;
                    } else if (inboundEof) {
                        reachedNormalEof = true;
                    }
                }
                if (chunk != null) {
                    out.write(chunk);
                    out.flush();
                } else if (reachedNormalEof) {
                    reportHalfClose(ChannelEventParcelable.INPUT_CLOSED, ChannelApi.ChannelListener.CLOSE_REASON_NORMAL, 0);
                    return;
                }
            }
        }

        void reportHalfClose(final int eventType, final int reason, final int errorCode) {
            Runnable task = () -> {
                if (eventType == ChannelEventParcelable.INPUT_CLOSED) {
                    if (inputCloseReported) return;
                    inputCloseReported = true;
                    notifyStreamCallback(inputCallbacks, reason, errorCode);
                } else if (eventType == ChannelEventParcelable.OUTPUT_CLOSED) {
                    if (outputCloseReported) return;
                    outputCloseReported = true;
                    notifyStreamCallback(outputCallbacks, reason, errorCode);
                }
                wearable.dispatchChannelEvent(ownerPackage, new ChannelEventParcelable(parcelable, eventType, reason, errorCode));
            };
            if (handler != null) {
                handler.post(task);
            } else {
                task.run();
            }
        }

        void abort(int reason, int errorCode) {
            synchronized (inboundLock) {
                aborted = true;
                inboundChunks.clear();
                bufferedBytes = 0;
                inboundLock.notifyAll();
            }
            notifyStreamCallback(inputCallbacks, reason, errorCode);
            notifyStreamCallback(outputCallbacks, reason, errorCode);
            closeQuietly(localInputWriteFd);
            closeQuietly(localOutputReadFd);
        }

        private void notifyStreamCallback(IChannelStreamCallbacks cb, int reason, int errorCode) {
            if (cb != null && reason != ChannelApi.ChannelListener.CLOSE_REASON_NORMAL) {
                try {
                    cb.onChannelUnexpectedlyClosed(reason, errorCode);
                } catch (RemoteException ignored) {
                }
            }
        }

        private void closeQuietly(ParcelFileDescriptor fd) {
            if (fd != null) {
                try {
                    fd.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
