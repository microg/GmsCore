/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build.VERSION.SDK_INT
import android.os.ParcelUuid
import android.util.Log
import androidx.annotation.RequiresApi
import org.microg.gms.nearby.sharing.protocol.DecodedTransportAdvertisement
import org.microg.gms.nearby.sharing.protocol.EndpointInfo
import org.microg.gms.nearby.sharing.protocol.QuickShareConstants
import org.microg.gms.nearby.sharing.protocol.TransportAdvertisementCodec

data class BleDiscoveredEndpoint(
    val advertisement: DecodedTransportAdvertisement,
    val advertiserAddress: String?,
    val rssi: Int,
)

class BleDiscoveryTransport(
    private val context: Context,
) {
    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    @Volatile
    private var nearbyAdvCallback: Any? = null

    @Volatile
    private var fastInitAdvCallback: Any? = null

    @Volatile
    private var scanCallback: Any? = null

    fun startNearbyAdvertising(endpointId: String, endpointInfo: EndpointInfo): Boolean {
        if (SDK_INT < 21 || !QuickSharePermissions.hasBluetoothAdvertisePermission(context)) return false
        return startNearbyAdvertisingApi21(endpointId, endpointInfo)
    }

    fun stopNearbyAdvertising() {
        if (SDK_INT >= 21) stopNearbyAdvertisingApi21()
    }

    fun startFastInitAdvertising(): Boolean {
        if (SDK_INT < 21 || !QuickSharePermissions.hasBluetoothAdvertisePermission(context)) return false
        return startFastInitAdvertisingApi21()
    }

    fun stopFastInitAdvertising() {
        if (SDK_INT >= 21) stopFastInitAdvertisingApi21()
    }

    fun startScanning(
        localEndpointId: String,
        onNearbyEndpointFound: (BleDiscoveredEndpoint) -> Unit,
        onFastInitDetected: (rssi: Int) -> Unit = {},
    ): Boolean {
        if (SDK_INT < 21 || !QuickSharePermissions.hasBluetoothScanPermission(context)) return false
        return startScanningApi21(localEndpointId, onNearbyEndpointFound, onFastInitDetected)
    }

    fun stopScanning() {
        if (SDK_INT >= 21) stopScanningApi21()
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(21)
    private fun advertiserApi21(): BluetoothLeAdvertiser? {
        val adapter = bluetoothManager?.adapter ?: return null
        if (!adapter.isEnabled) return null
        return runCatching { adapter.bluetoothLeAdvertiser }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(21)
    private fun scannerApi21(): BluetoothLeScanner? {
        val adapter = bluetoothManager?.adapter ?: return null
        if (!adapter.isEnabled) return null
        return runCatching { adapter.bluetoothLeScanner }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(21)
    private fun startNearbyAdvertisingApi21(endpointId: String, endpointInfo: EndpointInfo): Boolean {
        stopNearbyAdvertisingApi21()
        val advertiser = advertiserApi21() ?: return false
        return try {
            val parcelUuid = ParcelUuid(QuickShareConstants.BLE_NEARBY_FAST_ADV_UUID)
            val serviceData = TransportAdvertisementCodec.encodeBleFastAdvertisement(endpointId, endpointInfo)
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .build()
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addServiceUuid(parcelUuid)
                .addServiceData(parcelUuid, serviceData)
                .build()
            val cb = object : AdvertiseCallback() {
                override fun onStartFailure(errorCode: Int) {
                    Log.w(TAG, "BLE 0xFEF3 Nearby advertise failed: $errorCode")
                }
            }
            nearbyAdvCallback = cb
            advertiser.startAdvertising(settings, data, cb)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to start BLE 0xFEF3 advertising", e)
            nearbyAdvCallback = null
            false
        }
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(21)
    private fun stopNearbyAdvertisingApi21() {
        val cb = nearbyAdvCallback as? AdvertiseCallback ?: return
        nearbyAdvCallback = null
        runCatching { advertiserApi21()?.stopAdvertising(cb) }
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(21)
    private fun startFastInitAdvertisingApi21(): Boolean {
        stopFastInitAdvertisingApi21()
        val advertiser = advertiserApi21() ?: return false
        return try {
            val parcelUuid = ParcelUuid(QuickShareConstants.BLE_FAST_INIT_SERVICE_UUID)
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .setConnectable(false)
                .build()
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addServiceData(parcelUuid, QuickShareConstants.generateFastInitServiceData())
                .build()
            val cb = object : AdvertiseCallback() {
                override fun onStartFailure(errorCode: Int) {
                    Log.v(TAG, "BLE 0xFE2C FastInit advertise failed: $errorCode")
                }
            }
            fastInitAdvCallback = cb
            advertiser.startAdvertising(settings, data, cb)
            true
        } catch (e: Exception) {
            Log.v(TAG, "Unable to start BLE 0xFE2C FastInit advertising", e)
            fastInitAdvCallback = null
            false
        }
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(21)
    private fun stopFastInitAdvertisingApi21() {
        val cb = fastInitAdvCallback as? AdvertiseCallback ?: return
        fastInitAdvCallback = null
        runCatching { advertiserApi21()?.stopAdvertising(cb) }
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(21)
    private fun startScanningApi21(
        localEndpointId: String,
        onNearbyEndpointFound: (BleDiscoveredEndpoint) -> Unit,
        onFastInitDetected: (Int) -> Unit,
    ): Boolean {
        stopScanningApi21()
        val scanner = scannerApi21() ?: return false
        return try {
            val nearbyUuid = ParcelUuid(QuickShareConstants.BLE_NEARBY_FAST_ADV_UUID)
            val fastInitUuid = ParcelUuid(QuickShareConstants.BLE_FAST_INIT_SERVICE_UUID)
            val filters = listOf(
                ScanFilter.Builder().setServiceUuid(nearbyUuid).build(),
                ScanFilter.Builder().setServiceData(fastInitUuid, byteArrayOf(0xFC.toByte()), byteArrayOf(0xFF.toByte())).build(),
            )
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()

            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    handleScanResult(result, nearbyUuid, fastInitUuid, localEndpointId, onNearbyEndpointFound, onFastInitDetected)
                }

                override fun onBatchScanResults(results: MutableList<ScanResult>) {
                    for (r in results) {
                        handleScanResult(r, nearbyUuid, fastInitUuid, localEndpointId, onNearbyEndpointFound, onFastInitDetected)
                    }
                }
            }
            scanCallback = cb
            scanner.startScan(filters, settings, cb)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start BLE scan", e)
            scanCallback = null
            false
        }
    }

    @RequiresApi(21)
    private fun handleScanResult(
        result: ScanResult,
        nearbyUuid: ParcelUuid,
        fastInitUuid: ParcelUuid,
        localEndpointId: String,
        onNearbyEndpointFound: (BleDiscoveredEndpoint) -> Unit,
        onFastInitDetected: (Int) -> Unit,
    ) {
        val record = result.scanRecord ?: return
        val fastInitBytes = record.getServiceData(fastInitUuid)
        if (QuickShareConstants.isFastInitServiceData(fastInitBytes)) {
            onFastInitDetected(result.rssi)
        }
        val nearbyBytes = record.getServiceData(nearbyUuid) ?: return
        val decoded = TransportAdvertisementCodec.decodeBleAdvertisement(nearbyBytes) ?: return
        if (decoded.endpointId == localEndpointId) return
        val address = decoded.bluetoothMacAddress ?: result.device?.address
        onNearbyEndpointFound(
            BleDiscoveredEndpoint(
                advertisement = decoded,
                advertiserAddress = address,
                rssi = result.rssi,
            )
        )
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(21)
    private fun stopScanningApi21() {
        val cb = scanCallback as? ScanCallback ?: return
        scanCallback = null
        runCatching { scannerApi21()?.stopScan(cb) }
    }

    companion object {
        private const val TAG = "QuickShareBle"
    }
}
