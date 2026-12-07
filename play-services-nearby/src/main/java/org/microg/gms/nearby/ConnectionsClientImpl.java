/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby;

import android.annotation.TargetApi;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;
import android.util.Log;

import com.google.android.gms.nearby.connection.AdvertisingOptions;
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback;
import com.google.android.gms.nearby.connection.ConnectionOptions;
import com.google.android.gms.nearby.connection.ConnectionsClient;
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo;
import com.google.android.gms.nearby.connection.DiscoveryOptions;
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback;
import com.google.android.gms.nearby.connection.Payload;
import com.google.android.gms.nearby.connection.PayloadCallback;
import com.google.android.gms.nearby.connection.Strategy;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.tasks.Tasks;

import org.microg.gms.nearby.connection.ConnectionUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@TargetApi(21)
public class ConnectionsClientImpl implements ConnectionsClient {
    private static final String TAG = "NearbyConnections";

    private final Object lock = new Object();
    private final Context context;
    private BluetoothLeAdvertiser advertiser;
    private android.bluetooth.le.AdvertiseCallback advertiseCallback;
    private TaskCompletionSource<Void> advertiseTcs;
    private BluetoothLeScanner scanner;
    private android.bluetooth.le.ScanCallback scanCallback;
    private String discoveryServiceId;
    private EndpointDiscoveryCallback discoveryCallback;
    private long generation;
    private final Map<String, Long> lastSeen = new HashMap<>();

    public ConnectionsClientImpl(Context context) {
        this.context = context == null ? null : context.getApplicationContext();
    }

    private boolean hasBle() {
        if (Build.VERSION.SDK_INT < 21) return false;
        if (context == null) return false;
        if (!context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) return false;
        BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        if (mgr == null) return false;
        BluetoothAdapter adapter = mgr.getAdapter();
        return adapter != null && adapter.isEnabled();
    }

    @Override
    public Task<Void> startAdvertising(String name, String serviceId, ConnectionLifecycleCallback callback, AdvertisingOptions options) {
        return startAdvertisingInternal(name == null ? null : name.getBytes(java.nio.charset.StandardCharsets.UTF_8), serviceId, callback, options);
    }

    @Override
    public Task<Void> startAdvertising(byte[] endpointInfo, String serviceId, ConnectionLifecycleCallback callback, AdvertisingOptions options) {
        return startAdvertisingInternal(endpointInfo, serviceId, callback, options);
    }

    private Task<Void> startAdvertisingInternal(byte[] endpointInfo, String serviceId, ConnectionLifecycleCallback callback, AdvertisingOptions options) {
        if (serviceId == null || serviceId.isEmpty()) return Tasks.forException(new IllegalArgumentException("serviceId required"));
        if (callback == null) return Tasks.forException(new IllegalArgumentException("callback required"));
        if (Build.VERSION.SDK_INT < 21) return Tasks.forException(new UnsupportedOperationException("nearby requires API 21"));
        if (!hasBle()) return Tasks.forException(new IllegalStateException("BLE unavailable"));
        TaskCompletionSource<Void> tcs = new TaskCompletionSource<>();
        TaskCompletionSource<Void> superseded;
        synchronized (lock) {
            stopLocked();
            superseded = advertiseTcs;
            advertiseTcs = tcs;
            generation++;
        }
        if (superseded != null) superseded.trySetException(new IllegalStateException("superseded"));
        try {
            BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            if (mgr == null || mgr.getAdapter() == null) {
                failAdvertise(tcs, new IllegalStateException("BLE unavailable"));
                return tcs.getTask();
            }
            BluetoothLeAdvertiser adv = mgr.getAdapter().getBluetoothLeAdvertiser();
            if (adv == null) {
                failAdvertise(tcs, new IllegalStateException("BLE advertiser unavailable"));
                return tcs.getTask();
            }
            synchronized (lock) {
                if (tcs != advertiseTcs) return tcs.getTask();
                advertiser = adv;
            }
            int mode = AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY;
            if (options != null && options.getStrategy() == Strategy.P2P_POINT_TO_POINT) mode = AdvertiseSettings.ADVERTISE_MODE_BALANCED;
            AdvertiseSettings settings = new AdvertiseSettings.Builder()
                    .setAdvertiseMode(mode)
                    .setConnectable(true)
                    .setTimeout(0)
                    .build();
            ParcelUuid uuid = new ParcelUuid(ConnectionUtils.serviceUuid(serviceId));
            byte[] name = endpointInfo;
            if (name == null || name.length == 0) name = ConnectionUtils.nameBytes(null);
            if (name.length > 10) {
                byte[] trimmed = new byte[10];
                System.arraycopy(name, 0, trimmed, 0, 10);
                name = trimmed;
            }
            AdvertiseData data = new AdvertiseData.Builder()
                    .addServiceUuid(uuid)
                    .addServiceData(uuid, name)
                    .setIncludeDeviceName(false)
                    .build();
            final long gen;
            synchronized (lock) {
                gen = generation;
                advertiseCallback = new android.bluetooth.le.AdvertiseCallback() {
                    @Override
                    public void onStartSuccess(AdvertiseSettings settingsInEffect) {
                        TaskCompletionSource<Void> cur;
                        synchronized (lock) {
                            if (gen != generation) return;
                            cur = advertiseTcs;
                        }
                        if (cur != null) cur.trySetResult(null);
                    }

                    @Override
                    public void onStartFailure(int errorCode) {
                        TaskCompletionSource<Void> cur;
                        synchronized (lock) {
                            if (gen != generation) return;
                            cur = advertiseTcs;
                        }
                        stopAdvertising();
                        if (cur != null) cur.trySetException(new IllegalStateException("advertise failed: " + errorCode));
                    }
                };
            }
            adv.startAdvertising(settings, data, snapshotAdvertiseCallback());
        } catch (SecurityException | IllegalStateException | IllegalArgumentException e) {
            failAdvertise(tcs, e);
        }
        return tcs.getTask();
    }

