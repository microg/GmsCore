/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.Context
import android.util.Log
import com.squareup.wire.GrpcClient
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import okhttp3.OkHttpClient
import org.microg.gms.common.Constants
import org.microg.gms.constellation.core.proto.PhoneDeviceVerificationClient
import org.microg.gms.constellation.core.proto.PhoneNumberClient
import java.util.concurrent.TimeUnit

object RpcClient {
    private const val TAG = "ConstellationRpc"
    private const val API_KEY = "AIzaSyAP-gfH3qvi6vgHZbSYwQ_XHqV_mXHhzIk"
    private const val BASE_URL = "https://phonedeviceverification-pa.googleapis.com/"

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("X-Goog-Api-Key", API_KEY)
                .header("X-Android-Package", Constants.GMS_PACKAGE_NAME)
                .header("X-Android-Cert", Constants.GMS_PACKAGE_SIGNATURE_SHA1.uppercase())
                .build()
            chain.proceed(request)
        }
        .build()

    private val grpcClient: GrpcClient = GrpcClient.Builder()
        .client(okHttpClient)
        // PhoneDeviceVerification rejects gzip-compressed gRPC request payloads.
        .minMessageToCompress(Long.MAX_VALUE)
        .baseUrl(BASE_URL)
        .build()

    val phoneDeviceVerificationClient: PhoneDeviceVerificationClient =
        grpcClient.create<PhoneDeviceVerificationClient>()

    val phoneNumberClient: PhoneNumberClient =
        grpcClient.create<PhoneNumberClient>()

    /**
     * Executes a Constellation gRPC call, evicting stale DroidGuard cache and retrying once
     * with fresh/reduced signals if the backend rejects the cached token with PERMISSION_DENIED
     * or UNAUTHENTICATED.
     */
    suspend fun <T> executeWithDroidGuardRetry(
        context: Context,
        rpcName: String,
        callBlock: suspend (stripDroidGuardOnRetry: Boolean) -> T
    ): T {
        val hadCachedToken = ConstellationStateStore.loadDroidGuardToken(context) != null
        return try {
            callBlock(false)
        } catch (e: GrpcException) {
            if (e.grpcStatus == GrpcStatus.PERMISSION_DENIED ||
                e.grpcStatus == GrpcStatus.UNAUTHENTICATED
            ) {
                Log.w(TAG, "$rpcName rejected with ${e.grpcStatus.name}; clearing cached DroidGuard token")
                ConstellationStateStore.clearDroidGuardToken(context)
                return callBlock(!hadCachedToken)
            }
            throw e
        }
    }
}
