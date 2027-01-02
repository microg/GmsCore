/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.securedatatransfer

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.content.pm.PackageManager
import android.util.Base64
import android.util.Log
import com.android.vending.AUTH_TOKEN_SCOPE
import com.android.vending.VendingPreferences
import com.android.vending.buildRequestHeaderBytes
import com.android.vending.buildRequestHeaders
import com.android.vending.getAuthToken
import com.android.vending.makeTimestamp
import com.google.android.finsky.AuthTokenWrapper
import com.google.android.finsky.ClientKey
import com.google.android.finsky.DeviceIntegrityWrapper
import com.google.android.finsky.ExpressIntegrityResponse
import com.google.android.finsky.INTERMEDIATE_INTEGRITY_HARD_EXPIRATION
import com.google.android.finsky.IntegrityAdvice
import com.google.android.finsky.IntermediateIntegrityRequest
import com.google.android.finsky.IntermediateIntegrityResponse
import com.google.android.finsky.IntermediateIntegritySession
import com.google.android.finsky.PlayCoreVersion
import com.google.android.finsky.PlayProtectDetails
import com.google.android.finsky.PlayProtectState
import com.google.android.finsky.RESULT_UN_AUTH
import com.google.android.finsky.SIGNING_FLAGS
import com.google.android.finsky.TestErrorType
import com.google.android.finsky.buildClientKeyExtend
import com.google.android.finsky.buildInstallSourceMetaData
import com.google.android.finsky.encodeBase64
import com.google.android.finsky.ensureContainsLockBootloader
import com.google.android.finsky.expressintegrityservice.DeviceIntegrity
import com.google.android.finsky.expressintegrityservice.DeviceIntegrityResponse
import com.google.android.finsky.expressintegrityservice.ExpressIntegritySession
import com.google.android.finsky.expressintegrityservice.IntermediateIntegrity
import com.google.android.finsky.expressintegrityservice.IntermediateIntegrityResponseData
import com.google.android.finsky.expressintegrityservice.PackageInformation
import com.google.android.finsky.getExpirationTime
import com.google.android.finsky.getIntegrityRequestWrapper
import com.google.android.finsky.getPackageInfoCompat
import com.google.android.finsky.md5
import com.google.android.finsky.readAes128GcmBuilderFromClientKey
import com.google.android.finsky.requestIntermediateIntegrity
import com.google.android.finsky.sha256
import com.google.android.finsky.signaturesCompat
import com.google.android.finsky.updateExpressAuthTokenWrapper
import com.google.android.finsky.updateExpressClientKey
import com.google.android.finsky.updateExpressSessionTime
import com.google.android.finsky.updateLocalExpressFilePB
import com.google.android.finsky.validateIntermediateIntegrityResponse
import io.ktor.client.plugins.ClientRequestException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.ByteString.Companion.toByteString
import org.microg.vending.billing.DEFAULT_ACCOUNT_TYPE
import org.microg.vending.billing.GServices
import org.microg.vending.billing.acquireFreeAppLicense
import org.microg.vending.billing.core.HttpClient
import org.microg.vending.proto.Timestamp
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.Key
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

private const val TAG = "SecureDataTransfer"

internal class SecureDataTransferException(message: String, val grpcStatus: Int? = null) : IOException(message)

internal data class SecureDataAuthResolution(
    val accountName: String,
    val authToken: String,
)

/**
 * Play Store gateway adapter (PSGA) client for `DistributionService/GetApplicationsSecureData`,
 * fetching PairIP VM anti-tamper keys bound to a Play Integrity standard token minted for the Play Store project.
 */
internal object SecureDataTransferClient {
    const val CLOUD_PROJECT_NUMBER = 681319497667L
    const val GET_APPLICATIONS_SECURE_DATA_URL =
        "https://playstoregatewayadapter-pa.googleapis.com/play.gateway.adapter.phonesky.DistributionService/GetApplicationsSecureData"

    const val STATUS_SUCCESS = 1
    const val STATUS_NOT_TRUSTED = 2
    const val STATUS_ENCRYPTION_KEY_NOT_REQUIRED = 3
    const val STATUS_NOT_LICENSED = 4