    private android.bluetooth.le.AdvertiseCallback snapshotAdvertiseCallback() {
        synchronized (lock) {
            return advertiseCallback;
        }
    }

    private void failAdvertise(TaskCompletionSource<Void> tcs, Exception e) {
        stopAdvertising();
        tcs.trySetException(e);
    }

    @Override
    public void stopAdvertising() {
        BluetoothLeAdvertiser adv;
        android.bluetooth.le.AdvertiseCallback cb;
        synchronized (lock) {
            adv = advertiser;
            cb = advertiseCallback;
            advertiser = null;
            advertiseCallback = null;
            advertiseTcs = null;
            generation++;
        }
        try {
            if (adv != null && cb != null) adv.stopAdvertising(cb);
        } catch (Exception e) {
            Log.w(TAG, "stopAdvertising failed", e);
        }
    }

    private void stopLocked() {
        BluetoothLeAdvertiser adv = advertiser;
        android.bluetooth.le.AdvertiseCallback cb = advertiseCallback;
        BluetoothLeScanner sc = scanner;
        android.bluetooth.le.ScanCallback scb = scanCallback;
        advertiser = null;
        advertiseCallback = null;
        advertiseTcs = null;
        scanner = null;
        scanCallback = null;
        discoveryServiceId = null;
        discoveryCallback = null;
        lastSeen.clear();
        generation++;
        try {
            if (adv != null && cb != null) adv.stopAdvertising(cb);
        } catch (Exception e) {
            Log.w(TAG, "stop advertise failed", e);
        }
        try {
            if (sc != null && scb != null) sc.stopScan(scb);
        } catch (Exception e) {
            Log.w(TAG, "stop scan failed", e);
        }
    }

    @Override
    public Task<Void> startDiscovery(String serviceId, EndpointDiscoveryCallback callback, DiscoveryOptions options) {
        if (serviceId == null || serviceId.isEmpty()) return Tasks.forException(new IllegalArgumentException("serviceId required"));
        if (callback == null) return Tasks.forException(new IllegalArgumentException("callback required"));
        if (Build.VERSION.SDK_INT < 21) return Tasks.forException(new UnsupportedOperationException("nearby requires API 21"));
        if (!hasBle()) return Tasks.forException(new IllegalStateException("BLE unavailable"));
        synchronized (lock) {
            stopLocked();
            generation++;
        }
        try {
            BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            if (mgr == null || mgr.getAdapter() == null) {
                return Tasks.forException(new IllegalStateException("BLE unavailable"));
            }
            BluetoothLeScanner sc = mgr.getAdapter().getBluetoothLeScanner();
            if (sc == null) {
                return Tasks.forException(new IllegalStateException("BLE scanner unavailable"));
            }
            synchronized (lock) {
                scanner = sc;
            }
            final String sid = serviceId;
            final EndpointDiscoveryCallback cb = callback;
            final UUID uuid = ConnectionUtils.serviceUuid(sid);
            synchronized (lock) {
                discoveryServiceId = sid;
                discoveryCallback = cb;
            }
            ScanFilter filter = new ScanFilter.Builder()
                    .setServiceUuid(new ParcelUuid(uuid))
                    .build();
            int mode = ScanSettings.SCAN_MODE_LOW_LATENCY;
            if (options != null && options.getStrategy() == Strategy.P2P_POINT_TO_POINT) mode = ScanSettings.SCAN_MODE_BALANCED;
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(mode)
                    .build();
            final long gen;
            synchronized (lock) {
                gen = generation;
            }
            final android.bluetooth.le.ScanCallback scb = new android.bluetooth.le.ScanCallback() {
                @Override
                public void onScanResult(int callbackType, ScanResult result) {
                    if (result == null) return;
                    EndpointDiscoveryCallback target;
                    String wantSid;
                    synchronized (lock) {
                        if (gen != generation) return;
                        target = discoveryCallback;
                        wantSid = discoveryServiceId;
                        if (target == null || wantSid == null || !wantSid.equals(sid)) return;
                    }
                    List<UUID> advertised = null;
                    byte[] data = null;
                    String address = null;
                    String deviceName = null;
                    try {
                        if (result.getScanRecord() != null) {
                            List<ParcelUuid> uuids = result.getScanRecord().getServiceUuids();
                            if (uuids != null) {
                                advertised = new ArrayList<>(uuids.size());
                                for (ParcelUuid u : uuids) advertised.add(u.getUuid());
                            }
                            data = result.getScanRecord().getServiceData(new ParcelUuid(uuid));
                            deviceName = result.getScanRecord().getDeviceName();
                        }
                        if (result.getDevice() != null) address = result.getDevice().getAddress();
                    } catch (SecurityException ignored) {
                        return;
                    }
                    if (address == null) return;
                    String peerName = ConnectionUtils.matchEndpointName(uuid, advertised, data, deviceName, address);
                    if (peerName == null) return;
                    boolean deliver;
                    synchronized (lock) {
                        if (gen != generation) return;
                        deliver = ConnectionUtils.shouldDeliver(lastSeen, address, System.currentTimeMillis());
                    }
                    if (deliver) target.onEndpointFound(address, new DiscoveredEndpointInfo(sid, peerName));
                }

                @Override
                public void onScanFailed(int errorCode) {
                    EndpointDiscoveryCallback target;
                    synchronized (lock) {
                        if (gen != generation) return;
                        target = discoveryCallback;
                    }
                    stopDiscovery();
                    if (target != null) target.onScanFailed(errorCode);
                }
            };
            synchronized (lock) {
                scanCallback = scb;
            }
            sc.startScan(Collections.singletonList(filter), settings, scb);
        } catch (SecurityException | IllegalStateException | IllegalArgumentException e) {
            return Tasks.forException(e);
        }
        return Tasks.forResult(null);
    }

