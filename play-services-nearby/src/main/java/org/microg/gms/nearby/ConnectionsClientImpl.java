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
import com.google.android.gms.nearby.connection.ConnectionsClient;
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo;
import com.google.android.gms.nearby.connection.DiscoveryOptions;
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback;
import com.google.android.gms.nearby.connection.Strategy;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;

import org.microg.gms.nearby.connection.ConnectionUtils;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

public class ConnectionsClientImpl implements ConnectionsClient {
    private final Context context;
    private BluetoothLeAdvertiser advertiser;
    private android.bluetooth.le.AdvertiseCallback advertiseCallback;
    private BluetoothLeScanner scanner;
    private android.bluetooth.le.ScanCallback scanCallback;
    private String discoveryServiceId;
    private EndpointDiscoveryCallback discoveryCallback;

    public ConnectionsClientImpl(Context context) {
        this.context = context.getApplicationContext();
    }

    private boolean hasBle() {
        if (!context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) return false;
        BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        if (mgr == null) return false;
        BluetoothAdapter adapter = mgr.getAdapter();
        return adapter != null && adapter.isEnabled();
    }

    private static byte[] nameBytes(String endpointName) {
        String name = endpointName == null ? "" : endpointName.trim();
        if (name.isEmpty()) name = "microg";
        byte[] raw = name.getBytes(StandardCharsets.UTF_8);
        if (raw.length <= 10) return raw;
        byte[] out = new byte[10];
        System.arraycopy(raw, 0, out, 0, 10);
        return out;
    }

    @Override
    public Task<Void> startAdvertising(String endpointName, String serviceId, EndpointDiscoveryCallback callback, AdvertisingOptions options) {
        if (advertiser != null || advertiseCallback != null) stopAdvertising();
        if (serviceId == null || serviceId.isEmpty()) return Tasks.forException(new IllegalArgumentException("serviceId required"));
        if (!hasBle()) return Tasks.forException(new IllegalStateException("BLE unavailable"));
        try {
            BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            if (mgr == null || mgr.getAdapter() == null) return Tasks.forException(new IllegalStateException("BLE unavailable"));
            advertiser = mgr.getAdapter().getBluetoothLeAdvertiser();
            if (advertiser == null) return Tasks.forException(new IllegalStateException("BLE advertiser unavailable"));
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
                    .addServiceData(uuid, nameBytes(endpointName))
                    .setIncludeDeviceName(false)
                    .build();
            advertiseCallback = new android.bluetooth.le.AdvertiseCallback() {
                @Override
                public void onStartFailure(int errorCode) {
                    stopAdvertising();
                }
            };
            advertiser.startAdvertising(settings, data, advertiseCallback);
        } catch (SecurityException | IllegalStateException | IllegalArgumentException e) {
            stopAdvertising();
            return Tasks.forException(e);
        }
        return Tasks.forResult(null);
    }

    @Override
    public Task<Void> stopAdvertising() {
        try {
            if (advertiser != null && advertiseCallback != null) advertiser.stopAdvertising(advertiseCallback);
        } catch (Exception ignored) {
        }
        advertiser = null;
        advertiseCallback = null;
        return Tasks.forResult(null);
    }

    @Override
    public Task<Void> startDiscovery(String serviceId, EndpointDiscoveryCallback callback, DiscoveryOptions options) {
        if (scanner != null || scanCallback != null) stopDiscovery();
        if (serviceId == null || serviceId.isEmpty()) return Tasks.forException(new IllegalArgumentException("serviceId required"));
        if (callback == null) return Tasks.forException(new IllegalArgumentException("callback required"));
        if (!hasBle()) return Tasks.forException(new IllegalStateException("BLE unavailable"));
        try {
            BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            if (mgr == null || mgr.getAdapter() == null) return Tasks.forException(new IllegalStateException("BLE unavailable"));
            scanner = mgr.getAdapter().getBluetoothLeScanner();
            if (scanner == null) return Tasks.forException(new IllegalStateException("BLE scanner unavailable"));
            final String sid = serviceId;
            final EndpointDiscoveryCallback cb = callback;
            discoveryServiceId = sid;
            discoveryCallback = cb;
            final ParcelUuid uuid = new ParcelUuid(ConnectionUtils.serviceUuid(sid));
            ScanFilter filter = new ScanFilter.Builder()
                    .setServiceUuid(uuid)
                    .build();
            int mode = ScanSettings.SCAN_MODE_LOW_LATENCY;
            if (options != null && options.getStrategy() == Strategy.P2P_POINT_TO_POINT) mode = ScanSettings.SCAN_MODE_BALANCED;
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(mode)
                    .build();
            scanCallback = new android.bluetooth.le.ScanCallback() {
                @Override
                public void onScanResult(int callbackType, ScanResult result) {
                    String foundId = null;
                    String foundName = null;
                    try {
                        if (result.getScanRecord() != null) {
                            List<ParcelUuid> uuids = result.getScanRecord().getServiceUuids();
                            if (uuids == null || !uuids.contains(uuid)) return;
                            byte[] data = result.getScanRecord().getServiceData(uuid);
                            if (data != null && data.length > 0) foundName = new String(data, StandardCharsets.UTF_8);
                            if (result.getDevice() != null) {
                                foundId = result.getDevice().getAddress();
                                if (foundName == null) foundName = result.getScanRecord().getDeviceName();
                            }
                        }
                    } catch (SecurityException ignored) {
                        return;
                    }
                    if (foundId == null) return;
                    if (foundName == null) foundName = foundId;
                    cb.onEndpointFound(foundId, new DiscoveredEndpointInfo(foundId, foundName, sid));
                }

                @Override
                public void onScanFailed(int errorCode) {
                    stopDiscovery();
                }
            };
            scanner.startScan(Collections.singletonList(filter), settings, scanCallback);
        } catch (SecurityException | IllegalStateException | IllegalArgumentException e) {
            stopDiscovery();
            return Tasks.forException(e);
        }
        return Tasks.forResult(null);
    }

    @Override
    public Task<Void> stopDiscovery() {
        try {
            if (scanner != null && scanCallback != null) scanner.stopScan(scanCallback);
        } catch (Exception ignored) {
        }
        scanner = null;
        scanCallback = null;
        discoveryServiceId = null;
        discoveryCallback = null;
        return Tasks.forResult(null);
    }

    @Override
    public void stopAllEndpoints() {
        stopAdvertising();
        stopDiscovery();
    }
}
