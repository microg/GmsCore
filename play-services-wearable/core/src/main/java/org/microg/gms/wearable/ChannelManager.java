/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable;

import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;
import com.google.android.gms.wearable.internal.*;
import org.microg.gms.common.PackageUtils;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.*;
import java.io.*;
import java.nio.channels.ClosedChannelException;
import java.security.SecureRandom;
import java.util.*;

final class ChannelManager {
    private static final String TAG = "GmsWearChannel";
    private final WearableImpl wearable;
    private final Handler handler;
    private final SecureRandom random;
    private final Map<String, Entry> channels = new HashMap<>();

    ChannelManager(WearableImpl wearable, Handler handler) { this(wearable, handler, new SecureRandom()); }

    ChannelManager(WearableImpl wearable, Handler handler, SecureRandom random) {
        this.wearable = wearable; this.handler = handler; this.random = random;
    }

    synchronized void open(String owner, String node, String path, IWearableCallbacks callback) throws RemoteException {
        if (node == null || path == null || !path.startsWith("/")) {
            callback.onOpenChannelResponse(new OpenChannelResponse(10, null)); return;
        }
        WearableConnection connection = wearable.getActiveConnection(node);
        if (connection == null) {
            callback.onOpenChannelResponse(new OpenChannelResponse(4000, null)); return;
        }
        String digest = PackageUtils.firstSignatureDigest(wearable.getContext(), owner);
        if (digest == null) {
            callback.onOpenChannelResponse(new OpenChannelResponse(13, null)); return;
        }
        long id;
        do { id = random.nextLong() & Long.MAX_VALUE; } while (find(connection, id, true) != null);
        Entry entry = new Entry(connection, owner, digest, node, path, id, true);
        entry.openCallback = callback;
        channels.put(entry.channel.token, entry);
        try {
            entry.control(1, 0);
            handler.postDelayed(() -> { synchronized (ChannelManager.this) {
                if (entry.openCallback != null) finish(entry, 1, 0);
            } }, 15000);
        } catch (IOException e) { finish(entry, 1, 0); }
    }

    synchronized int close(String owner, String token, int error) {
        Entry entry = owned(owner, token);
        if (entry == null) return 13;
        try { entry.control(3, error); } catch (IOException e) { Log.w(TAG, "Failed to send close", e); }
        finish(entry, 3, error);
        return 0;
    }

    synchronized void receive(WearableConnection connection, String peer, Request request) throws IOException {
        if (request.request == null || !wearable.getLocalNodeId().equals(request.targetNodeId)
                || (request.sourceNodeId != null && !request.sourceNodeId.equals(peer))) throw new IOException("Invalid channel routing");
        ChannelRequest packet = request.request;
        int operations = (packet.channelControlRequest != null ? 1 : 0)
                + (packet.channelDataRequest != null ? 1 : 0) + (packet.channelDataAckRequest != null ? 1 : 0);
        if (operations != 1) throw new IOException("Ambiguous channel operation");
        ChannelControlRequest control = packet.channelControlRequest;
        ChannelDataHeader header = packet.channelDataRequest != null ? packet.channelDataRequest.header
                : packet.channelDataAckRequest != null ? packet.channelDataAckRequest.header : null;
        Long id = control != null ? control.channelId : header != null ? header.channelId : null;
        Boolean remoteOpener = control != null ? control.fromChannelOperator : header != null ? header.fromChannelOperator : null;
        if (id == null || remoteOpener == null) throw new IOException("Missing channel identity");
        Entry entry = find(connection, id, !remoteOpener);
        if (control != null && Integer.valueOf(1).equals(control.type)) {
            if (!remoteOpener || control.path == null || control.packageName == null || control.signatureDigest == null) throw new IOException("Invalid channel open");
            String localDigest;
            try { localDigest = PackageUtils.firstSignatureDigest(wearable.getContext(), control.packageName); }
            catch (RuntimeException e) { throw new IOException("Unknown channel package", e); }
            if (!control.signatureDigest.equals(localDigest)) throw new IOException("Channel package signature mismatch");
            if (!control.packageName.equals(request.packageName) || !localDigest.equals(request.signatureDigest)) throw new IOException("Channel open owner mismatch");
            if (entry == null) {
                entry = new Entry(connection, control.packageName, localDigest, peer, control.path, id, false);
                entry.accepted = true;
                entry.control(2, 0);
                channels.put(entry.channel.token, entry);
                dispatch(entry.owner, event(entry.channel, 1, 0, 0));
            } else {
                if (!entry.channel.path.equals(control.path)) throw new IOException("Channel path changed");
                entry.control(2, 0);
            }
            return;
        }
        if (entry == null) return;
        if (request.packageName != null && !entry.owner.equals(request.packageName)) throw new IOException("Channel owner mismatch");
        if (!entry.digest.equals(request.signatureDigest)) throw new IOException("Channel signature mismatch");
        if (control != null) {
            if (Integer.valueOf(2).equals(control.type)) {
                if (!entry.opener || entry.accepted) return;
                entry.accepted = true;
                IWearableCallbacks callback = entry.openCallback;
                entry.openCallback = null;
                if (callback != null) try { callback.onOpenChannelResponse(new OpenChannelResponse(0, entry.channel)); }
                catch (RemoteException e) { finish(entry, 3, 0); }
            } else if (Integer.valueOf(3).equals(control.type)) {
                finish(entry, 2, control.closeErrorCode == null ? 0 : control.closeErrorCode);
            } else throw new IOException("Unknown channel control operation");
        } else if (entry.accepted) {
            if (packet.channelDataRequest != null) entry.session.receive(packet.channelDataRequest);
            else if (packet.channelDataAckRequest != null) entry.session.acknowledge(packet.channelDataAckRequest);
        }
    }

