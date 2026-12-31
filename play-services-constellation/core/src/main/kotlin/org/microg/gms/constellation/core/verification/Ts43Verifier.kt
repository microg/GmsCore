/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

@file:SuppressLint("HardwareIds", "MissingPermission")

package org.microg.gms.constellation.core.verification

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.getSystemService
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.microg.gms.constellation.core.proto.ChallengeResponse
import org.microg.gms.constellation.core.proto.ClientChallengeResponse
import org.microg.gms.constellation.core.proto.OdsaOperation
import org.microg.gms.constellation.core.proto.ServerChallengeResponse
import org.microg.gms.constellation.core.proto.ServiceEntitlementRequest
import org.microg.gms.constellation.core.proto.Ts43Challenge
import org.microg.gms.constellation.core.proto.Ts43ChallengeResponse
import org.microg.gms.constellation.core.proto.Ts43ChallengeResponseError
import org.microg.gms.constellation.core.proto.Ts43ChallengeResponseStatus
import org.microg.gms.constellation.core.verification.ts43.EapAkaAuthenticator
import org.microg.gms.constellation.core.verification.ts43.ServiceEntitlementUrlBuilder
import org.microg.gms.constellation.core.verification.ts43.formatUserAgent
import org.microg.gms.constellation.core.verification.ts43.toRedactedHistoryString
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

private const val TAG = "Ts43Verifier"
private const val EAP_RELAY_MEDIA_TYPE = "application/vnd.gsma.eap-relay.v1.0+json"

internal data class Ts43SimIdentity(
    val imsi: String,
    val mccMnc: String,
    val iccid: String? = null,
    val terminalId: String? = null,
    val groupIdLevel1: String? = null,
    val packageVersion: String = ""
)

@RequiresApi(Build.VERSION_CODES.O)
fun Ts43Challenge.verify(context: Context, subId: Int): ChallengeResponse {
    val baseTm = context.getSystemService<TelephonyManager>()
        ?: return statusFailureResponse(this, Ts43ChallengeResponseStatus.Code.TS43_STATUS_NOT_SUPPORTED, emptyList())
    val tm = if (subId >= 0) baseTm.createForSubscriptionId(subId) else baseTm

    val simIdentity = Ts43SimIdentity(
        imsi = runCatching { tm.subscriberId }.getOrNull().orEmpty(),
        mccMnc = runCatching { tm.simOperator }.getOrNull().orEmpty(),
        iccid = runCatching { tm.simSerialNumber }.getOrNull(),
        terminalId = runCatching { tm.imei }.getOrNull(),
        groupIdLevel1 = runCatching { tm.groupIdLevel1 }.getOrNull(),
        packageVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
    )

    return executeTs43Challenge(
        challenge = this,
        simIdentity = simIdentity,
        authenticator = EapAkaAuthenticator.fromTelephonyManager(tm),
        okHttpClient = newTs43HttpClient()
    )
}

