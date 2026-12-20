/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.util.Log;
import com.google.android.gms.wearable.ConnectionConfiguration;
import org.microg.wearable.StreamWearableConnection;
import java.io.Closeable;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Phone-side BTC client; SDP resolves the server channel instead of assuming channel 3. */
final class BluetoothConnectionManager implements Closeable {
    private static final String TAG = "GmsWearBluetooth";
    // Stock hdsn.a and hdsm.run DEX invoke createRfcommSocketToServiceRecord(a).
    private static final UUID SERVICE = UUID.fromString("5e8945b0-9525-11e3-a5e2-0800200c9a66");
    private final Context context;
    private final WearableImpl wearable;
    private final Handler handler;
    private final BluetoothAdapter adapter;
    private final Map<String, Client> clients = new HashMap<>();
    private boolean closed;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { handler.post(() -> refresh()); }
    };

    BluetoothConnectionManager(Context context, WearableImpl wearable, Handler handler) {
        this.context = context; this.wearable = wearable; this.handler = handler;
        adapter = BluetoothAdapter.getDefaultAdapter();
        IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        context.registerReceiver(receiver, filter);
    }

    void refresh() {
        if (closed) return;
        Map<String, ConnectionConfiguration> desired = new HashMap<>();
        try {
            if (adapter != null && adapter.isEnabled()) {
                for (ConnectionConfiguration config : wearable.getConfigurations()) {
                    if (config.enabled && (config.type == 1 || config.type == 5) && config.role == 1
                            && config.address != null
                            && BluetoothAdapter.checkBluetoothAddress(config.address)) desired.put(config.name, config);
                }
            }
        } catch (SecurityException e) { Log.w(TAG, "Bluetooth permission unavailable", e); }
        for (String name : new java.util.ArrayList<>(clients.keySet())) {
            Client client = clients.get(name);
            ConnectionConfiguration config = desired.get(name);
            // A client stopped by a SecurityException is retried once permission may have been granted.
            if (config == null || !client.config.address.equals(config.address) || client.isStopped()) {
                clients.remove(name);
                client.close();
            }
        }
        for (ConnectionConfiguration config : desired.values()) {
            if (!clients.containsKey(config.name)) {
                Client client = new Client(config);
                clients.put(config.name, client);
                client.start();
            }
        }
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        context.unregisterReceiver(receiver);
        for (Client client : clients.values()) client.close();
        clients.clear();
    }

    private final class Client extends Thread implements Closeable {
        final ConnectionConfiguration config;
        private boolean stopped;
        private BluetoothSocket socket;
        private StreamWearableConnection connection;
        Client(ConnectionConfiguration config) { super("WearBluetoothClient"); this.config = config; }

        synchronized boolean isStopped() { return stopped; }

        @Override public void run() {
            long delay = 1000;
            while (!isInterrupted()) {
                try {
                    synchronized (this) {
                        if (stopped) return;
                        socket = adapter.getRemoteDevice(config.address).createRfcommSocketToServiceRecord(SERVICE);
                    }
                    BluetoothSocket connecting = socket;
                    Runnable timeout = () -> { synchronized (Client.this) {
                        if (socket == connecting && connection == null) try { connecting.close(); } catch (IOException ignored) {}
                    } };
                    handler.postDelayed(timeout, 30000);
                    try { connecting.connect(); } finally { handler.removeCallbacks(timeout); }
                    synchronized (this) {
                        if (stopped) return;
                        connection = new StreamWearableConnection(connecting.getInputStream(), connecting.getOutputStream(),
                                new MessageHandler(context, wearable, config), connecting);
                    }
                    delay = 1000;
                    connection.run();
                } catch (IOException e) {
                    synchronized (this) { if (!stopped) Log.d(TAG, "Bluetooth link unavailable; reconnecting"); }
                } catch (SecurityException e) {
                    Log.w(TAG, "Bluetooth permission revoked", e);
                    synchronized (this) { stopped = true; }
                    return;
                } finally {
                    synchronized (this) {
                        if (socket != null) try { socket.close(); } catch (IOException ignored) {}
                        socket = null;
                        connection = null;
                    }
                }
                synchronized (this) {
                    if (stopped) return;
                    try { wait(delay); } catch (InterruptedException e) { interrupt(); return; }
                }
                delay = Math.min(60000, delay * 2);
            }
        }

        @Override public synchronized void close() {
            stopped = true;
            if (socket != null) try { socket.close(); } catch (IOException ignored) {}
            interrupt();
            notifyAll();
        }
    }
}