    synchronized ParcelFileDescriptor input(String owner, String token, IChannelStreamCallbacks callback) throws IOException {
        Entry entry = require(owner, token);
        if (entry.input != null) throw new IOException("Channel input already acquired");
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        entry.input = pipe[1];
        entry.inputCallback = callback;
        new Thread(() -> {
            try (OutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) { copy(entry.session.input(), output, 0, -1); }
            // Closing the app's input is a normal half-close: ACK promptly and keep the reverse stream open.
            catch (IOException e) { try { entry.session.input().close(); } catch (IOException ignored) {} }
        }, "WearChannelInput").start();
        return pipe[0];
    }

    synchronized ParcelFileDescriptor output(String owner, String token, IChannelStreamCallbacks callback) throws IOException {
        Entry entry = require(owner, token);
        if (entry.output != null) throw new IOException("Channel output already acquired");
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        entry.output = pipe[0];
        entry.outputCallback = callback;
        sendFile(entry, pipe[0], 0, -1);
        return pipe[1];
    }

    synchronized void receiveFile(String owner, String token, ParcelFileDescriptor fd) throws IOException {
        if (fd == null) throw new IOException("Missing file descriptor");
        Entry entry = require(owner, token);
        if (entry.input != null) throw new IOException("Channel input already acquired");
        entry.input = fd;
        entry.receivingFile = true;
        new Thread(() -> {
            int reason = 0;
            try (OutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(fd)) { copy(entry.session.input(), output, 0, -1); }
            catch (IOException e) {
                // Stock reports a failed channel FD write as input closed with reason 1 (hflq.d -> f(1, 0)).
                Log.w(TAG, "Failed to receive channel file", e);
                reason = 1;
                entry.session.abort(1, 0);
            }
            entry.streamClosed(3, reason, 0);
        }, "WearChannelReceiveFile").start();
    }

    synchronized void sendFile(String owner, String token, ParcelFileDescriptor fd, long offset, long length) throws IOException {
        if (fd == null) throw new IOException("Missing file descriptor");
        if (offset < 0 || length < -1) throw new IOException("Invalid file range");
        Entry entry = require(owner, token);
        if (entry.output != null) throw new IOException("Channel output already acquired");
        entry.output = fd;
        sendFile(entry, fd, offset, length);
    }

