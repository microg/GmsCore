/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.Context
import com.squareup.wire.GrpcClient
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import org.microg.gms.common.Constants
import org.microg.gms.constellation.core.proto.GetConsentRequest
import org.microg.gms.constellation.core.proto.GetConsentResponse
import org.microg.gms.constellation.core.proto.GetVerifiedPhoneNumbersRequest
import org.microg.gms.constellation.core.proto.GetVerifiedPhoneNumbersResponse
import org.microg.gms.constellation.core.proto.PhoneDeviceVerificationClient
import org.microg.gms.constellation.core.proto.PhoneNumberClient
import org.microg.gms.constellation.core.proto.ProceedRequest
import org.microg.gms.constellation.core.proto.ProceedResponse
import org.microg.gms.constellation.core.proto.RequestHeader
import org.microg.gms.constellation.core.proto.RequestTrigger
import org.microg.gms.constellation.core.proto.SetConsentRequest
import org.microg.gms.constellation.core.proto.SetConsentResponse
import org.microg.gms.constellation.core.proto.SyncRequest
import org.microg.gms.constellation.core.proto.SyncResponse
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

class ConstellationTransport(
    private val context: Context,
    val storage: ConstellationStorage = ConstellationStorage(context),
    val credentials: ConstellationCredentials = ConstellationCredentials(context, storage),
    val signalCollector: DeviceSignalCollector = DeviceSignalCollector(context)
) {
    private val baseOkHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    private suspend fun buildGrpcClient(): GrpcClient {
        val spatulaHeader = credentials.fetchSpatulaHeaderBestEffort()
        val certUpper = Constants.GMS_PACKAGE_SIGNATURE_SHA1.uppercase(Locale.US)
        val headerInterceptor = Interceptor { chain ->
            val builder = chain.request().newBuilder()
                .header(HEADER_API_KEY, API_KEY)
                .header(HEADER_ANDROID_PACKAGE, Constants.GMS_PACKAGE_NAME)
                .header(HEADER_ANDROID_CERT, certUpper)
            if (!spatulaHeader.isNullOrEmpty()) {
                builder.header(HEADER_SPATULA, spatulaHeader)
            }
            chain.proceed(builder.build())
        }
        val client = baseOkHttpClient.newBuilder()
            .addInterceptor(headerInterceptor)
            .build()

        return GrpcClient.Builder()
            .client(client)
            .baseUrl(ENDPOINT_URL)
            // Backend rejects gzip-compressed gRPC frames; disable request compression.
            .minMessageToCompress(Long.MAX_VALUE)
            .build()
    }

    suspend fun buildRequestHeader(
        iidToken: String,
        rpcName: String,
        sessionId: String = UUID.randomUUID().toString(),
        triggerType: RequestTrigger.Type = RequestTrigger.Type.TRIGGER_API_CALL,
        sims: List<SimDescriptor> = signalCollector.collectActiveSims()
    ): RequestHeader {
        val deviceId = credentials.buildDeviceId(iidToken)
        val publicKeyBytes = if (!storage.isPublicKeyAcknowledged()) {
            credentials.getKeyPair().public.encoded
        } else {
            null
        }
        val dgSignals = credentials.fetchDroidGuardSignals(iidToken, rpcName)
        val clientInfo = signalCollector.buildClientInfo(
            deviceId = deviceId,
            publicKeyBytes = publicKeyBytes,
            droidGuardSignals = dgSignals,
            sims = sims
        )
        val clientAuth = credentials.buildClientAuth(iidToken)
        return RequestHeader(
            client_info = clientInfo,
            client_auth = clientAuth,
            session_id = sessionId,
            trigger = RequestTrigger(type = triggerType)
        )
    }

    suspend fun sync(request: SyncRequest): SyncResponse {
        val client = buildGrpcClient().create(PhoneDeviceVerificationClient::class)
        val response = client.Sync().execute(request)
        storage.setPublicKeyAcknowledged(true)
        persistTokens(response.droidguard_token?.token, VerificationStatusMapper.timestampToMillis(response.droidguard_token?.ttl))
        if (response.verification_tokens.isNotEmpty()) {
            storage.saveVerificationTokens(response.verification_tokens)
        }
        val nextSyncMs = VerificationStatusMapper.timestampToMillis(response.next_sync_time?.timestamp)
        if (nextSyncMs > 0L) storage.saveNextSyncTimeMillis(nextSyncMs)
        return response
    }

    suspend fun proceed(request: ProceedRequest): ProceedResponse {
        val client = buildGrpcClient().create(PhoneDeviceVerificationClient::class)
        val response = client.Proceed().execute(request)
        storage.setPublicKeyAcknowledged(true)
        persistTokens(response.droidguard_token?.token, VerificationStatusMapper.timestampToMillis(response.droidguard_token?.ttl))
        val nextSyncMs = VerificationStatusMapper.timestampToMillis(response.next_sync_time?.timestamp)
        if (nextSyncMs > 0L) storage.saveNextSyncTimeMillis(nextSyncMs)
        return response
    }

    suspend fun getConsent(request: GetConsentRequest): GetConsentResponse {
        val client = buildGrpcClient().create(PhoneDeviceVerificationClient::class)
        val response = client.GetConsent().execute(request)
        storage.setPublicKeyAcknowledged(true)
        persistTokens(response.droidguard_token?.token, VerificationStatusMapper.timestampToMillis(response.droidguard_token?.ttl))
        return response
    }

    suspend fun setConsent(request: SetConsentRequest): SetConsentResponse {
        val client = buildGrpcClient().create(PhoneDeviceVerificationClient::class)
        val response = client.SetConsent().execute(request)
        storage.setPublicKeyAcknowledged(true)
        return response
    }

    suspend fun getVerifiedPhoneNumbers(request: GetVerifiedPhoneNumbersRequest): GetVerifiedPhoneNumbersResponse {
        val client = buildGrpcClient().create(PhoneNumberClient::class)
        val response = client.GetVerifiedPhoneNumbers().execute(request)
        storage.setPublicKeyAcknowledged(true)
        return response
    }

    private fun persistTokens(dgToken: String?, ttlMillis: Long) {
        if (!dgToken.isNullOrEmpty()) {
            storage.saveDroidGuardToken(dgToken, ttlMillis)
        }
    }

    companion object {
        const val ENDPOINT_URL = "https://phonedeviceverification-pa.googleapis.com/"
        const val API_KEY = "AIzaSyAP-gfH3qvi6vgHZbSYwQ_XHqV_mXHhzIk"
        private const val HEADER_API_KEY = "X-Goog-Api-Key"
        private const val HEADER_ANDROID_PACKAGE = "X-Android-Package"
        private const val HEADER_ANDROID_CERT = "X-Android-Cert"
        private const val HEADER_SPATULA = "X-Goog-Spatula"
        private const val TIMEOUT_SECONDS = 60L
    }
}
