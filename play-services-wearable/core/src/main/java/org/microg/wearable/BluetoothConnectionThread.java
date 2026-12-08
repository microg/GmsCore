/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.wearable;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import androidx.core.content.ContextCompat;

import com.google.android.gms.wearable.ConnectionConfiguration;

import java.io.IOException;
import java.util.UUID;

public class BluetoothConnectionThread extends Thread {
    private static final String TAG = "GmsWearBt";

    public static final String SERVICE_NAME = "WearableBt";
    public static final UUID WEARABLE_BT_UUID = UUID.fromString("5e8945b0-9525-11e3-a5e2-0800200c9a66");

    public static final long INITIAL_BACKOFF_MS = 3_000L;
    public static final long MAX_BACKOFF_MS = 30_000L;

    private final Context context;
    private final String bluetoothAddress;
    private final boolean serverMode;
    private final boolean requireBonded;
    private final WearableConnection.Listener listener;
    private final Object waitLock = new Object();

    private volatile boolean closed = false;
    private volatile BluetoothSocket activeSocket;
    private volatile BluetoothServerSocket activeServerSocket;
    private volatile StreamWearableConnection wearableConnection;

    private BluetoothConnectionThread(
            Context context,
            String bluetoothAddress,
            boolean serverMode,
            boolean requireBonded,
            WearableConnection.Listener listener
    ) {
        super("WearBt-" + (serverMode ? "server" : ConnectionConfiguration.redactAddress(bluetoothAddress)));
        this.context = context.getApplicationContext();
        this.bluetoothAddress = bluetoothAddress;
        this.serverMode = serverMode;
        this.requireBonded = requireBonded;
        this.listener = listener;
    }

    public static BluetoothConnectionThread clientConnect(
            Context context,
            String bluetoothAddress,
            boolean requireBonded,
            WearableConnection.Listener listener
    ) {
        return new BluetoothConnectionThread(context, bluetoothAddress, false, requireBonded, listener);
    }

    public static BluetoothConnectionThread serverListen(
            Context context,
            WearableConnection.Listener listener
    ) {
        return new BluetoothConnectionThread(context, null, true, false, listener);
    }

