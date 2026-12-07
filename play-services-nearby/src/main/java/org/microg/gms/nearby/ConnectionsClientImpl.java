/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby;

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
import android.os.ParcelUuid;

import com.google.android.gms.nearby.connection.AdvertisingOptions;
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback;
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

public class ConnectionsClientImpl implements ConnectionsClient {
    private final Object lock = new Object();
    private final Context context;
    private BluetoothLeAdvertiser advertiser;
    private android.bluetooth.le.AdvertiseCallback advertiseCallback;
    private TaskCompletionSource<Void> advertiseTcs;
    private ConnectionLifecycleCallback advertisingCallback;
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
        if (context == null) return false;
        if (!context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) return false;
        BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        if (mgr == null) return false;
        BluetoothAdapter adapter = mgr.getAdapter();
        return adapter != null && adapter.isEnabled();
    }

    @Override
    public Task<Void> startAdvertising(String endpointName, String serviceId, ConnectionLifecycleCallback callback, AdvertisingOptions options) {
        if (serviceId == null || serviceId.isEmpty()) return Tasks.forException(new IllegalArgumentException("serviceId required"));
        if (callback == null) return Tasks.forException(new IllegalArgumentException("callback required"));
        if (!hasBle()) return Tasks.forException(new IllegalStateException("BLE unavailable"));
        TaskCompletionSource<Void> tcs = new TaskCompletionSource<>();
        synchronized (lock) {
            if (advertiser != null || advertiseCallback != null) stopLocked();
            if (advertiseTcs != null) advertiseTcs.trySetException(new IllegalStateException("superseded"));
            generation++;
            advertiseTcs = tcs;
            advertisingCallback = callback;
        }
        try {
            BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            if (mgr == null || mgr.getAdapter() == null) {
                failAdvertise(tcs, new IllegalStateException("BLE unavailable"));
                return tcs.getTask();
            }
            BluetoothLeAdvertiser adv;
            synchronized (lock) {
                if (tcs != advertiseTcs) return tcs.getTask();
                adv = mgr.getAdapter().getBluetoothLeAdvertiser();
                if (adv == null) {
                    failAdvertise(tcs, new IllegalStateException("BLE advertiser unavailable"));
                    return tcs.getTask();
                }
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
            AdvertiseData data = new AdvertiseData.Builder()
                    .addServiceUuid(uuid)
                    .addServiceData(uuid, ConnectionUtils.nameBytes(endpointName))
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
            adv.startAdvertising(settings, data, advertiseCallback);
        } catch (SecurityException | IllegalStateException | IllegalArgumentException e) {
            failAdvertise(tcs, e);
        }
        return tcs.getTask();
    }

    private void failAdvertise(TaskCompletionSource<Void> tcs, Exception e) {
        stopAdvertising();
        tcs.trySetException(e);
    }

    @Override
    public Task<Void> stopAdvertising() {
        BluetoothLeAdvertiser adv;
        android.bluetooth.le.AdvertiseCallback cb;
        synchronized (lock) {
            adv = advertiser;
            cb = advertiseCallback;
        }
        try {
            if (adv != null && cb != null) adv.stopAdvertising(cb);
        } catch (Exception e) {
            return Tasks.forException(e);
        }
        synchronized (lock) {
            if (advertiser == adv && advertiseCallback == cb) {
                advertiser = null;
                advertiseCallback = null;
                advertisingCallback = null;
                advertiseTcs = null;
                generation++;
            }
        }
        return Tasks.forResult(null);
    }

    private void stopLocked() {
        BluetoothLeAdvertiser adv = advertiser;
        android.bluetooth.le.AdvertiseCallback cb = advertiseCallback;
        BluetoothLeScanner sc = scanner;
        android.bluetooth.le.ScanCallback scb = scanCallback;
        advertiser = null;
        advertiseCallback = null;
        advertisingCallback = null;
        advertiseTcs = null;
        scanner = null;
        scanCallback = null;
        discoveryServiceId = null;
        discoveryCallback = null;
        lastSeen.clear();
        generation++;
        try {
            if (adv != null && cb != null) adv.stopAdvertising(cb);
        } catch (Exception ignored) {
        }
        try {
            if (sc != null && scb != null) sc.stopScan(scb);
        } catch (Exception ignored) {
        }
    }

    @Override
    public Task<Void> startDiscovery(String serviceId, EndpointDiscoveryCallback callback, DiscoveryOptions options) {
        if (serviceId == null || serviceId.isEmpty()) return Tasks.forException(new IllegalArgumentException("serviceId required"));
        if (callback == null) return Tasks.forException(new IllegalArgumentException("callback required"));
        if (!hasBle()) return Tasks.forException(new IllegalStateException("BLE unavailable"));
        synchronized (lock) {
            if (scanner != null || scanCallback != null) stopLocked();
            generation++;
        }
        try {
            BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            if (mgr == null || mgr.getAdapter() == null) {
                stopDiscovery();
                return Tasks.forException(new IllegalStateException("BLE unavailable"));
            }
            BluetoothLeScanner sc;
            synchronized (lock) {
                sc = mgr.getAdapter().getBluetoothLeScanner();
                if (sc == null) {
                    stopDiscovery();
                    return Tasks.forException(new IllegalStateException("BLE scanner unavailable"));
                }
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
                scanCallback = new android.bluetooth.le.ScanCallback() {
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
                        DiscoveredEndpointInfo info = ConnectionUtils.matchEndpoint(uuid, advertised, data, address, deviceName, sid);
                        if (info == null) return;
                        boolean deliver;
                        synchronized (lock) {
                            if (gen != generation) return;
                            deliver = ConnectionUtils.shouldDeliver(lastSeen, info.getEndpointId(), System.currentTimeMillis());
                        }
                        if (deliver) target.onEndpointFound(info.getEndpointId(), info);
                    }

                    @Override
                    public void onScanFailed(int errorCode) {
                        EndpointDiscoveryCallback target;
                        synchronized (lock) {
                            if (gen != generation) return;
                            target = discoveryCallback;
                        }
                        if (target != null) target.onScanFailed(errorCode);
                        stopDiscovery();
                    }
                };
            }
            sc.startScan(Collections.singletonList(filter), settings, scanCallback);
        } catch (SecurityException | IllegalStateException | IllegalArgumentException e) {
            stopDiscovery();
            return Tasks.forException(e);
        }
        return Tasks.forResult(null);
    }

    @Override
    public Task<Void> stopDiscovery() {
        BluetoothLeScanner sc;
        android.bluetooth.le.ScanCallback cb;
        synchronized (lock) {
            sc = scanner;
            cb = scanCallback;
        }
        try {
            if (sc != null && cb != null) sc.stopScan(cb);
        } catch (Exception e) {
            return Tasks.forException(e);
        }
        synchronized (lock) {
            if (scanner == sc && scanCallback == cb) {
                scanner = null;
                scanCallback = null;
                discoveryServiceId = null;
                discoveryCallback = null;
                lastSeen.clear();
                generation++;
            }
        }
        return Tasks.forResult(null);
    }

    @Override
    public void stopAllEndpoints() {
        synchronized (lock) {
            stopLocked();
        }
    }

    @Override
    public Task<Void> requestConnection(String endpointName, String endpointId, ConnectionLifecycleCallback callback) {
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
    public void disconnectFromEndpoint(String endpointId) {
    }
}
