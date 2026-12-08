/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.google.android.gms.wearable.ConnectionConfiguration

/**
 * Listens for Bluetooth adapter and bond state changes to trigger immediate
 * RFCOMM reconnection or teardown when watches are toggled or unbonded.
 */
class WearableBluetoothReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        val wearable = WearableService.getActiveWearable() ?: return

        when (action) {
            BluetoothAdapter.ACTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                if (state == BluetoothAdapter.STATE_ON) {
                    Log.d(TAG, "Bluetooth adapter enabled, notifying wearable transports")
                    wearable.onBluetoothStateChanged(true)
                } else if (state == BluetoothAdapter.STATE_OFF) {
                    Log.d(TAG, "Bluetooth adapter disabled")
                    wearable.onBluetoothStateChanged(false)
                }
            }

            BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                val device = getBluetoothDeviceExtra(intent) ?: return
                val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                val address = try {
                    device.address
                } catch (e: SecurityException) {
                    Log.w(TAG, "Unable to read Bluetooth device address on bond change", e)
                    return
                }
                if (!address.isNullOrEmpty()) {
                    Log.d(
                        TAG,
                        "Bond state changed for ${ConnectionConfiguration.redactAddress(address)}: $bondState"
                    )
                    wearable.onDeviceBondStateChanged(address, bondState)
                }
            }
        }
    }

    private fun getBluetoothDeviceExtra(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    companion object {
        private const val TAG = "GmsWearBtReceiver"
    }
}