internal fun executeTs43Challenge(
    challenge: Ts43Challenge,
    simIdentity: Ts43SimIdentity,
    authenticator: EapAkaAuthenticator,
    okHttpClient: OkHttpClient = newTs43HttpClient()
): ChallengeResponse {
    val httpHistory = mutableListOf<String>()
    val op: OdsaOperation?
    val requestType: Ts43ChallengeResponseError.RequestType
    val responseBuilder: (String, List<String>) -> Ts43ChallengeResponse

    when {
        challenge.client_challenge != null -> {
            op = challenge.client_challenge.operation
            requestType = Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_GET_PHONE_NUMBER_API
            responseBuilder = { body, history ->
                Ts43ChallengeResponse(
                    ts43_type = challenge.ts43_type,
                    client_challenge_response = ClientChallengeResponse(get_phone_number_response = body),
                    http_history = history
                )
            }
        }
        challenge.server_challenge != null -> {
            op = challenge.server_challenge.operation
            requestType = Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_ACQUIRE_TEMPORARY_TOKEN_API
            responseBuilder = { body, history ->
                Ts43ChallengeResponse(
                    ts43_type = challenge.ts43_type,
                    server_challenge_response = ServerChallengeResponse(acquire_temporary_token_response = body),
                    http_history = history
                )
            }
        }
        else -> {
            return statusFailureResponse(
                challenge,
                Ts43ChallengeResponseStatus.Code.TS43_STATUS_CHALLENGE_NOT_SET,
                httpHistory
            )
        }
    }

    if (op == null || challenge.entitlement_url.isBlank()) {
        return statusFailureResponse(
            challenge,
            Ts43ChallengeResponseStatus.Code.TS43_STATUS_CHALLENGE_NOT_SET,
            httpHistory
        )
    }

    return try {
        val authenticatedReq = acquireAuthenticatedEntitlementRequest(
            entitlementUrl = challenge.entitlement_url,
            eapAkaRealm = challenge.eap_aka_realm,
            initialReq = challenge.service_entitlement_request,
            challengeAppId = challenge.app_id,
            simIdentity = simIdentity,
            authenticator = authenticator,
            okHttpClient = okHttpClient,
            httpHistory = httpHistory
        ) ?: return statusFailureResponse(
            challenge,
            Ts43ChallengeResponseStatus.Code.TS43_STATUS_INTERNAL_ERROR,
            httpHistory
        )

        // Never fall back to returning the raw EAP-AKA authentication token if the ODSA operation
        // itself fails or returns an empty body.
        val odsaBody = performOdsaHttpCall(
            entitlementUrl = challenge.entitlement_url,
            op = op,
            authenticatedReq = authenticatedReq,
            challengeAppId = challenge.app_id,
            simIdentity = simIdentity,
            requestType = requestType,
            okHttpClient = okHttpClient,
            httpHistory = httpHistory
        )

        ChallengeResponse(
            ts43_challenge_response = responseBuilder(odsaBody, httpHistory.toList())
        )
    } catch (e: Ts43HttpException) {
        Log.w(TAG, "TS43 HTTP error requestType=${e.requestType} status=${e.httpStatus} code=${e.errorCode}")
        ChallengeResponse(
            ts43_challenge_response = Ts43ChallengeResponse(
                ts43_type = challenge.ts43_type,
                status = Ts43ChallengeResponseStatus(
                    error = Ts43ChallengeResponseError(
                        error_code = e.errorCode,
                        http_status = e.httpStatus,
                        request_type = e.requestType
                    )
                ),
                http_history = httpHistory.toList()
            )
        )
    } catch (e: RuntimeException) {
        Log.e(TAG, "TS43 unexpected runtime failure", e)
        statusFailureResponse(
            challenge,
            Ts43ChallengeResponseStatus.Code.TS43_STATUS_RUNTIME_ERROR,
            httpHistory
        )
    }
}

