/**
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.fitness.service.sessions;

import com.google.android.gms.fitness.service.FITNESS_FEATURES
import android.os.Parcel
import android.util.Log
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.fitness.FitnessStatusCodes
import com.google.android.gms.fitness.internal.IGoogleFitSessionsApi
import com.google.android.gms.fitness.request.SessionInsertRequest
import com.google.android.gms.fitness.request.SessionReadRequest
import com.google.android.gms.fitness.request.SessionRegistrationRequest
import com.google.android.gms.fitness.request.SessionStartRequest
import com.google.android.gms.fitness.request.SessionStopRequest
import com.google.android.gms.fitness.request.SessionUnregistrationRequest
import com.google.android.gms.fitness.result.SessionReadResult
import com.google.android.gms.fitness.result.SessionStopResult
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.utils.warnOnTransactionIssues
import kotlin.collections.emptyList

private const val TAG = "FitSessionsBroker"

class FitSessionsBroker : BaseService(TAG, GmsService.FIT_SESSIONS) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        callback.onPostInitCompleteWithConnectionInfo(CommonStatusCodes.SUCCESS, FitSessionsBrokerImpl(),
            ConnectionInfo().apply {
                features = FITNESS_FEATURES
            })
    }
}

class FitSessionsBrokerImpl : IGoogleFitSessionsApi.Stub() {
    override fun startRequest(request: SessionStartRequest?) {
        Log.d(TAG, "Not implemented startRequest: $request")
        runCatching { request?.callback?.onResult(Status(FitnessStatusCodes.TRANSIENT_ERROR)) }
    }

    override fun stopRequest(request: SessionStopRequest?) {
        Log.d(TAG, "Not implemented stopRequest: $request")
        runCatching { request?.callback?.onResult(SessionStopResult(Status(FitnessStatusCodes.TRANSIENT_ERROR), emptyList())) }
    }

    override fun insertRequest(request: SessionInsertRequest?) {
        Log.d(TAG, "Not implemented insertRequest: $request")
        runCatching { request?.callback?.onResult(Status(FitnessStatusCodes.TRANSIENT_ERROR)) }
    }

    override fun readRequest(request: SessionReadRequest?) {
        Log.d(TAG, "Not implemented readRequest: $request")
        runCatching { request?.callback?.onResult(SessionReadResult(emptyList(), emptyList(), Status.SUCCESS)) }
    }

    override fun registrationRequest(request: SessionRegistrationRequest?) {
        Log.d(TAG, "Not implemented registrationRequest: $request")
        runCatching { request?.callback?.onResult(Status(FitnessStatusCodes.TRANSIENT_ERROR)) }
    }

    override fun unRegistrationRequest(request: SessionUnregistrationRequest?) {
        Log.d(TAG, "Not implemented unRegistrationRequest: $request")
        runCatching { request?.callback?.onResult(Status(FitnessStatusCodes.TRANSIENT_ERROR)) }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }
}