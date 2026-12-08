/*
 * SPDX-FileCopyrightText: 2021 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.droidguard.core

import android.util.Log
import com.google.android.gms.droidguard.DroidGuardChimeraService
import com.google.android.gms.droidguard.internal.DroidGuardResultsRequest
import com.google.android.gms.droidguard.internal.IDroidGuardCallbacks
import com.google.android.gms.droidguard.internal.IDroidGuardHandle
import com.google.android.gms.droidguard.internal.IDroidGuardService
import java.util.concurrent.Executors

class DroidGuardServiceImpl(private val service: DroidGuardChimeraService, private val packageName: String) : IDroidGuardService.Stub() {
    override fun guard(callbacks: IDroidGuardCallbacks?, flow: String?, map: MutableMap<Any?, Any?>?) {
        Log.d(TAG, "guard($flow)")
        guardWithRequest(callbacks, flow, map, null)
    }

    override fun guardWithRequest(callbacks: IDroidGuardCallbacks?, flow: String?, map: MutableMap<Any?, Any?>?, request: DroidGuardResultsRequest?) {
        Log.d(TAG, "guardWithRequest($flow)")
        val snapshotInput = map?.let { HashMap<Any?, Any?>(it) } ?: HashMap()
        val effectiveRequest = request ?: DroidGuardResultsRequest()
        guardExecutor.execute {
            val handle = getHandle()
            val result = try {
                val initReply = handle.initWithRequest(flow, effectiveRequest)
                try {
                    handle.snapshot(snapshotInput)
                } finally {
                    runCatching { initReply?.pfd?.close() }
                }
            } catch (e: Exception) {
                Log.w(TAG, "guardWithRequest($flow) failed", e)
                FallbackCreator.create(flow, service, snapshotInput, e)
            } finally {
                runCatching { handle.close() }
            }
            try {
                callbacks?.onResult(result)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to deliver DroidGuard result for $flow", e)
            }
        }
    }

    override fun getHandle(): IDroidGuardHandle {
        Log.d(TAG, "getHandle()")
        return when (DroidGuardPreferences.getMode(service)) {
            DroidGuardPreferences.Mode.Embedded -> DroidGuardHandleImpl(service, packageName, service.b, service.b(packageName))
            DroidGuardPreferences.Mode.Network -> RemoteHandleImpl(service, packageName)
        }
    }

    override fun getClientTimeoutMillis(): Int {
        Log.d(TAG, "getClientTimeoutMillis()")
        return 60000
    }

    companion object {
        const val TAG = "GmsGuardServiceImpl"
        private val guardExecutor = Executors.newCachedThreadPool()
    }
}