    private const val GRPC_CONTENT_TYPE = "application/grpc"
    private const val GRPC_STATUS_UNAUTHENTICATED = 16
    internal const val REQUEST_HEADER_EXTENSION = "x-goog-ext-481690214-bin"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .build()
    }

    suspend fun getAntiTamperKeyData(
        context: Context,
        packageName: String,
        versionCode: Int,
        wrappingKey: ByteArray?,
    ): AntiTamperEncryptionKeyData = withContext(Dispatchers.IO) {
        val androidId = GServices.getString(context.contentResolver, "android_id", "1")?.toLongOrNull() ?: 1L
        val auth = resolveAuth(context, packageName)
        val wrapping = wrappingKey?.takeIf { it.isNotEmpty() }
        val requestHash = computeRequestHash(androidId, wrapping, listOf(packageName to versionCode))
        val integrityToken = mintIntegrityToken(context, requestHash, auth)

        val request = GetApplicationsSecureDataRequest.Builder()
            .requests(
                listOf(
                    ApplicationSecureDataRequest.Builder()
                        .package_name(packageName)
                        .version_code(versionCode)
                        .anti_tamper_key_request(AntiTamperEncryptionKeyRequest())
                        .build()
                )
            )
            .apply { if (wrapping != null) wrapping_key(wrapping.toByteString()) }
            .integrity_token(integrityToken)
            .build()
        val requestHeader = buildRequestHeaderBytes(androidId)
        val headers = gatewayHeaders(buildRequestHeaders(auth.authToken, androidId, header = requestHeader), requestHeader)
        val httpRequest = Request.Builder()
            .url(GET_APPLICATIONS_SECURE_DATA_URL)
            .post(encodeGrpcFrame(request.encode()).toRequestBody(GRPC_CONTENT_TYPE.toMediaType()))
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()

        val message = httpClient.newCall(httpRequest).await().use { response ->
            val body = response.body?.bytes() ?: ByteArray(0)
            val trailers = runCatching { response.trailers() }.getOrNull()
            val grpcStatusHeader = trailers?.get("grpc-status") ?: response.header("grpc-status")
            val grpcStatusInt = grpcStatusHeader?.trim()?.toIntOrNull()
            if (response.code == 401 || grpcStatusInt == GRPC_STATUS_UNAUTHENTICATED) {
                invalidateAuthToken(context, auth)
            }
            decodeUnaryResponse(
                httpCode = response.code,
                body = body,
                grpcStatus = grpcStatusHeader,
                grpcMessage = trailers?.get("grpc-message") ?: response.header("grpc-message"),
            )
        }
        val responses = GetApplicationsSecureDataResponse.ADAPTER.decode(message).responses
        val entry = responses.firstOrNull { it.package_name == packageName && it.version_code == versionCode }
            ?: responses.firstOrNull { it.package_name == packageName }
            ?: responses.singleOrNull()
        val keyData = entry?.anti_tamper_key_data
            ?: throw SecureDataTransferException("No anti-tamper key data for $packageName:$versionCode")
        Log.i(
            TAG,
            "Anti-tamper key data for $packageName:$versionCode: status=${keyData.status}, " +
                "protection key=${protectionKeyMode(keyData)}, authenticated=${auth.authToken.isNotEmpty()}"
        )
        keyData
    }

    fun computeRequestHash(androidId: Long, wrappingSpki: ByteArray?, apps: List<Pair<String, Int>>): String {
        val digest = MessageDigest.getInstance("SHA-512")
        digest.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(androidId).array())
        if (wrappingSpki != null && wrappingSpki.isNotEmpty()) digest.update(wrappingSpki)
        val entries = apps.map { (pkg, vc) -> "${pkg.lowercase(Locale.ROOT)}${vc}4" }.sorted().joinToString(",")
        digest.update(entries.toByteArray(Charsets.UTF_8))
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun decryptKeyPayload(payload: ByteArray, protectionKey: Key): ByteArray {
        if (payload.size <= GCM_IV_BYTES + GCM_TAG_BITS / 8) {
            throw GeneralSecurityException("Encrypted key payload too short: ${payload.size} bytes")
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, protectionKey, GCMParameterSpec(GCM_TAG_BITS, payload, 0, GCM_IV_BYTES))
        return cipher.doFinal(payload, GCM_IV_BYTES, payload.size - GCM_IV_BYTES)
    }

    fun gatewayHeaders(playHeaders: Map<String, String>, requestHeader: ByteArray): Map<String, String> =
        playHeaders.filterKeys { !it.equals("Connection", ignoreCase = true) && !it.equals("X-PS-RH", ignoreCase = true) } +
            mapOf(
                "te" to "trailers",
                REQUEST_HEADER_EXTENSION to encodeStandardBase64NoPadding(requestHeader),
            )

    private fun encodeStandardBase64NoPadding(bytes: ByteArray): String =
        runCatching { Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.NO_PADDING) }
            .getOrNull()
            ?: java.util.Base64.getEncoder().withoutPadding().encodeToString(bytes)

    fun encodeGrpcFrame(message: ByteArray): ByteArray =
        ByteBuffer.allocate(5 + message.size).put(0.toByte()).putInt(message.size).put(message).array()

    fun decodeUnaryResponse(httpCode: Int, body: ByteArray, grpcStatus: String?, grpcMessage: String?): ByteArray {
        val status = grpcStatus?.trim()?.toIntOrNull()
        if (status != null && status != 0) {
            throw SecureDataTransferException("gRPC status $status: ${decodeGrpcMessage(grpcMessage)}", status)
        }
        if (httpCode != 200) throw SecureDataTransferException("HTTP $httpCode")
        if (body.size < 5) throw SecureDataTransferException("Empty gRPC response (${body.size} bytes)")
        if (body[0].toInt() != 0) throw SecureDataTransferException("Compressed gRPC response")
        val length = ByteBuffer.wrap(body, 1, 4).int
        if (length < 0 || body.size - 5 < length) {
            throw SecureDataTransferException("Truncated gRPC response: $length of ${body.size - 5} bytes")
        }
        return body.copyOfRange(5, 5 + length)
    }

    fun decodeGrpcMessage(value: String?): String {
        if (value.isNullOrEmpty()) return ""
        val bytes = ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            val high = if (value[i] == '%' && i + 2 < value.length) value[i + 1].digitToIntOrNull(16) else null
            val low = if (high != null) value[i + 2].digitToIntOrNull(16) else null
            if (high != null && low != null) {
                bytes.write(high * 16 + low)
                i += 3
            } else {
                bytes.write(value[i].toString().toByteArray(Charsets.UTF_8))
                i++
            }
        }
        return bytes.toString("UTF-8")
    }

    internal fun protectionKeyMode(keyData: AntiTamperEncryptionKeyData): String = when {
        keyData.wrapped_protection_key != null -> "wrapped"
        keyData.unwrapped_protection_key != null -> "unwrapped"
        else -> "none"
    }

    private suspend fun mintIntegrityToken(context: Context, requestHash: String, auth: SecureDataAuthResolution): String {
        val packageName = context.packageName
        val packageInfo = context.packageManager.getPackageInfoCompat(packageName, SIGNING_FLAGS)
        val warmUpSession = ExpressIntegritySession(
            packageName = packageName,
            cloudProjectNumber = CLOUD_PROJECT_NUMBER,
            sessionId = Random.nextLong(),
            requestHash = null,
            originatingWarmUpSessionId = 0L,
            verdictOptOut = null,
            webViewRequestMode = 0,
        )
        updateExpressSessionTime(context, warmUpSession, refreshWarmUpMethodTime = true, refreshRequestMethodTime = false)
        val clientKey = updateExpressClientKey(context)
        val expressFile = updateExpressAuthTokenWrapper(
            context = context,
            expressIntegritySession = warmUpSession,
            authToken = auth.authToken,
            clientKey = clientKey,
        )
        val tokenWrapper = expressFile.tokenWrapper ?: AuthTokenWrapper()
        val deviceIntegrityWrapper = tokenWrapper.deviceIntegrityWrapper ?: DeviceIntegrityWrapper()
        val deviceIntegrity = DeviceIntegrity(
            tokenWrapper.clientKey ?: ClientKey(),
            deviceIntegrityWrapper.deviceIntegrityToken,
            deviceIntegrityWrapper.creationTime ?: Timestamp(),
            tokenWrapper.lastManualSoftRefreshTime ?: Timestamp(),
        )
        if (deviceIntegrity.deviceIntegrityToken?.size == 0 || deviceIntegrity.clientKey?.keySetHandle?.size == 0) {
            throw SecureDataTransferException("DroidGuard token is empty")
        }
        val deviceKeyMd5 = Base64.encodeToString(
            deviceIntegrity.clientKey?.keySetHandle?.md5()?.toByteArray(),
            Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE
        )
        val deviceIntegrityResponse = DeviceIntegrityResponse(
            deviceIntegrity, false, deviceKeyMd5, expressFile.expiredDeviceKey ?: ClientKey()
        )
        val packageInformation = PackageInformation(
            packageInfo.signaturesCompat.map {
                it.toByteArray().sha256().encodeBase64(noPadding = true, noWrap = true, urlSafe = true)
            },
            packageInfo.versionCode,
        )
        val clientKeyExtend = buildClientKeyExtend(context, warmUpSession, packageInformation, clientKey)
        val intermediateRequest = IntermediateIntegrityRequest.Builder().apply {
            deviceIntegrityToken(deviceIntegrity.deviceIntegrityToken)
            readAes128GcmBuilderFromClientKey(deviceIntegrity.clientKey)?.let {
                clientKeyExtendBytes(it.encrypt(clientKeyExtend.encode(), null).toByteString())
            }
            playCoreVersion(PlayCoreVersion(1, 4, 0))
            sessionId(warmUpSession.sessionId)
            installSourceMetaData(buildInstallSourceMetaData(context, packageName))
            cloudProjectNumber(CLOUD_PROJECT_NUMBER)
            playProtectDetails(PlayProtectDetails(PlayProtectState.PLAY_PROTECT_STATE_NONE))
        }.build()
        val intermediateResponse = try {
            requestIntermediateIntegrity(context, auth.authToken, intermediateRequest)
                .intermediateIntegrityResponseWrapper?.intermediateIntegrityResponse ?: IntermediateIntegrityResponse()
        } catch (e: ClientRequestException) {
            if (e.response.status.value == 401) {
                invalidateAuthToken(context, auth)
            }
            throw e
        }
        val errorCode = intermediateResponse.errorInfo
            ?.takeIf { it.testErrorType == TestErrorType.REQUEST_EXPRESS }
            ?.errorCode
        val callerKeyMd5 = clientKey.encode().md5() ?: throw SecureDataTransferException("Null callerKeyMd5")
        val responseData = IntermediateIntegrityResponseData(
            intermediateIntegrity = IntermediateIntegrity(
                packageName,
                CLOUD_PROJECT_NUMBER,
                auth.accountName,
                clientKey.newBuilder().generated(makeTimestamp(System.currentTimeMillis())).build(),
                intermediateResponse.intermediateToken,
                intermediateResponse.serverGenerated,
                0,
                errorCode,
                IntegrityAdvice.Builder()
                    .advices(intermediateResponse.integrityAdvice?.advices.ensureContainsLockBootloader())
                    .build(),
            ),
            callerKeyMd5 = callerKeyMd5.encodeBase64(noPadding = true),
            appVersionCode = packageInformation.versionCode,
            deviceIntegrityResponse = deviceIntegrityResponse,
            appAccessRiskVerdictEnabled = intermediateResponse.appAccessRiskVerdictEnabled,
        )
        validateIntermediateIntegrityResponse(responseData)
        updateLocalExpressFilePB(context, responseData)

        val tokenSession = ExpressIntegritySession(
            packageName = packageName,
            cloudProjectNumber = CLOUD_PROJECT_NUMBER,
            sessionId = Random.nextLong(),
            requestHash = requestHash,
            originatingWarmUpSessionId = warmUpSession.sessionId,
            verdictOptOut = null,
            webViewRequestMode = 0,
        )
        updateExpressSessionTime(context, tokenSession, refreshWarmUpMethodTime = false, refreshRequestMethodTime = true)
        val wrapper = getIntegrityRequestWrapper(context, tokenSession, auth.accountName)
            ?: throw SecureDataTransferException("No intermediate integrity for the Play Store")
        wrapper.deviceIntegrityWrapper?.errorCode?.let { throw SecureDataTransferException("Integrity error $it") }
        val expirationTime = wrapper.getExpirationTime()
        if (expirationTime > INTERMEDIATE_INTEGRITY_HARD_EXPIRATION * 1000) {
            throw SecureDataTransferException("Intermediate integrity expired")
        }
        val integritySession = IntermediateIntegritySession.Builder()
            .creationTime(makeTimestamp(System.currentTimeMillis()))
            .requestHash(requestHash)
            .sessionId(Random.nextBytes(8).toByteString())
            .timestampMillis(expirationTime.toInt())
            .build()
        val token = ExpressIntegrityResponse.Builder().apply {
            deviceIntegrityToken = wrapper.deviceIntegrityWrapper?.deviceIntegrityToken
            sessionHashAes128 = readAes128GcmBuilderFromClientKey(wrapper.callerKey)
                ?.encrypt(integritySession.encode(), null)
                ?.toByteString()
        }.build()
        return Base64.encodeToString(token.encode(), Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE)
    }

    private suspend fun resolveAuth(context: Context, packageName: String): SecureDataAuthResolution {
        val accountManager = AccountManager.get(context)
        val accounts = runCatching { accountManager.getAccountsByType(DEFAULT_ACCOUNT_TYPE) }.getOrDefault(emptyArray())
        var firstAccount: Account? = null
        for (account in accounts) {
            val token = runCatching {
                getAuthToken(accountManager, account, AUTH_TOKEN_SCOPE).getString(AccountManager.KEY_AUTHTOKEN)
            }.getOrNull()
            if (!token.isNullOrEmpty()) {
                if (firstAccount == null) firstAccount = account
                if (runCatching { VendingPreferences.isLicensingPurchaseFreeAppsEnabled(context) }.getOrDefault(false)) {
                    runCatching { HttpClient().acquireFreeAppLicense(context, account, packageName) }
                }
                return SecureDataAuthResolution(accountName = account.name, authToken = token)
            }
        }
        return SecureDataAuthResolution(accountName = RESULT_UN_AUTH, authToken = "")
    }

    private fun invalidateAuthToken(context: Context, auth: SecureDataAuthResolution) {
        if (auth.authToken.isEmpty()) return
        runCatching { AccountManager.get(context).invalidateAuthToken(DEFAULT_ACCOUNT_TYPE, auth.authToken) }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) continuation.resume(response) else response.close()
            }
        })
    }
}
