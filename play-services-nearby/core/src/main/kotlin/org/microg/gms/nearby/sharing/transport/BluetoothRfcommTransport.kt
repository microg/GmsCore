/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import org.microg.gms.nearby.sharing.protocol.DecodedTransportAdvertisement
import org.microg.gms.nearby.sharing.protocol.EndpointInfo
import org.microg.gms.nearby.sharing.protocol.PhysicalEndpointChannel
import org.microg.gms.nearby.sharing.protocol.QuickShareConstants
import org.microg.gms.nearby.sharing.protocol.TransportAdvertisementCodec
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

data class ClassicBtDiscoveredEndpoint(
    val advertisement: DecodedTransportAdvertisement,
    val macAddress: String,
)

class BluetoothRfcommTransport(
    private val context: Context,
) {
    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val executor: ExecutorService = Executors.newCachedThreadPool()

    @Volatile
    private var serverSocket: BluetoothServerSocket? = null

    @Volatile
    private var originalAdapterName: String? = null

    @Volatile
    private var discoveryReceiver: BroadcastReceiver? = null

    @SuppressLint("MissingPermission")
    fun startServer(
        endpointId: String,
        endpointInfo: EndpointInfo,
        mutateAdapterNameForClassicDiscovery: Boolean = false,
        onIncomingConnection: (PhysicalEndpointChannel) -> Unit,
    ): Boolean {
        stopServer()
        if (!QuickSharePermissions.hasBluetoothConnectPermission(context)) return false
        val adapter = bluetoothManager?.adapter ?: return false
        if (!adapter.isEnabled) return false

        return try {
            if (mutateAdapterNameForClassicDiscovery && QuickSharePermissions.hasBluetoothAdvertisePermission(context)) {
                runCatching {
                    val prev = adapter.name
                    if (!prev.isNullOrBlank() && TransportAdvertisementCodec.decodeBluetoothDeviceName(prev) == null) {
                        originalAdapterName = prev
                    }
                    adapter.name = TransportAdvertisementCodec.encodeBluetoothDeviceName(endpointId, endpointInfo)
                }
            }

            val server = adapter.listenUsingInsecureRfcommWithServiceRecord(
                QuickShareConstants.SERVICE_ID,
                QuickShareConstants.RFCOMM_SERVICE_UUID,
            )
            serverSocket = server
            executor.execute {
                while (serverSocket === server) {
                    val socket = try {
                        server.accept()
                    } catch (_: IOException) {
                        break
                    }
                    executor.execute {
                        onIncomingConnection(
                            PhysicalEndpointChannel(
                                mediumName = "BLUETOOTH",
                                rawInput = socket.inputStream,
                                rawOutput = socket.outputStream,
                                onCloseHook = Closeable { runCatching { socket.close() } },
                            )
                        )
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start Bluetooth RFCOMM server", e)
            stopServer()
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun stopServer() {
        val srv = serverSocket
        serverSocket = null
        runCatching { srv?.close() }

        val prevName = originalAdapterName
        originalAdapterName = null
        if (prevName != null && QuickSharePermissions.hasBluetoothConnectPermission(context)) {
            runCatching { bluetoothManager?.adapter?.name = prevName }
        }
    }

    @SuppressLint("MissingPermission")
    fun startClassicDiscovery(
        localEndpointId: String,
        onFound: (ClassicBtDiscoveredEndpoint) -> Unit,
    ): Boolean {
        stopClassicDiscovery()
        if (!QuickSharePermissions.hasBluetoothScanPermission(context)) return false
        val adapter = bluetoothManager?.adapter ?: return false
        if (!adapter.isEnabled) return false

        return try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (BluetoothDevice.ACTION_FOUND != intent.action) return
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                    val name = intent.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: runCatching { device.name }.getOrNull()
                    val decoded = TransportAdvertisementCodec.decodeBluetoothDeviceName(name) ?: return
                    if (decoded.endpointId == localEndpointId) return
                    val addr = device.address ?: return
                    onFound(ClassicBtDiscoveredEndpoint(decoded, addr))
                }
            }
            discoveryReceiver = receiver
            context.registerReceiver(receiver, IntentFilter(BluetoothDevice.ACTION_FOUND))
            runCatching {
                if (adapter.isDiscovering) adapter.cancelDiscovery()
                adapter.startDiscovery()
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start Classic Bluetooth discovery", e)
            stopClassicDiscovery()
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun stopClassicDiscovery() {
        val rec = discoveryReceiver
        discoveryReceiver = null
        if (rec != null) {
            runCatching { context.unregisterReceiver(rec) }
        }
        if (QuickSharePermissions.hasBluetoothScanPermission(context)) {
            runCatching {
                val adapter = bluetoothManager?.adapter
                if (adapter != null && adapter.isDiscovering) {
                    adapter.cancelDiscovery()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(bluetoothMacAddress: String): PhysicalEndpointChannel {
        if (!QuickSharePermissions.hasBluetoothConnectPermission(context)) {
            throw IOException("Missing BLUETOOTH_CONNECT permission")
        }
        val adapter: BluetoothAdapter = bluetoothManager?.adapter
            ?: throw IOException("Bluetooth adapter unavailable")
        if (QuickSharePermissions.hasBluetoothScanPermission(context) && adapter.isDiscovering) {
            runCatching { adapter.cancelDiscovery() }
        }
        val device = adapter.getRemoteDevice(bluetoothMacAddress)
        val socket = device.createInsecureRfcommSocketToServiceRecord(QuickShareConstants.RFCOMM_SERVICE_UUID)
        try {
            socket.connect()
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw e
        }
        return PhysicalEndpointChannel(
            mediumName = "BLUETOOTH",
            rawInput = socket.inputStream,
            rawOutput = socket.outputStream,
            onCloseHook = Closeable { runCatching { socket.close() } },
        )
    }

    companion object {
        private const val TAG = "QuickShareBtRfcomm"
    }
}
