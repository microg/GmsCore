/**
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.fitness.service.recording

import com.google.android.gms.fitness.service.FITNESS_FEATURES
import android.content.Context
import android.os.Parcel
import android.util.Log
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.fitness.FitnessStatusCodes
import com.google.android.gms.fitness.data.DataType
import com.google.android.gms.fitness.internal.IGoogleFitRecordingApi
import com.google.android.gms.fitness.request.ListSubscriptionsRequest
import com.google.android.gms.fitness.request.SubscribeRequest
import com.google.android.gms.fitness.request.UnsubscribeRequest
import com.google.android.gms.fitness.service.FitnessStepRecorder
import com.google.android.gms.fitness.result.ListSubscriptionsResult
import com.google.android.gms.fitness.service.enforceActivityRecognitionPermission
import com.google.android.gms.fitness.service.fitnessAccountName
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.warnOnTransactionIssues

private const val TAG = "FitRecordingBroker"

class FitRecordingBroker : BaseService(TAG, GmsService.FIT_RECORDING) {

    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request.packageName)
            ?: throw IllegalArgumentException("Missing package name")
        Log.d(TAG, "handleServiceRequest: packageName: $packageName")
        FitnessStepRecorder.resume(this)
        callback.onPostInitCompleteWithConnectionInfo(CommonStatusCodes.SUCCESS, FitRecordingBrokerImpl(applicationContext, request.account.fitnessAccountName, packageName),
            ConnectionInfo().apply {
                features = FITNESS_FEATURES
            })
    }

}

class FitRecordingBrokerImpl(
    private val context: Context,
    private val accountName: String?,
    private val packageName: String
) : IGoogleFitRecordingApi.Stub() {

    override fun subscribe(request: SubscribeRequest) {
        Log.d(TAG, "subscribe request: $request")
        val dataType = request.subscription.dataType ?: request.subscription.dataSource?.dataType
        val status = if (dataType?.name == DataType.TYPE_STEP_COUNT_DELTA.name) {
            context.enforceActivityRecognitionPermission(packageName)
            if (FitnessStepRecorder.subscribe(context, accountName, packageName, request.subscription)) {
                Status.SUCCESS
            } else {
                Status(FitnessStatusCodes.TRANSIENT_ERROR)
            }
        } else {
            Status(FitnessStatusCodes.SUCCESS_NO_DATA_SOURCES)
        }
        return request.callback.onResult(status)
    }

    override fun unsubscribe(request: UnsubscribeRequest) {
        Log.d(TAG, "unsubscribe request: $request")
        FitnessStepRecorder.unsubscribe(context, accountName, packageName, request.dataType, request.dataSource)
        request.callback.onResult(Status.SUCCESS)
    }

    override fun listSubscriptions(request: ListSubscriptionsRequest) {
        Log.d(TAG, "listSubscriptions request: $request")
        return request.callback.onListSubscriptions(ListSubscriptionsResult(
            FitnessStepRecorder.subscriptions(context, accountName, packageName, request.dataType), Status.SUCCESS
        ))
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }
}
