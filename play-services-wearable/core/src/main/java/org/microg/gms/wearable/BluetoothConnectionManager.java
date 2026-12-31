/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.util.Log;

import androidx.core.content.ContextCompat;

import com.google.android.gms.wearable.ConnectionConfiguration;

import org.microg.wearable.StreamWearableConnection;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Phone-side Bluetooth Classic RFCOMM client for Wear OS Clockwork watches.
 * Uses SDP lookup against the standard Wear OS WearableBt service record UUID.
 */
public final class BluetoothConnectionManager implements Closeable {
    private static final String TAG = "GmsWearBluetooth";
    public static final UUID WEARABLE_BT_RFCOMM_UUID = UUID.fromString("5e8945b0-9525-11e3-a5e2-0800200c9a66");
    private static final String PERMISSION_BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT";
    private static final long INITIAL_BACKOFF_MS = 2000L;
    private static final long MAX_BACKOFF_MS = 30000L;

    private final Context context;
    private final WearableImpl wearable;
    private final Handler handler;
    private final BluetoothAdapter adapter;
    private final Map<String, RfcommClientWorker> workers = new HashMap<String, RfcommClientWorker>();
    private boolean closed = false;
    private boolean receiverRegistered = false;

    private final BroadcastReceiver bluetoothReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            handler.post(BluetoothConnectionManager.this::refresh);
        }
    };

    public BluetoothConnectionManager(Context context, WearableImpl wearable, Handler handler) {
        this.context = context;
        this.wearable = wearable;
        this.handler = handler;
        this.adapter = BluetoothAdapter.getDefaultAdapter();
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
            filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
            filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
            context.registerReceiver(bluetoothReceiver, filter);
            receiverRegistered = true;
        } catch (Exception e) {
            Log.w(TAG, "Unable to register Bluetooth state receiver", e);
        }
    }

    public static boolean isEligibleBluetoothClientConfig(ConnectionConfiguration config) {
        if (config == null || !config.enabled || config.address == null) return false;
        boolean btcType = config.type == ConnectionConfiguration.TYPE_BLUETOOTH_CLASSIC
                || config.type == ConnectionConfiguration.TYPE_WEAR_OS_3_BTC;
        return btcType
                && config.role == ConnectionConfiguration.ROLE_CLIENT
                && isValidBluetoothAddress(config.address);
    }

    public static boolean isValidBluetoothAddress(String address) {
        if (address == null || address.length() != 17) return false;
        for (int i = 0; i < 17; i++) {
            char c = address.charAt(i);
            if (i % 3 == 2) {
                if (c != ':') return false;
            } else {
                boolean hex = (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F');
                if (!hex) return false;
            }
        }
        return true;
    }

    public static boolean hasBluetoothConnectPermission(Context context) {
        if (Build.VERSION.SDK_INT >= 31) {
            return ContextCompat.checkSelfPermission(context, PERMISSION_BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED;
    }

    public synchronized void refresh() {
        if (closed) return;
        Map<String, ConnectionConfiguration> desired = new HashMap<String, ConnectionConfiguration>();
        if (adapter != null && hasBluetoothConnectPermission(context)) {
            try {
                if (adapter.isEnabled()) {
                    for (ConnectionConfiguration cfg : wearable.getConfigurations()) {
                        if (isEligibleBluetoothClientConfig(cfg)) {
                            String key = cfg.name != null ? cfg.name : cfg.address;
                            desired.put(key, cfg);
                        }
                    }
                }
            } catch (SecurityException e) {
                Log.w(TAG, "Bluetooth adapter state check denied", e);
            }
        }

        for (String existingKey : new ArrayList<String>(workers.keySet())) {
            RfcommClientWorker worker = workers.get(existingKey);
            ConnectionConfiguration target = desired.get(existingKey);
            if (target == null || worker == null || !target.address.equals(worker.config.address) || !worker.isAlive()) {
                workers.remove(existingKey);
                if (worker != null) worker.close();
            }
        }

        for (Map.Entry<String, ConnectionConfiguration> entry : desired.entrySet()) {
            if (!workers.containsKey(entry.getKey())) {
                RfcommClientWorker worker = new RfcommClientWorker(entry.getValue());
                workers.put(entry.getKey(), worker);
                worker.start();
            }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (receiverRegistered) {
            try {
                context.unregisterReceiver(bluetoothReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            receiverRegistered = false;
        }
        for (RfcommClientWorker worker : workers.values()) {
            worker.close();
        }
        workers.clear();
    }

    private final class RfcommClientWorker extends Thread implements Closeable {
        final ConnectionConfiguration config;
        private volatile boolean stopped = false;
        private volatile BluetoothSocket activeSocket;
        private volatile StreamWearableConnection activeConnection;

        RfcommClientWorker(ConnectionConfiguration config) {
            super("GmsWearBt-" + config.address);
            this.config = config;
            setDaemon(true);
        }

        @SuppressLint("MissingPermission")
        @Override
        public void run() {
            long backoff = INITIAL_BACKOFF_MS;
            while (!stopped && !isInterrupted()) {
                if (adapter == null || !hasBluetoothConnectPermission(context)) {
                    stopped = true;
                    break;
                }
                BluetoothSocket socket = null;
                StreamWearableConnection conn = null;
                try {
                    if (!adapter.isEnabled()) {
                        break;
                    }
                    BluetoothDevice device = adapter.getRemoteDevice(config.address);
                    if (device.getBondState() != BluetoothDevice.BOND_BONDED) {
                        sleepQuietly(backoff);
                        backoff = Math.min(MAX_BACKOFF_MS, backoff * 2);
                        continue;
                    }
                    socket = device.createRfcommSocketToServiceRecord(WEARABLE_BT_RFCOMM_UUID);
                    activeSocket = socket;
                    socket.connect();
                    backoff = INITIAL_BACKOFF_MS;

                    MessageHandler listener = new MessageHandler(context, wearable, config);
                    conn = new StreamWearableConnection(socket.getInputStream(), socket.getOutputStream(), socket, listener);
                    activeConnection = conn;
                    conn.run();
                } catch (SecurityException e) {
                    Log.w(TAG, "Bluetooth permission revoked while connecting to " + config.address, e);
                    stopped = true;
                    break;
                } catch (IOException e) {
                    Log.d(TAG, "RFCOMM connection cycle ended for " + config.address + ": " + e.getMessage());
                } finally {
                    activeConnection = null;
                    activeSocket = null;
                    if (conn != null) {
                        try {
                            conn.close();
                        } catch (IOException ignored) {
                        }
                    } else if (socket != null) {
                        try {
                            socket.close();
                        } catch (IOException ignored) {
                        }
                    }
                }
                if (!stopped && !isInterrupted()) {
                    if (!sleepQuietly(backoff)) break;
                    backoff = Math.min(MAX_BACKOFF_MS, backoff * 2);
                }
            }
        }

        private boolean sleepQuietly(long ms) {
            try {
                Thread.sleep(ms);
                return true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        @Override
        public void close() {
            stopped = true;
            StreamWearableConnection conn = activeConnection;
            if (conn != null) {
                try {
                    conn.close();
                } catch (IOException ignored) {
                }
            }
            BluetoothSocket sock = activeSocket;
            if (sock != null) {
                try {
                    sock.close();
                } catch (IOException ignored) {
                }
            }
            interrupt();
        }
    }
}
