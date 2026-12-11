/**
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.accountsettings.ui.bridge

import android.app.Activity.RESULT_OK
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.gms.fido.Fido.FIDO2_KEY_ERROR_EXTRA
import com.google.android.gms.fido.Fido.FIDO2_KEY_RESPONSE_EXTRA
import com.google.android.gms.fido.fido2.api.common.AuthenticatorAssertionResponse
import com.google.android.gms.fido.fido2.api.common.AuthenticatorErrorResponse
import com.google.android.gms.fido.fido2.api.common.BrowserPublicKeyCredentialRequestOptions
import com.google.android.gms.fido.fido2.api.common.ErrorCode
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialDescriptor
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialRequestOptions
import com.google.android.gms.fido.fido2.api.common.UserVerificationRequirement
import org.json.JSONObject
import org.microg.gms.accountsettings.ui.MainActivity
import org.microg.gms.accountsettings.ui.evaluateJavascriptCallback
import org.microg.gms.accountsettings.ui.runOnMainLooper
import org.microg.gms.common.GmsService
import org.microg.gms.fido.core.ui.AuthenticatorActivity

class OcFido2Bridge(val activity: MainActivity, val webView: WebView) {

    companion object {
        const val NAME = "ocFido2"
        private const val TAG = "JS_$NAME"
        private const val BASE64_FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        private const val RESPONSE_SIGN = "fido2_sign_response"
        private const val RESPONSE_ERROR = "fido2_error_response"
    }

    private var pendingRequestId: Int? = null

    private val launcher = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val requestId = pendingRequestId ?: return@registerForActivityResult
        pendingRequestId = null
        val data = it.data
        when {
            it.resultCode != RESULT_OK || data == null ->
                sendError(requestId, ErrorCode.UNKNOWN_ERR, "Fido2 response not received")
            data.hasExtra(FIDO2_KEY_ERROR_EXTRA) -> {
                val error = AuthenticatorErrorResponse.deserializeFromBytes(data.getByteArrayExtra(FIDO2_KEY_ERROR_EXTRA))
                sendError(requestId, error.errorCode, error.errorMessage)
            }
            else -> {
                val response = AuthenticatorAssertionResponse.deserializeFromBytes(data.getByteArrayExtra(FIDO2_KEY_RESPONSE_EXTRA))
                sendResponse(requestId, RESPONSE_SIGN, JSONObject().apply {
                    put("keyHandle", response.keyHandle.encode())
                    put("clientDataJSON", response.clientDataJSON.encode())
                    put("authenticatorData", response.authenticatorData.encode())
                    put("signature", response.signature.encode())
                    response.userHandle?.let { handle -> put("userHandle", handle.encode()) }
                })
            }
        }
    }

    @JavascriptInterface
    fun startBuiltInAuthenticatorAssertionRequest(json: String?) {
        Log.d(TAG, "startBuiltInAuthenticatorAssertionRequest: json: $json")
        runOnMainLooper {
            val origin = webView.url?.let { Uri.parse(it) }
            if (origin == null || !isAllowedOrigin(origin)) {
                Log.w(TAG, "Request from not allowed origin")
                return@runOnMainLooper sendError(-1, ErrorCode.UNKNOWN_ERR, "URL is not allowlisted")
            }
            val options = try {
                parseRequestOptions(JSONObject(json ?: ""))
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse request", e)
                return@runOnMainLooper sendError(-1, ErrorCode.ENCODING_ERR, "Could not decode the request")
            }
            val requestId = options.requestId ?: -1
            val browserOptions = BrowserPublicKeyCredentialRequestOptions.Builder()
                .setPublicKeyCredentialRequestOptions(options)
                .setOrigin(Uri.parse("${origin.scheme}://${origin.authority}"))
                .build()
            val intent = Intent(activity, AuthenticatorActivity::class.java)
                .putExtra(AuthenticatorActivity.KEY_SERVICE, GmsService.FIDO2_PRIVILEGED_API.SERVICE_ID)
                .putExtra(AuthenticatorActivity.KEY_SOURCE, AuthenticatorActivity.SOURCE_BROWSER)
                .putExtra(AuthenticatorActivity.KEY_TYPE, AuthenticatorActivity.TYPE_SIGN)
                .putExtra(AuthenticatorActivity.KEY_OPTIONS, browserOptions.serializeToBytes())
            try {
                pendingRequestId = requestId
                launcher.launch(intent)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to start authenticator", e)
                pendingRequestId = null
                sendError(requestId, ErrorCode.UNKNOWN_ERR, "Could not launch pending intent for Fido2 signature")
            }
        }
    }

    private fun isAllowedOrigin(uri: Uri): Boolean {
        val host = uri.host ?: return false
        return uri.scheme == "https" && (host == "google.com" || host.endsWith(".google.com"))
    }

    private fun parseRequestOptions(json: JSONObject): PublicKeyCredentialRequestOptions {
        val builder = PublicKeyCredentialRequestOptions.Builder()
            .setChallenge(json.getString("challenge").decode())
            .setRpId(json.getString("rpId"))
        if (json.has("timeoutSeconds")) builder.setTimeoutSeconds(json.getDouble("timeoutSeconds"))
        else if (json.has("timeout")) builder.setTimeoutSeconds(json.getDouble("timeout") / 1000.0)
        val allowList = json.optJSONArray("allowList") ?: json.optJSONArray("allowCredentials")
        if (allowList != null) {
            builder.setAllowList((0 until allowList.length()).map {
                val descriptor = allowList.getJSONObject(it)
                PublicKeyCredentialDescriptor(descriptor.getString("type"), descriptor.getString("id").decode(), null)
            })
        }
        if (json.has("requestId")) builder.setRequestId(json.getInt("requestId"))
        if (json.has("userVerification")) {
            builder.setRequireUserVerification(UserVerificationRequirement.fromString(json.getString("userVerification")))
        }
        return builder.build()
    }

    private fun sendError(requestId: Int, errorCode: ErrorCode, message: String?) {
        sendResponse(requestId, RESPONSE_ERROR, JSONObject().apply {
            put("errorCode", errorCode.code)
            if (message != null) put("errorMessage", message)
        })
    }

    private fun sendResponse(requestId: Int, responseType: String, authenticatorResponse: JSONObject) {
        val response = JSONObject()
            .put("responseType", responseType)
            .put("requestId", requestId)
            .put("authenticatorResponse", authenticatorResponse)
        Log.d(TAG, "sendResponse: type: $responseType requestId: $requestId")
        evaluateJavascriptCallback(webView, "window.ocFido2BuiltInAuthenticatorAssertionResponse($response)")
    }

    private fun String.decode(): ByteArray = Base64.decode(trimEnd('.', '='), BASE64_FLAGS)

    private fun ByteArray.encode(): String = Base64.encodeToString(this, BASE64_FLAGS)
}