    private void sendFile(Entry entry, ParcelFileDescriptor fd, long offset, long length) {
        new Thread(() -> {
            try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
                copy(input, entry.session.output(), offset, length);
                entry.session.output().close();
            } catch (ClosedChannelException e) {
                // The peer closed its input: only this direction ends, as in stock (hfkp: g(0, 0) keeps the channel open).
            } catch (IOException e) {
                handler.post(() -> { synchronized (ChannelManager.this) {
                    if (channels.containsKey(entry.channel.token)) {
                        try { entry.control(3, 0); } catch (IOException ignored) {}
                        finish(entry, 1, 0);
                    }
                } });
            }
        }, "WearChannelOutput").start();
    }

    private static void copy(InputStream input, OutputStream output, long offset, long length) throws IOException {
        while (offset > 0) {
            long skipped = input.skip(offset);
            if (skipped == 0) { if (input.read() == -1) throw new EOFException(); skipped = 1; }
            offset -= skipped;
        }
        byte[] buffer = new byte[64000];
        while (length != 0) {
            int count = input.read(buffer, 0, length < 0 ? buffer.length : (int) Math.min(buffer.length, length));
            if (count == -1) break;
            output.write(buffer, 0, count);
            if (length > 0) length -= count;
        }
    }

    synchronized void disconnected(WearableConnection connection) {
        for (Entry entry : new ArrayList<>(channels.values())) if (entry.connection == connection) finish(entry, 1, 0);
    }
    synchronized void stop() { for (Entry entry : new ArrayList<>(channels.values())) finish(entry, 1, 0); }

    private Entry find(WearableConnection connection, long id, boolean opener) {
        for (Entry entry : channels.values()) if (entry.id == id && entry.opener == opener && entry.connection == connection) return entry;
        return null;
    }
    private Entry owned(String owner, String token) {
        Entry entry = channels.get(token);
        return entry != null && entry.owner.equals(owner) ? entry : null;
    }
    private Entry require(String owner, String token) throws IOException {
        Entry entry = owned(owner, token);
        if (entry == null || !entry.accepted) throw new IOException("Unknown or unopened channel");
        return entry;
    }
    private void finish(Entry entry, int reason, int error) {
        if (channels.remove(entry.channel.token) == null) return;
        entry.session.abort(reason, error);
        close(entry.input); close(entry.output);
        IWearableCallbacks callback = entry.openCallback;
        entry.openCallback = null;
        if (callback != null) try { callback.onOpenChannelResponse(new OpenChannelResponse(reason == 1 ? 4000 : 13, null)); }
        catch (RemoteException e) { Log.w(TAG, "Open callback disconnected", e); }
        if (entry.accepted) dispatch(entry.owner, event(entry.channel, 2, reason, error));
    }
    /** Listener delivery takes the WearableImpl monitor, so it must not run while this monitor is held. */
    private void dispatch(String owner, ChannelEventParcelable event) {
        handler.post(() -> wearable.channelEvent(owner, event));
    }
    private static void close(ParcelFileDescriptor fd) { if (fd != null) try { fd.close(); } catch (IOException ignored) {} }
    private static ChannelEventParcelable event(ChannelParcelable channel, int type, int reason, int error) {
        ChannelEventParcelable event = new ChannelEventParcelable();
        event.channel = channel; event.eventType = type; event.closeReason = reason; event.appSpecificErrorCode = error;
        return event;
    }

    private final class Entry {
        final String owner, digest;
        final long id;
        final boolean opener;
        final WearableConnection connection;
        final ChannelParcelable channel;
        final ChannelSession session;
        boolean accepted;
        boolean receivingFile;
        private boolean inputReported; // Accessed on the handler thread only.
        IWearableCallbacks openCallback;
        ParcelFileDescriptor input, output;
        IChannelStreamCallbacks inputCallback, outputCallback;
        Entry(WearableConnection connection, String owner, String digest, String node, String path, long id, boolean opener) {
            this.connection = connection; this.owner = owner; this.digest = digest; this.id = id; this.opener = opener;
            this.channel = new ChannelParcelable(UUID.randomUUID().toString(), node, path);
            session = new ChannelSession(id, opener, this::send, (type, reason, error) -> {
                // A file receive reports normal input closure itself, once the destination file is complete.
                if (type != 3 || reason != 0 || !receivingFile) streamClosed(type, reason, error);
            });
        }
        void streamClosed(int type, int reason, int error) {
            handler.post(() -> {
                if (type == 3) {
                    if (inputReported) return;
                    inputReported = true;
                }
                IChannelStreamCallbacks callback = type == 3 ? inputCallback : outputCallback;
                if (callback != null && reason != 0) try { callback.onChannelClosed(reason, error); }
                catch (RemoteException e) { Log.w(TAG, "Stream callback disconnected", e); }
                if (type == 4) close(output);
                wearable.channelEvent(owner, event(channel, type, reason, error));
            });
        }
        void send(ChannelRequest packet) throws IOException {
            wearable.sendChannel(connection, channel.nodeId, new Request.Builder().requestId(1).packageName(owner).signatureDigest(digest)
                    .targetNodeId(channel.nodeId).sourceNodeId(wearable.getLocalNodeId()).path("").unknown5(0)
                    .generation(0).deliveryMode(1).request(packet).build());
        }
        void control(int type, int error) throws IOException {
            send(new ChannelRequest.Builder().version(0).origin(0).channelControlRequest(new ChannelControlRequest.Builder()
                    .type(type).channelId(id).fromChannelOperator(opener).packageName(owner).signatureDigest(digest)
                    .path(channel.path).closeErrorCode(error).supportsHalfClose(true).build()).build());
        }
    }
}
