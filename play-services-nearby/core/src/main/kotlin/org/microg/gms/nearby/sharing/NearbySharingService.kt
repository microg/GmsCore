/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.content.Context
import android.content.Intent
import android.os.Build.VERSION.SDK_INT
import com.google.android.gms.common.Feature
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.api.internal.IStatusCallback
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.nearby.sharing.ShareTarget
import com.google.android.gms.nearby.sharing.SharingStatusCodes
import com.google.android.gms.nearby.sharing.internal.IBooleanStatusCallback
import com.google.android.gms.nearby.sharing.internal.IIntStatusCallback
import com.google.android.gms.nearby.sharing.internal.INearbySharingService
import com.google.android.gms.nearby.sharing.internal.IShareTargetDiscoveredCallback
import com.google.android.gms.nearby.sharing.internal.IStringStatusCallback
import com.google.android.gms.nearby.sharing.internal.ITransferUpdateCallback
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils

class NearbySharingService : BaseService(TAG, GmsService.NEARBY, GmsService.NEARBY_SHARING) {
    override fun handleServiceRequest(
        callback: IGmsCallbacks,
        request: GetServiceRequest,
        service: GmsService,
    ) {
        PackageUtils.getAndCheckCallingPackage(this, request.packageName)
        if (SDK_INT < 21) {
            callback.onPostInitComplete(SharingStatusCodes.SHARING_UNSUPPORTED, null, null)
            return
        }
        val impl = NearbySharingServiceImpl(applicationContext)
        callback.onPostInitCompleteWithConnectionInfo(
            CommonStatusCodes.SUCCESS,
            impl.asBinder(),
            ConnectionInfo().apply {
                features = arrayOf(
                    Feature("nearby_sharing", 3L),
                    Feature("nearby_sharing_qr_code", 1L),
                )
            }
        )
    }

    companion object {
        private const val TAG = "NearbySharingSvc"
    }
}

internal class NearbySharingServiceImpl(
    context: Context,
) : INearbySharingService.Stub() {
    private val controller = NearbySharingController.getInstance(context)

    override fun isEnabled(callback: IBooleanStatusCallback?) {
        callback?.onResult(Status.SUCCESS, controller.preferences.enabled)
    }

    override fun setEnabled(enabled: Boolean, callback: IStatusCallback?) {
        controller.preferences.enabled = enabled
        controller.refreshRadioState()
        callback?.onResult(Status.SUCCESS)
    }

    override fun getVisibility(callback: IIntStatusCallback?) {
        callback?.onResult(Status.SUCCESS, controller.preferences.visibility)
    }

    override fun setVisibility(visibility: Int, callback: IStatusCallback?) {
        controller.preferences.visibility = visibility
        controller.refreshRadioState(forceRestartAdvertising = true)
        callback?.onResult(Status.SUCCESS)
    }

    override fun getDeviceName(callback: IStringStatusCallback?) {
        callback?.onResult(Status.SUCCESS, controller.preferences.deviceName)
    }

    override fun setDeviceName(deviceName: String?, callback: IStatusCallback?) {
        if (deviceName.isNullOrBlank()) {
            callback?.onResult(Status(CommonStatusCodes.DEVELOPER_ERROR, "Device name cannot be blank"))
            return
        }
        controller.preferences.deviceName = deviceName
        controller.refreshRadioState(forceRestartAdvertising = true)
        callback?.onResult(Status.SUCCESS)
    }

    override fun registerSendSurface(
        transferCallback: ITransferUpdateCallback?,
        discoveryCallback: IShareTargetDiscoveredCallback?,
        state: Int,
        callback: IStatusCallback?,
    ) {
        if (transferCallback == null || discoveryCallback == null) {
            callback?.onResult(Status(CommonStatusCodes.DEVELOPER_ERROR, "Missing surface callbacks"))
            return
        }
        controller.registerSendSurface(transferCallback, discoveryCallback, state)
        callback?.onResult(Status.SUCCESS)
    }

    override fun unregisterSendSurface(
        transferCallback: ITransferUpdateCallback?,
        callback: IStatusCallback?,
    ) {
        if (transferCallback != null) {
            controller.unregisterSendSurface(transferCallback)
        }
        callback?.onResult(Status.SUCCESS)
    }

    override fun registerReceiveSurface(
        transferCallback: ITransferUpdateCallback?,
        state: Int,
        callback: IStatusCallback?,
    ) {
        if (transferCallback == null) {
            callback?.onResult(Status(CommonStatusCodes.DEVELOPER_ERROR, "Missing transfer callback"))
            return
        }
        controller.registerReceiveSurface(transferCallback, state)
        callback?.onResult(Status.SUCCESS)
    }

    override fun unregisterReceiveSurface(
        transferCallback: ITransferUpdateCallback?,
        callback: IStatusCallback?,
    ) {
        if (transferCallback != null) {
            controller.unregisterReceiveSurface(transferCallback)
        }
        callback?.onResult(Status.SUCCESS)
    }

    override fun send(target: ShareTarget?, shareIntent: Intent?, callback: IStatusCallback?) {
        if (target == null || shareIntent == null) {
            callback?.onResult(Status(CommonStatusCodes.DEVELOPER_ERROR, "Missing target or shareIntent"))
            return
        }
        val code = controller.sendToTarget(target, shareIntent)
        callback?.onResult(Status(code))
    }

    override fun accept(target: ShareTarget?, callback: IStatusCallback?) {
        if (target == null) {
            callback?.onResult(Status(CommonStatusCodes.DEVELOPER_ERROR, "Missing target"))
            return
        }
        callback?.onResult(Status(controller.acceptIncoming(target.id)))
    }

    override fun reject(target: ShareTarget?, callback: IStatusCallback?) {
        if (target == null) {
            callback?.onResult(Status(CommonStatusCodes.DEVELOPER_ERROR, "Missing target"))
            return
        }
        callback?.onResult(Status(controller.rejectIncoming(target.id)))
    }

    override fun cancel(target: ShareTarget?, callback: IStatusCallback?) {
        if (target == null) {
            callback?.onResult(Status(CommonStatusCodes.DEVELOPER_ERROR, "Missing target"))
            return
        }
        callback?.onResult(Status(controller.cancelTransfer(target.id)))
    }

    override fun open(target: ShareTarget?, callback: IStatusCallback?) {
        if (target == null) {
            callback?.onResult(Status(CommonStatusCodes.DEVELOPER_ERROR, "Missing target"))
            return
        }
        callback?.onResult(Status(controller.openCompletedTarget(target)))
    }

    override fun setQrCodeUrl(qrCodeUrl: String?, callback: IStatusCallback?) {
        if (qrCodeUrl.isNullOrBlank() || !controller.applyScannedQrUrl(qrCodeUrl)) {
            callback?.onResult(Status(SharingStatusCodes.SHARING_INVALID_QR_CODE, "Invalid Quick Share QR URL"))
            return
        }
        callback?.onResult(Status.SUCCESS)
    }

    override fun getQrCodeUrl(callback: IStringStatusCallback?) {
        val url = controller.generateOrGetReceiverQrUrl()
        callback?.onResult(Status.SUCCESS, url)
    }
}