private fun acquireAuthenticatedEntitlementRequest(
    entitlementUrl: String,
    eapAkaRealm: String?,
    initialReq: ServiceEntitlementRequest?,
    challengeAppId: String?,
    simIdentity: Ts43SimIdentity,
    authenticator: EapAkaAuthenticator,
    okHttpClient: OkHttpClient,
    httpHistory: MutableList<String>
): ServiceEntitlementRequest? {
    if (initialReq == null) return null
    if (initialReq.authentication_token.isNotEmpty() || initialReq.temporary_token.isNotEmpty()) {
        return initialReq
    }
    if (simIdentity.mccMnc.length < 5 || simIdentity.imsi.isBlank()) {
        throw Ts43HttpException(
            errorCode = Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_INVALID_IMSI_OR_MCCMNC,
            httpStatus = -1,
            requestType = Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API
        )
    }

    val eapId = EapAkaAuthenticator.buildPermanentIdentity(
        mccMnc = simIdentity.mccMnc,
        imsi = simIdentity.imsi,
        realm = eapAkaRealm
    )
    val appIds = listOfNotNull(challengeAppId?.takeIf { it.isNotBlank() }).ifEmpty { listOf("ap2014") }
    val initialUrl = ServiceEntitlementUrlBuilder(
        imsi = simIdentity.imsi,
        iccid = simIdentity.iccid,
        terminalId = simIdentity.terminalId,
        groupIdLevel1 = simIdentity.groupIdLevel1,
        eapId = eapId,
        appIds = appIds,
        req = initialReq
    ).buildUrl(entitlementUrl)

    val userAgent = initialReq.formatUserAgent(simIdentity.packageVersion)
    val acceptLanguage = resolveAcceptLanguage()

    var currentRequest = Request.Builder()
        .url(initialUrl)
        .header("Accept", EAP_RELAY_MEDIA_TYPE)
        .header("User-Agent", userAgent)
        .header("Accept-Language", acceptLanguage)
        .build()
    httpHistory += "GET ${initialUrl.toRedactedHistoryString()}"

    for (round in 1..4) {
        val response = try {
            okHttpClient.newCall(currentRequest).execute()
        } catch (e: IOException) {
            throw Ts43HttpException(
                errorCode = Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_CONNECTIVITY_FAILURE,
                httpStatus = -1,
                requestType = Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                cause = e
            )
        }

        val statusCode = response.code
        val body = response.use { it.body?.string() }
        httpHistory += "RESP $statusCode ${currentRequest.url.toRedactedHistoryString()}"

        if (statusCode !in 200..299) {
            throw Ts43HttpException(
                errorCode = Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_HTTP_ERROR_STATUS,
                httpStatus = statusCode,
                requestType = Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API
            )
        }
        if (body.isNullOrBlank()) {
            throw Ts43HttpException(
                errorCode = Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_HTTP_MALFORMED_RESPONSE,
                httpStatus = statusCode,
                requestType = Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API
            )
        }

        extractEntitlementAuthToken(body)?.let { token ->
            return initialReq.copy(authentication_token = token)
        }

        val eapRelayPacket = extractEapRelayPacket(body)
            ?: throw Ts43HttpException(
                errorCode = Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_HTTP_MALFORMED_RESPONSE,
                httpStatus = statusCode,
                requestType = Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API
            )

        val eapResponsePacket = authenticator.processEapRequest(
            eapRelayBase64 = eapRelayPacket,
            imsi = simIdentity.imsi,
            mccMnc = simIdentity.mccMnc,
            realm = eapAkaRealm
        ) ?: throw Ts43HttpException(
            errorCode = Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_EAP_AKA_CHALLENGE_FAILED,
            httpStatus = statusCode,
            requestType = Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API
        )

        val postPayload = JSONObject().put("eap-relay-packet", eapResponsePacket).toString()
        currentRequest = Request.Builder()
            .url(entitlementUrl)
            .header("Accept", "$EAP_RELAY_MEDIA_TYPE, text/vnd.wap.connectivity-xml, application/json")
            .header("User-Agent", userAgent)
            .header("Content-Type", EAP_RELAY_MEDIA_TYPE)
            .header("Accept-Language", acceptLanguage)
            .post(postPayload.toByteArray().toRequestBody(EAP_RELAY_MEDIA_TYPE.toMediaType()))
            .build()
        httpHistory += "POST ${currentRequest.url.toRedactedHistoryString()}"
    }

    throw Ts43HttpException(
        errorCode = Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_EAP_AKA_AUTHENTICATION_FAILED,
        httpStatus = -1,
        requestType = Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API
    )
}

