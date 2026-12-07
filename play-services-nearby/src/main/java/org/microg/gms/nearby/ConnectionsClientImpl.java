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
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.ParcelUuid;

import com.google.android.gms.nearby.connection.AdvertisingOptions;
import com.google.android.gms.nearby.connection.ConnectionsClient;
import com.google.android.gms.nearby.connection.DiscoveryOptions;
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;

import org.microg.gms.nearby.connection.ConnectionUtils;

import java.util.Collections;

public class ConnectionsClientImpl implements ConnectionsClient {
    private final Context context;
    private BluetoothLeAdvertiser advertiser;
    private android.bluetooth.le.AdvertiseCallback advertiseCallback;
    private BluetoothLeScanner scanner;
    private android.bluetooth.le.ScanCallback scanCallback;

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

    @Override
    public Task<Void> startAdvertising(String endpointName, String serviceId, EndpointDiscoveryCallback callback, AdvertisingOptions options) {
        try {
            if (!hasBle()) return Tasks.forResult(null);
            BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            advertiser = mgr.getAdapter().getBluetoothLeAdvertiser();
            if (advertiser == null) return Tasks.forResult(null);
            AdvertiseSettings settings = new AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setConnectable(true)
                    .setTimeout(0)
                    .build();
            AdvertiseData data = new AdvertiseData.Builder()
                    .addServiceUuid(new ParcelUuid(ConnectionUtils.serviceUuid(serviceId)))
                    .setIncludeDeviceName(false)
                    .build();
            advertiseCallback = new android.bluetooth.le.AdvertiseCallback() {
            };
            advertiser.startAdvertising(settings, data, advertiseCallback);
        } catch (SecurityException | IllegalStateException e) {
            return Tasks.forResult(null);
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
        try {
            if (!hasBle()) return Tasks.forResult(null);
            BluetoothManager mgr = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            scanner = mgr.getAdapter().getBluetoothLeScanner();
            if (scanner == null) return Tasks.forResult(null);
            ScanFilter filter = new ScanFilter.Builder()
                    .setServiceUuid(new ParcelUuid(ConnectionUtils.serviceUuid(serviceId)))
                    .build();
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();
            scanCallback = new android.bluetooth.le.ScanCallback() {
            };
            scanner.startScan(Collections.singletonList(filter), settings, scanCallback);
        } catch (SecurityException | IllegalStateException e) {
            return Tasks.forResult(null);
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
        return Tasks.forResult(null);
    }

    @Override
    public void stopAllEndpoints() {
        stopAdvertising();
        stopDiscovery();
    }
}
