/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.os.RemoteException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.api.internal.IStatusCallback
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.nearby.sharing.DiscoveryOptions
import com.google.android.gms.nearby.sharing.FileAttachment
import com.google.android.gms.nearby.sharing.ShareTarget
import com.google.android.gms.nearby.sharing.SharingStatusCodes
import com.google.android.gms.nearby.sharing.TextAttachment
import com.google.android.gms.nearby.sharing.WifiCredentialsAttachment
import com.google.android.gms.nearby.sharing.internal.IIntegerCallback
import com.google.android.gms.nearby.sharing.internal.IIsEnabledCallback
import com.google.android.gms.nearby.sharing.internal.INearbySharingService
import com.google.android.gms.nearby.sharing.internal.IShareTargetDiscoveredCallback
import com.google.android.gms.nearby.sharing.internal.IStringCallback
import com.google.android.gms.nearby.sharing.internal.ITransferUpdateCallback
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService

class NearbySharingService : BaseService(LOG_TAG, GmsService.NEARBY_SHARING, GmsService.NEARBY) {

    private val engine by lazy { NearbySharingEngine.getInstance(this) }

    override fun onCreate() {
        super.onCreate()
        engine.syncReceiveStateWithSettings()
    }

    override fun handleServiceRequest(
        callback: IGmsCallbacks,
        request: GetServiceRequest,
        service: GmsService
    ) {
        try {
            callback.onPostInitComplete(CommonStatusCodes.SUCCESS, BinderService(), null)
        } catch (_: RemoteException) {
        }
    }

    private inner class BinderService : INearbySharingService.Stub() {
        override fun isEnabled(callback: IIsEnabledCallback) {
            try {
                callback.onResult(Status.SUCCESS, engine.preferences.isEnabled)
            } catch (_: RemoteException) {
            }
        }

        override fun setEnabled(enabled: Boolean, callback: IStatusCallback) {
            engine.preferences.isEnabled = enabled
            engine.syncReceiveStateWithSettings()
            completeStatus(callback, Status.SUCCESS)
        }

        override fun getDeviceName(callback: IStringCallback) {
            try {
                callback.onResult(Status.SUCCESS, engine.preferences.deviceName)
            } catch (_: RemoteException) {
            }
        }

        override fun setDeviceName(deviceName: String?, callback: IStatusCallback) {
            if (deviceName.isNullOrBlank()) {
                completeStatus(callback, Status(SharingStatusCodes.STATUS_INVALID_ARGUMENT))
                return
            }
            engine.preferences.deviceName = deviceName
            if (engine.preferences.isEnabled) {
                engine.stopReceiving()
                engine.syncReceiveStateWithSettings()
            }
            completeStatus(callback, Status.SUCCESS)
        }

        override fun getVisibility(callback: IIntegerCallback) {
            try {
                callback.onResult(Status.SUCCESS, engine.preferences.visibility)
            } catch (_: RemoteException) {
            }
        }

        override fun setVisibility(visibility: Int, callback: IStatusCallback) {
            engine.preferences.visibility = visibility
            engine.stopReceiving()
            engine.syncReceiveStateWithSettings()
            completeStatus(callback, Status.SUCCESS)
        }

        override fun registerSendSurface(
            transferCallback: ITransferUpdateCallback,
            discoveryCallback: IShareTargetDiscoveredCallback,
            state: Int,
            options: DiscoveryOptions?,
            callback: IStatusCallback
        ) {
            engine.registerSendSurface(transferCallback, discoveryCallback, state, options)
            completeStatus(callback, Status.SUCCESS)
        }

        override fun unregisterSendSurface(
            transferCallback: ITransferUpdateCallback,
            callback: IStatusCallback
        ) {
            engine.unregisterSendSurface(transferCallback)
            completeStatus(callback, Status.SUCCESS)
        }

        override fun registerReceiveSurface(
            transferCallback: ITransferUpdateCallback,
            state: Int,
            callback: IStatusCallback
        ) {
            engine.registerReceiveSurface(transferCallback, state)
            completeStatus(callback, Status.SUCCESS)
        }

        override fun unregisterReceiveSurface(
            transferCallback: ITransferUpdateCallback,
            callback: IStatusCallback
        ) {
            engine.unregisterReceiveSurface(transferCallback)
            completeStatus(callback, Status.SUCCESS)
        }

        override fun sendPayload(
            shareTarget: ShareTarget,
            files: MutableList<FileAttachment>?,
            texts: MutableList<TextAttachment>?,
            wifiCredentials: MutableList<WifiCredentialsAttachment>?,
            callback: IStatusCallback
        ) {
            try {
                engine.sendPayload(
                    shareTarget,
                    files ?: emptyList(),
                    texts ?: emptyList(),
                    wifiCredentials ?: emptyList()
                )
                completeStatus(callback, Status.SUCCESS)
            } catch (_: IllegalArgumentException) {
                completeStatus(callback, Status(SharingStatusCodes.STATUS_INVALID_ARGUMENT))
            }
        }

        override fun accept(shareTarget: ShareTarget, callback: IStatusCallback) {
            engine.accept(shareTarget)
            completeStatus(callback, Status.SUCCESS)
        }

        override fun reject(shareTarget: ShareTarget, callback: IStatusCallback) {
            engine.reject(shareTarget)
            completeStatus(callback, Status.SUCCESS)
        }

        override fun cancel(shareTarget: ShareTarget, callback: IStatusCallback) {
            engine.cancel(shareTarget)
            completeStatus(callback, Status.SUCCESS)
        }

        override fun getQrCodeUrl(callback: IStringCallback) {
            try {
                callback.onResult(Status.SUCCESS, engine.getOrCreateReceiveQrUrl())
            } catch (_: RemoteException) {
            }
        }

        override fun setScannedQrCodeUrl(qrUrl: String?, callback: IStatusCallback) {
            val ok = engine.setScannedPeerQrUrl(qrUrl)
            completeStatus(
                callback,
                if (ok || qrUrl.isNullOrBlank()) Status.SUCCESS else Status(SharingStatusCodes.STATUS_INVALID_ARGUMENT)
            )
        }

        private fun completeStatus(callback: IStatusCallback, status: Status) {
            try {
                callback.onResult(status)
            } catch (_: RemoteException) {
            }
        }
    }

    companion object {
        private const val LOG_TAG = "NearbySharingService"
    }
}