private fun performOdsaHttpCall(
    entitlementUrl: String,
    op: OdsaOperation,
    authenticatedReq: ServiceEntitlementRequest,
    challengeAppId: String?,
    simIdentity: Ts43SimIdentity,
    requestType: Ts43ChallengeResponseError.RequestType,
    okHttpClient: OkHttpClient,
    httpHistory: MutableList<String>
): String {
    val appIds = listOfNotNull(challengeAppId?.takeIf { it.isNotBlank() }).ifEmpty { listOf("ap2014") }
    val odsaUrl = ServiceEntitlementUrlBuilder(
        imsi = simIdentity.imsi,
        iccid = simIdentity.iccid,
        terminalId = simIdentity.terminalId,
        groupIdLevel1 = simIdentity.groupIdLevel1,
        eapId = "",
        appIds = appIds,
        req = authenticatedReq,
        odsa = op
    ).buildUrl(entitlementUrl)

    val userAgent = authenticatedReq.formatUserAgent(simIdentity.packageVersion)
    val accept = authenticatedReq.accept_content_type.takeIf { it.isNotBlank() } ?: "application/json"
    val acceptLanguage = resolveAcceptLanguage()
    httpHistory += "GET ${odsaUrl.toRedactedHistoryString()}"

    val request = Request.Builder()
        .url(odsaUrl)
        .header("Accept", accept)
        .header("User-Agent", userAgent)
        .header("Accept-Language", acceptLanguage)
        .build()

    val response = try {
        okHttpClient.newCall(request).execute()
    } catch (e: IOException) {
        throw Ts43HttpException(
            errorCode = Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_CONNECTIVITY_FAILURE,
            httpStatus = -1,
            requestType = requestType,
            cause = e
        )
    }

    val statusCode = response.code
    val body = response.use { it.body?.string() }
    httpHistory += "RESP $statusCode ${odsaUrl.toRedactedHistoryString()}"

    if (statusCode !in 200..299) {
        throw Ts43HttpException(
            errorCode = Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_HTTP_ERROR_STATUS,
            httpStatus = statusCode,
            requestType = requestType
        )
    }
    if (body.isNullOrBlank()) {
        throw Ts43HttpException(
            errorCode = Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_HTTP_MALFORMED_RESPONSE,
            httpStatus = statusCode,
            requestType = requestType
        )
    }
    return body
}

internal fun extractEapRelayPacket(body: String): String? {
    return runCatching { JSONObject(body).optString("eap-relay-packet") }
        .getOrNull()
        ?.takeIf { it.isNotEmpty() }
}

internal fun extractEntitlementAuthToken(body: String): String? {
    runCatching {
        val json = JSONObject(body)
        json.optJSONObject("Token")?.optString("token")?.takeIf { it.isNotEmpty() }
            ?: json.optString("token").takeIf { it.isNotEmpty() }
    }.getOrNull()?.let { return it }

    val trimmed = body.trimStart()
    if (!trimmed.startsWith("<")) return null

    return runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            isXIncludeAware = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(trimmed)))
        val parms = doc.getElementsByTagName("parm")
        for (i in 0 until parms.length) {
            val attrs = parms.item(i)?.attributes ?: continue
            if (attrs.getNamedItem("name")?.nodeValue == "token") {
                val value = attrs.getNamedItem("value")?.nodeValue
                if (!value.isNullOrEmpty()) return@runCatching value
            }
        }
        null
    }.getOrNull()
}

private fun resolveAcceptLanguage(): String {
    val locale = Locale.getDefault()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
        locale.toLanguageTag().ifEmpty { "en-US" }
    } else {
        val lang = locale.language.ifEmpty { "en" }
        val country = locale.country
        if (country.isNotEmpty()) "$lang-$country" else lang
    }
}

private fun statusFailureResponse(
    challenge: Ts43Challenge,
    statusCode: Ts43ChallengeResponseStatus.Code,
    httpHistory: List<String>
): ChallengeResponse {
    return ChallengeResponse(
        ts43_challenge_response = Ts43ChallengeResponse(
            ts43_type = challenge.ts43_type,
            status = Ts43ChallengeResponseStatus(status_code = statusCode),
            http_history = httpHistory.toList()
        )
    )
}

internal class Ts43HttpException(
    val errorCode: Ts43ChallengeResponseError.Code,
    val httpStatus: Int,
    val requestType: Ts43ChallengeResponseError.RequestType,
    cause: Throwable? = null
) : Exception(cause)

internal fun newTs43HttpClient(): OkHttpClient {
    return OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(object : CookieJar {
            private val cookieStore = HashMap<String, MutableList<Cookie>>()

            @Synchronized
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val existing = cookieStore.getOrPut(url.host) { mutableListOf() }
                for (cookie in cookies) {
                    existing.removeAll {
                        it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
                    }
                    existing += cookie
                }
            }

            @Synchronized
            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val now = System.currentTimeMillis()
                return cookieStore[url.host]
                    ?.filter { it.expiresAt > now && it.matches(url) }
                    .orEmpty()
            }
        })
        .build()
}