    public static boolean hasBluetoothConnectPermission(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public static long computeNextBackoffMs(long currentBackoffMs) {
        if (currentBackoffMs <= 0L) return INITIAL_BACKOFF_MS;
        return Math.min(currentBackoffMs * 2L, MAX_BACKOFF_MS);
    }

    public StreamWearableConnection getWearableConnection() {
        return wearableConnection;
    }

    public String getBluetoothAddress() {
        return bluetoothAddress;
    }

    public void notifyRetry() {
        synchronized (waitLock) {
            waitLock.notifyAll();
        }
    }

    public void close() {
        closed = true;
        StreamWearableConnection conn = wearableConnection;
        if (conn != null) {
            try {
                conn.close();
            } catch (IOException ignored) {
            }
            wearableConnection = null;
        }
        BluetoothSocket sock = activeSocket;
        if (sock != null) {
            try {
                sock.close();
            } catch (IOException ignored) {
            }
            activeSocket = null;
        }
        BluetoothServerSocket server = activeServerSocket;
        if (server != null) {
            try {
                server.close();
            } catch (IOException ignored) {
            }
            activeServerSocket = null;
        }
        notifyRetry();
        interrupt();
    }

    @Override
    public void run() {
        long backoffMs = INITIAL_BACKOFF_MS;
        while (!closed && !Thread.interrupted()) {
            boolean connected = false;
            try {
                if (!hasBluetoothConnectPermission(context)) {
                    Log.w(TAG, "BLUETOOTH_CONNECT permission not granted; waiting before retry");
                    waitForRetry(MAX_BACKOFF_MS);
                    continue;
                }
                BluetoothAdapter adapter = getBluetoothAdapter();
                if (adapter == null || !adapter.isEnabled()) {
                    Log.d(TAG, "Bluetooth adapter unavailable or disabled; waiting");
                    waitForRetry(MAX_BACKOFF_MS);
                    continue;
                }
                if (serverMode) {
                    connected = runServerOnce(adapter);
                } else {
                    connected = runClientOnce(adapter);
                }
            } catch (SecurityException e) {
                Log.w(TAG, "Bluetooth permission denied", e);
                waitForRetry(MAX_BACKOFF_MS);
                continue;
            } catch (Exception e) {
                if (!closed) {
                    Log.d(TAG, "Bluetooth transport error: " + e.getClass().getSimpleName());
                }
            } finally {
                closeActiveSockets();
            }

            if (closed || Thread.interrupted()) {
                break;
            }
            if (connected) {
                backoffMs = INITIAL_BACKOFF_MS;
            }
            waitForRetry(backoffMs);
            backoffMs = computeNextBackoffMs(backoffMs);
        }
    }

    @SuppressLint("MissingPermission")
    private boolean runClientOnce(BluetoothAdapter adapter) throws IOException {
        if (bluetoothAddress == null || !BluetoothAdapter.checkBluetoothAddress(bluetoothAddress)) {
            Log.w(TAG, "Invalid Bluetooth address configured: " + ConnectionConfiguration.redactAddress(bluetoothAddress));
            waitForRetry(MAX_BACKOFF_MS);
            return false;
        }
        BluetoothDevice device = adapter.getRemoteDevice(bluetoothAddress);
        if (requireBonded && device.getBondState() != BluetoothDevice.BOND_BONDED) {
            Log.d(TAG, "Peer " + ConnectionConfiguration.redactAddress(bluetoothAddress) + " is not bonded yet");
            return false;
        }

        Log.d(TAG, "Connecting RFCOMM to " + ConnectionConfiguration.redactAddress(bluetoothAddress));
        BluetoothSocket socket = device.createRfcommSocketToServiceRecord(WEARABLE_BT_UUID);
        activeSocket = socket;
        socket.connect();
        if (closed) {
            socket.close();
            return false;
        }
        Log.d(TAG, "RFCOMM connected to " + ConnectionConfiguration.redactAddress(bluetoothAddress));
        StreamWearableConnection connection = new StreamWearableConnection(
                socket.getInputStream(),
                socket.getOutputStream(),
                socket,
                listener
        );
        wearableConnection = connection;
        connection.run();
        wearableConnection = null;
        return true;
    }

    @SuppressLint("MissingPermission")
    private boolean runServerOnce(BluetoothAdapter adapter) throws IOException {
        BluetoothServerSocket serverSocket = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, WEARABLE_BT_UUID);
        activeServerSocket = serverSocket;
        Log.d(TAG, "Listening for incoming WearableBt RFCOMM connections");
        BluetoothSocket socket = serverSocket.accept();
        try {
            serverSocket.close();
        } catch (IOException ignored) {
        }
        activeServerSocket = null;
        if (socket == null || closed) {
            if (socket != null) socket.close();
            return false;
        }
        activeSocket = socket;
        Log.d(TAG, "Accepted incoming WearableBt RFCOMM connection");
        StreamWearableConnection connection = new StreamWearableConnection(
                socket.getInputStream(),
                socket.getOutputStream(),
                socket,
                listener
        );
        wearableConnection = connection;
        connection.run();
        wearableConnection = null;
        return true;
    }

    private BluetoothAdapter getBluetoothAdapter() {
        BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        if (manager != null) {
            return manager.getAdapter();
        }
        @SuppressWarnings("deprecation")
        BluetoothAdapter fallback = BluetoothAdapter.getDefaultAdapter();
        return fallback;
    }

    private void closeActiveSockets() {
        wearableConnection = null;
        BluetoothSocket sock = activeSocket;
        if (sock != null) {
            try {
                sock.close();
            } catch (IOException ignored) {
            }
            activeSocket = null;
        }
        BluetoothServerSocket server = activeServerSocket;
        if (server != null) {
            try {
                server.close();
            } catch (IOException ignored) {
            }
            activeServerSocket = null;
        }
    }

    private void waitForRetry(long delayMs) {
        synchronized (waitLock) {
            if (closed) return;
            try {
                waitLock.wait(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
