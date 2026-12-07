/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.transport

import android.Manifest
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import org.microg.gms.nearby.sharing.protocol.FastInitBeacon
import org.microg.gms.nearby.sharing.protocol.QuickShareConstants
import java.io.Closeable

/**
 * Nearby Fast Initiation BLE helper (0xFE2C service data with Model ID FC 12 8E).
 * Guards API levels (21+/31+) and runtime permissions gracefully so scanning/advertising
 * never crashes when Bluetooth or permissions are unavailable.
 */
class BleFastInitManager(private val context: Context) : Closeable {

    interface FastInitListener {
        fun onFastInitDetected(type: FastInitBeacon.Type, rssi: Int)
    }

    private val appContext = context.applicationContext
    private var scanCallback: ScanCallback? = null
    private var advertiseCallback: AdvertiseCallback? = null

    fun startScanning(listener: FastInitListener): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return false
        if (!hasScanPermission()) return false
        return startScanningApi21(listener)
    }

    fun stopScanning() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
        stopScanningApi21()
    }

    fun startAdvertising(type: FastInitBeacon.Type = FastInitBeacon.Type.NOTIFY): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return false
        if (!hasAdvertisePermission()) return false
        return startAdvertisingApi21(type)
    }

    fun stopAdvertising() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
        stopAdvertisingApi21()
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    @SuppressLint("MissingPermission")
    private fun startScanningApi21(listener: FastInitListener): Boolean {
        stopScanningApi21()
        val adapter = getBluetoothAdapter() ?: return false
        if (!adapter.isEnabled) return false
        val scanner = adapter.bluetoothLeScanner ?: return false

        val uuid = ParcelUuid.fromString(QuickShareConstants.FAST_INIT_UUID_STRING)
        val filter = ScanFilter.Builder()
            .setServiceUuid(uuid)
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val data = result.scanRecord?.getServiceData(uuid) ?: return
                val type = FastInitBeacon.parseType(data) ?: return
                listener.onFastInitDetected(type, result.rssi)
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "FastInit BLE scan failed: $errorCode")
            }
        }
        scanCallback = cb
        return try {
            scanner.startScan(listOf(filter), settings, cb)
            true
        } catch (t: Throwable) {
            scanCallback = null
            Log.w(TAG, "Failed to start FastInit BLE scan", t)
            false
        }
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    @SuppressLint("MissingPermission")
    private fun stopScanningApi21() {
        val cb = scanCallback ?: return
        scanCallback = null
        if (!hasScanPermission()) return
        runCatching {
            getBluetoothAdapter()?.bluetoothLeScanner?.stopScan(cb)
        }
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    @SuppressLint("MissingPermission")
    private fun startAdvertisingApi21(type: FastInitBeacon.Type): Boolean {
        stopAdvertisingApi21()
        val adapter = getBluetoothAdapter() ?: return false
        if (!adapter.isEnabled) return false
        val advertiser = adapter.bluetoothLeAdvertiser ?: return false

        val uuid = ParcelUuid.fromString(QuickShareConstants.FAST_INIT_UUID_STRING)
        val payload = FastInitBeacon.buildServiceData(type)
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceData(uuid, payload)
            .build()
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_LOW)
            .setConnectable(false)
            .setTimeout(0)
            .build()

        val cb = object : AdvertiseCallback() {
            override fun onStartFailure(errorCode: Int) {
                Log.w(TAG, "FastInit BLE advertise failed: $errorCode")
            }
        }
        advertiseCallback = cb
        return try {
            advertiser.startAdvertising(settings, data, cb)
            true
        } catch (t: Throwable) {
            advertiseCallback = null
            Log.w(TAG, "Failed to start FastInit BLE advertise", t)
            false
        }
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    @SuppressLint("MissingPermission")
    private fun stopAdvertisingApi21() {
        val cb = advertiseCallback ?: return
        advertiseCallback = null
        if (!hasAdvertisePermission()) return
        runCatching {
            getBluetoothAdapter()?.bluetoothLeAdvertiser?.stopAdvertising(cb)
        }
    }

    private fun getBluetoothAdapter() =
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private fun hasScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 31) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasAdvertisePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 31) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_ADVERTISE) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_ADMIN) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    override fun close() {
        stopScanning()
        stopAdvertising()
    }

    companion object {
        private const val TAG = "BleFastInitManager"
    }
}