    @Override
    public void stopDiscovery() {
        BluetoothLeScanner sc;
        android.bluetooth.le.ScanCallback cb;
        synchronized (lock) {
            sc = scanner;
            cb = scanCallback;
            scanner = null;
            scanCallback = null;
            discoveryServiceId = null;
            discoveryCallback = null;
            lastSeen.clear();
            generation++;
        }
        try {
            if (sc != null && cb != null) sc.stopScan(cb);
        } catch (Exception e) {
            Log.w(TAG, "stopDiscovery failed", e);
        }
    }

    @Override
    public void stopAllEndpoints() {
        BluetoothLeAdvertiser adv;
        android.bluetooth.le.AdvertiseCallback acb;
        BluetoothLeScanner sc;
        android.bluetooth.le.ScanCallback scb;
        synchronized (lock) {
            adv = advertiser;
            acb = advertiseCallback;
            sc = scanner;
            scb = scanCallback;
            advertiser = null;
            advertiseCallback = null;
            advertiseTcs = null;
            scanner = null;
            scanCallback = null;
            discoveryServiceId = null;
            discoveryCallback = null;
            lastSeen.clear();
            generation++;
        }
        try {
            if (adv != null && acb != null) adv.stopAdvertising(acb);
        } catch (Exception e) {
            Log.w(TAG, "stopAll advertise failed", e);
        }
        try {
            if (sc != null && scb != null) sc.stopScan(scb);
        } catch (Exception e) {
            Log.w(TAG, "stopAll scan failed", e);
        }
    }

    @Override
    public Task<Void> requestConnection(String name, String endpointId, ConnectionLifecycleCallback callback) {
        return Tasks.forException(new UnsupportedOperationException("connection establishment is not yet implemented"));
    }

    @Override
    public Task<Void> requestConnection(String name, String endpointId, ConnectionLifecycleCallback callback, ConnectionOptions options) {
        return Tasks.forException(new UnsupportedOperationException("connection establishment is not yet implemented"));
    }

    @Override
    public Task<Void> requestConnection(byte[] endpointInfo, String endpointId, ConnectionLifecycleCallback callback) {
        return Tasks.forException(new UnsupportedOperationException("connection establishment is not yet implemented"));
    }

    @Override
    public Task<Void> requestConnection(byte[] endpointInfo, String endpointId, ConnectionLifecycleCallback callback, ConnectionOptions options) {
        return Tasks.forException(new UnsupportedOperationException("connection establishment is not yet implemented"));
    }

    @Override
    public Task<Void> acceptConnection(String endpointId, PayloadCallback callback) {
        return Tasks.forException(new UnsupportedOperationException("connection establishment is not yet implemented"));
    }

    @Override
    public Task<Void> rejectConnection(String endpointId) {
        return Tasks.forException(new UnsupportedOperationException("connection establishment is not yet implemented"));
    }

    @Override
    public Task<Void> sendPayload(String endpointId, Payload payload) {
        return Tasks.forException(new UnsupportedOperationException("payload transfer is not yet implemented"));
    }

    @Override
    public Task<Void> sendPayload(List<String> endpointIds, Payload payload) {
        return Tasks.forException(new UnsupportedOperationException("payload transfer is not yet implemented"));
    }

    @Override
    public Task<Void> cancelPayload(long payloadId) {
        return Tasks.forException(new UnsupportedOperationException("payload transfer is not yet implemented"));
    }

    @Override
    public void disconnectFromEndpoint(String endpointId) {
    }
}
