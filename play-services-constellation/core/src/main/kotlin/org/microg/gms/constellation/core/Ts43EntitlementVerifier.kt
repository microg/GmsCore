/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import android.util.Base64
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.microg.gms.constellation.core.proto.ClientChallengeResponse
import org.microg.gms.constellation.core.proto.OdsaOperation
import org.microg.gms.constellation.core.proto.ServerChallengeResponse
import org.microg.gms.constellation.core.proto.ServiceEntitlementRequest
import org.microg.gms.constellation.core.proto.Ts43Challenge
import org.microg.gms.constellation.core.proto.Ts43ChallengeResponse
import org.microg.gms.constellation.core.proto.Ts43ChallengeResponseError
import org.microg.gms.constellation.core.proto.Ts43ChallengeResponseStatus
import java.util.concurrent.TimeUnit

private const val TAG = "Ts43Verifier"

class Ts43EntitlementVerifier(
    private val context: Context,
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

    @SuppressLint("MissingPermission")
    suspend fun execute(challenge: Ts43Challenge, sim: SimDescriptor?): Ts43ChallengeResponse = withContext(Dispatchers.IO) {
        val history = mutableListOf<String>()
        val ts43Type = challenge.ts43_type

        if (challenge.entitlement_url.isBlank()) {
            return@withContext errorStatus(ts43Type, Ts43ChallengeResponseStatus.Code.TS43_STATUS_CHALLENGE_NOT_SET, history)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return@withContext errorStatus(ts43Type, Ts43ChallengeResponseStatus.Code.TS43_STATUS_NOT_SUPPORTED, history)
        }
        if (sim == null) {
            return@withContext errorResponse(
                ts43Type,
                Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_PHONE_UNAVAILABLE,
                0,
                Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                history
            )
        }
        val imsi = sim.imsi
        if (imsi.isNullOrBlank()) {
            return@withContext errorResponse(
                ts43Type,
                Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_INVALID_IMSI_OR_MCCMNC,
                0,
                Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                history
            )
        }

        val eapId = EapAkaCodec.buildPermanentIdentity(imsi, sim.simOperator, challenge.eap_aka_realm)
        val operation = challenge.client_challenge?.operation ?: challenge.server_challenge?.operation
        val initialUrl = buildEntitlementUrl(
            baseUrl = challenge.entitlement_url,
            appId = challenge.app_id,
            serviceReq = challenge.service_entitlement_request,
            operation = operation,
            imsi = imsi,
            eapId = eapId,
            sim = sim,
            authTokenOverride = null
        ) ?: return@withContext errorResponse(
            ts43Type,
            Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_HTTP_MALFORMED_RESPONSE,
            0,
            Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
            history
        )

        val acceptHeader = challenge.service_entitlement_request?.accept_content_type
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_ACCEPT_HEADER

        var cookies = mutableListOf<String>()
        var currentBody: String
        try {
            val (code, body, setCookies) = performGet(initialUrl, acceptHeader, cookies)
            history.add("GET ${redactUrl(initialUrl)} -> $code")
            Log.d(TAG, "TS.43 initial request: GET ${redactUrl(initialUrl)} -> HTTP $code")
            if (setCookies.isNotEmpty()) cookies = setCookies.toMutableList()
            if (code !in 200..299) {
                return@withContext errorResponse(
                    ts43Type,
                    Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_HTTP_ERROR_STATUS,
                    code,
                    Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                    history
                )
            }
            currentBody = body
        } catch (e: Exception) {
            Log.w(TAG, "TS.43 initial HTTP request failed: ${e.javaClass.simpleName}")
            return@withContext errorResponse(
                ts43Type,
                Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_CONNECTIVITY_FAILURE,
                0,
                Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                history
            )
        }

        val baseTm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return@withContext errorResponse(
                ts43Type,
                Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_PHONE_UNAVAILABLE,
                0,
                Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                history
            )
        val tm = if (sim.subscriptionId > 0) baseTm.createForSubscriptionId(sim.subscriptionId) else baseTm

        var json = parseJsonOrNull(currentBody)
            ?: return@withContext errorStatus(ts43Type, Ts43ChallengeResponseStatus.Code.TS43_STATUS_JSON_PARSE_ERROR, history)

        var syncRetries = 0
        var rounds = 0
        while (json.has("eap-relay-packet") && rounds < MAX_EAP_ROUNDS) {
            rounds++
            val relayB64 = json.optString("eap-relay-packet", "")
            if (relayB64.isEmpty()) break

            val requestBytes = runCatching { Base64.decode(relayB64, Base64.DEFAULT) }.getOrNull()
                ?: return@withContext errorResponse(
                    ts43Type,
                    Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_EAP_AKA_CHALLENGE_FAILED,
                    0,
                    Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                    history
                )

            val parsedChallenge = EapAkaCodec.parseChallengeRequest(requestBytes)
                ?: return@withContext errorResponse(
                    ts43Type,
                    Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_EAP_AKA_CHALLENGE_FAILED,
                    0,
                    Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                    history
                )

            val uiccRequestB64 = Base64.encodeToString(
                EapAkaCodec.buildUiccChallenge(parsedChallenge.rand, parsedChallenge.autn),
                Base64.NO_WRAP
            )
            val uiccResponseB64 = invokeUiccAuth(tm, uiccRequestB64)
                ?: return@withContext errorResponse(
                    ts43Type,
                    Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_EAP_AKA_CHALLENGE_FAILED,
                    0,
                    Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                    history
                )

            val uiccResponseBytes = runCatching { Base64.decode(uiccResponseB64, Base64.DEFAULT) }.getOrNull()
                ?: return@withContext errorResponse(
                    ts43Type,
                    Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_EAP_AKA_CHALLENGE_FAILED,
                    0,
                    Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                    history
                )

            val responsePacket = when (val authResult = EapAkaCodec.parseUiccResponse(uiccResponseBytes)) {
                is EapAkaCodec.UiccAuthResult.Success -> {
                    val keys = EapAkaCodec.deriveKeys(eapId, authResult.ik, authResult.ck)
                    if (!EapAkaCodec.verifyRequestMac(parsedChallenge, keys.kAut)) {
                        Log.w(TAG, "EAP-AKA inbound AT_MAC verification failed")
                        return@withContext errorResponse(
                            ts43Type,
                            Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_EAP_AKA_AUTHENTICATION_FAILED,
                            0,
                            Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                            history
                        )
                    }
                    EapAkaCodec.buildChallengeResponse(parsedChallenge.identifier, authResult.res, keys.kAut)
                }
                is EapAkaCodec.UiccAuthResult.SyncFailure -> {
                    if (syncRetries >= 1) {
                        return@withContext errorResponse(
                            ts43Type,
                            Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_EAP_AKA_SYNCHRONIZATION_FAILURE,
                            0,
                            Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                            history
                        )
                    }
                    syncRetries++
                    EapAkaCodec.buildSyncFailureResponse(parsedChallenge.identifier, authResult.auts)
                }
                is EapAkaCodec.UiccAuthResult.Error -> {
                    Log.w(TAG, "UICC auth error: ${authResult.reason}")
                    return@withContext errorResponse(
                        ts43Type,
                        Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_EAP_AKA_CHALLENGE_FAILED,
                        0,
                        Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                        history
                    )
                }
            }

            val postUrl = challenge.entitlement_url.toHttpUrlOrNull() ?: initialUrl
            val postPayload = JSONObject().put(
                "eap-relay-packet",
                Base64.encodeToString(responsePacket, Base64.NO_WRAP)
            ).toString()

            try {
                val (code, body, setCookies) = performPost(postUrl, postPayload, acceptHeader, cookies)
                history.add("POST ${redactUrl(postUrl)} -> $code")
                Log.d(TAG, "TS.43 EAP relay: POST ${redactUrl(postUrl)} -> HTTP $code")
                if (setCookies.isNotEmpty()) cookies = setCookies.toMutableList()
                if (code !in 200..299) {
                    return@withContext errorResponse(
                        ts43Type,
                        Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_HTTP_ERROR_STATUS,
                        code,
                        Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                        history
                    )
                }
                currentBody = body
                json = parseJsonOrNull(currentBody)
                    ?: return@withContext errorStatus(ts43Type, Ts43ChallengeResponseStatus.Code.TS43_STATUS_JSON_PARSE_ERROR, history)
            } catch (e: Exception) {
                Log.w(TAG, "TS.43 EAP relay POST failed: ${e.javaClass.simpleName}")
                return@withContext errorResponse(
                    ts43Type,
                    Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_CONNECTIVITY_FAILURE,
                    0,
                    Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_AUTH_API,
                    history
                )
            }
        }

        // If the EAP step yielded only an auth token and we need a follow-up ODSA request, execute it.
        val extractedToken = json.optString("token", "").takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("TOKEN")?.optString("token", "")?.takeIf { it.isNotEmpty() }

        val needsFollowUp = extractedToken != null &&
            ((challenge.client_challenge != null && !containsPhoneNumberResult(json)) ||
                (challenge.server_challenge != null && !containsTemporaryTokenResult(json)))

        if (needsFollowUp) {
            val followUpType = if (challenge.server_challenge != null) {
                Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_ACQUIRE_TEMPORARY_TOKEN_API
            } else {
                Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_GET_PHONE_NUMBER_API
            }
            val followUpUrl = buildEntitlementUrl(
                baseUrl = challenge.entitlement_url,
                appId = challenge.app_id,
                serviceReq = challenge.service_entitlement_request,
                operation = operation,
                imsi = imsi,
                eapId = eapId,
                sim = sim,
                authTokenOverride = extractedToken
            )
            if (followUpUrl != null) {
                try {
                    val (code, body, _) = performGet(followUpUrl, acceptHeader, cookies)
                    history.add("GET ${redactUrl(followUpUrl)} -> $code")
                    Log.d(TAG, "TS.43 follow-up: GET ${redactUrl(followUpUrl)} -> HTTP $code")
                    if (code !in 200..299) {
                        return@withContext errorResponse(
                            ts43Type,
                            Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_HTTP_ERROR_STATUS,
                            code,
                            followUpType,
                            history
                        )
                    }
                    currentBody = body
                } catch (e: Exception) {
                    Log.w(TAG, "TS.43 follow-up request failed: ${e.javaClass.simpleName}")
                    return@withContext errorResponse(
                        ts43Type,
                        Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_CONNECTIVITY_FAILURE,
                        0,
                        followUpType,
                        history
                    )
                }
            }
        }

        return@withContext when {
            challenge.server_challenge != null -> Ts43ChallengeResponse(
                ts43_type = ts43Type,
                server_challenge_response = ServerChallengeResponse(
                    acquire_temporary_token_response = currentBody
                ),
                http_history = history
            )
            else -> Ts43ChallengeResponse(
                ts43_type = ts43Type,
                client_challenge_response = ClientChallengeResponse(
                    get_phone_number_response = currentBody
                ),
                http_history = history
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.N)
    @SuppressLint("MissingPermission")
    private fun invokeUiccAuth(tm: TelephonyManager, requestB64: String): String? {
        return try {
            val usim = tm.getIccAuthentication(
                TelephonyManager.APPTYPE_USIM,
                TelephonyManager.AUTHTYPE_EAP_AKA,
                requestB64
            )
            if (!usim.isNullOrEmpty()) return usim
            tm.getIccAuthentication(
                TelephonyManager.APPTYPE_ISIM,
                TelephonyManager.AUTHTYPE_EAP_AKA,
                requestB64
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "UICC authentication denied: ${e.javaClass.simpleName}")
            null
        } catch (e: Exception) {
            Log.w(TAG, "UICC authentication failed: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun performGet(url: HttpUrl, accept: String, cookies: List<String>): Triple<Int, String, List<String>> {
        val builder = Request.Builder()
            .url(url)
            .get()
            .header("Accept", accept)
        if (cookies.isNotEmpty()) {
            builder.header("Cookie", cookies.joinToString("; "))
        }
        httpClient.newCall(builder.build()).execute().use { resp ->
            val setCookies = resp.headers("Set-Cookie").map { it.substringBefore(';').trim() }.filter { it.isNotEmpty() }
            return Triple(resp.code, resp.body?.string().orEmpty(), setCookies)
        }
    }

    private fun performPost(url: HttpUrl, jsonBody: String, accept: String, cookies: List<String>): Triple<Int, String, List<String>> {
        val builder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(EAP_RELAY_MEDIA_TYPE))
            .header("Accept", accept)
        if (cookies.isNotEmpty()) {
            builder.header("Cookie", cookies.joinToString("; "))
        }
        httpClient.newCall(builder.build()).execute().use { resp ->
            val setCookies = resp.headers("Set-Cookie").map { it.substringBefore(';').trim() }.filter { it.isNotEmpty() }
            return Triple(resp.code, resp.body?.string().orEmpty(), setCookies)
        }
    }

    private fun parseJsonOrNull(body: String): JSONObject? = runCatching { JSONObject(body) }.getOrNull()

    private fun containsPhoneNumberResult(json: JSONObject): Boolean =
        json.has("msisdn") || json.has("phone-number") || json.has("GetPhoneNumber")

    private fun containsTemporaryTokenResult(json: JSONObject): Boolean =
        json.has("temporary-token") || json.has("AcquireTemporaryToken")

    private fun errorStatus(
        ts43Type: org.microg.gms.constellation.core.proto.Ts43Type?,
        code: Ts43ChallengeResponseStatus.Code,
        history: List<String>
    ) = Ts43ChallengeResponse(
        ts43_type = ts43Type,
        status = Ts43ChallengeResponseStatus(status_code = code),
        http_history = history
    )

    private fun errorResponse(
        ts43Type: org.microg.gms.constellation.core.proto.Ts43Type?,
        code: Ts43ChallengeResponseError.Code,
        httpStatus: Int,
        requestType: Ts43ChallengeResponseError.RequestType,
        history: List<String>
    ) = Ts43ChallengeResponse(
        ts43_type = ts43Type,
        status = Ts43ChallengeResponseStatus(
            error = Ts43ChallengeResponseError(
                error_code = code,
                http_status = httpStatus,
                request_type = requestType
            )
        ),
        http_history = history
    )

    companion object {
        const val DEFAULT_APP_ID = "ap2014"
        private const val MAX_EAP_ROUNDS = 4
        private const val DEFAULT_ACCEPT_HEADER = "application/vnd.gsma.eap-relay.v1.0+json, application/json"
        private val EAP_RELAY_MEDIA_TYPE = "application/vnd.gsma.eap-relay.v1.0+json; charset=utf-8".toMediaType()

        private val SENSITIVE_QUERY_KEYS = setOf(
            "imsi",
            "eap_id",
            "token",
            "temporary_token",
            "terminal_id",
            "terminal_iccid",
            "terminal_eid",
            "notif_token",
            "eap-relay-packet",
            "target_terminal_id",
            "target_terminal_ids",
            "target_terminal_iccid",
            "target_terminal_eid",
            "target_terminal_sn",
            "companion_terminal_id",
            "companion_terminal_iccid",
            "companion_terminal_eid",
            "old_terminal_id",
            "old_terminal_iccid"
        )

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        internal fun buildEntitlementUrl(
            baseUrl: String,
            appId: String?,
            serviceReq: ServiceEntitlementRequest?,
            operation: OdsaOperation?,
            imsi: String?,
            eapId: String?,
            sim: SimDescriptor?,
            authTokenOverride: String?
        ): HttpUrl? {
            val parsed = baseUrl.toHttpUrlOrNull() ?: return null
            val builder = parsed.newBuilder()

            fun addIfPresent(name: String, value: String?) {
                if (!value.isNullOrBlank()) builder.addQueryParameter(name, value)
            }

            addIfPresent("app", appId?.takeIf { it.isNotBlank() } ?: DEFAULT_APP_ID)
            if (serviceReq != null) {
                if (serviceReq.configuration_version > 0) {
                    builder.addQueryParameter("vers", serviceReq.configuration_version.toString())
                }
                addIfPresent("entitlement_version", serviceReq.entitlement_version)
                addIfPresent("terminal_id", serviceReq.terminal_id)
                addIfPresent("terminal_vendor", serviceReq.terminal_vendor.take(4))
                addIfPresent("terminal_model", serviceReq.terminal_model.take(10))
                addIfPresent("terminal_sw_version", serviceReq.terminal_software_version.take(20))
                addIfPresent("app_name", serviceReq.app_name)
                addIfPresent("app_version", serviceReq.app_version)
                val token = authTokenOverride ?: serviceReq.authentication_token
                addIfPresent("token", token)
                addIfPresent("temporary_token", serviceReq.temporary_token)
                addIfPresent("GID1", serviceReq.gid1.takeIf { it.isNotBlank() } ?: sim?.groupIdLevel1)
                addIfPresent("boost_type", serviceReq.boost_type)
                if (serviceReq.notification_action > 0) {
                    builder.addQueryParameter("notif_action", serviceReq.notification_action.toString())
                }
                addIfPresent("notif_token", serviceReq.notification_token)
            } else {
                addIfPresent("token", authTokenOverride)
                addIfPresent("GID1", sim?.groupIdLevel1)
            }

            addIfPresent("EAP_ID", eapId)
            addIfPresent("IMSI", imsi)

            if (operation != null) {
                addIfPresent("operation", operation.operation)
                if (operation.operation_type > 0) {
                    builder.addQueryParameter("operation_type", operation.operation_type.toString())
                }
                if (operation.operation_targets.isNotEmpty()) {
                    builder.addQueryParameter("operation_targets", operation.operation_targets.joinToString(","))
                }
                addIfPresent("terminal_iccid", operation.terminal_iccid.takeIf { it.isNotBlank() } ?: sim?.iccid)
                addIfPresent("terminal_eid", operation.terminal_eid)
                addIfPresent("target_terminal_id", operation.target_terminal_id)
                if (operation.target_terminal_ids.isNotEmpty()) {
                    builder.addQueryParameter("target_terminal_ids", operation.target_terminal_ids.joinToString(","))
                }
                addIfPresent("target_terminal_iccid", operation.target_terminal_iccid)
                addIfPresent("target_terminal_eid", operation.target_terminal_eid)
                addIfPresent("target_terminal_sn", operation.target_terminal_serial_number)
                addIfPresent("target_terminal_model", operation.target_terminal_model)
                addIfPresent("companion_terminal_id", operation.companion_terminal_id)
                addIfPresent("companion_terminal_vendor", operation.companion_terminal_vendor)
                addIfPresent("companion_terminal_model", operation.companion_terminal_model)
                addIfPresent("companion_terminal_sw_version", operation.companion_terminal_software_version)
                addIfPresent("companion_terminal_friendly_name", operation.companion_terminal_friendly_name)
                addIfPresent("companion_terminal_service", operation.companion_terminal_service)
                addIfPresent("companion_terminal_iccid", operation.companion_terminal_iccid)
                addIfPresent("companion_terminal_eid", operation.companion_terminal_eid)
                addIfPresent("old_terminal_id", operation.old_terminal_id)
                addIfPresent("old_terminal_iccid", operation.old_terminal_iccid)
            }

            return builder.build()
        }

        internal fun redactUrl(url: HttpUrl): String {
            val sb = StringBuilder()
            sb.append(url.scheme).append("://").append(url.host)
            if (url.port != HttpUrl.defaultPort(url.scheme)) {
                sb.append(':').append(url.port)
            }
            sb.append(url.encodedPath)
            val paramCount = url.querySize
            if (paramCount > 0) {
                sb.append('?')
                for (i in 0 until paramCount) {
                    if (i > 0) sb.append('&')
                    val name = url.queryParameterName(i)
                    val value = url.queryParameterValue(i)
                    sb.append(name).append('=')
                    if (name.lowercase() in SENSITIVE_QUERY_KEYS) {
                        sb.append("<redacted>")
                    } else {
                        sb.append(value.orEmpty())
                    }
                }
            }
            return sb.toString()
        }
    }
}
