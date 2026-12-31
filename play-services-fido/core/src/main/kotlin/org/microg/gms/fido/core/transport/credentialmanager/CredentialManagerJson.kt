/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.transport.credentialmanager

import androidx.annotation.RequiresApi
import com.google.android.gms.fido.fido2.api.common.AuthenticatorAssertionResponse
import com.google.android.gms.fido.fido2.api.common.AuthenticatorAttestationResponse
import com.google.android.gms.fido.fido2.api.common.ErrorCode
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialCreationOptions
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialDescriptor
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialRequestOptions
import com.google.android.gms.fido.fido2.api.common.ResidentKeyRequirement
import com.google.android.gms.fido.fido2.api.common.UserVerificationRequirement
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.microg.gms.fido.core.RequestHandlingException
import java.util.Base64

@RequiresApi(26)
internal object CredentialManagerJson {
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val urlDecoder = Base64.getUrlDecoder()

    private fun ByteArray.toBase64Url(): String = urlEncoder.encodeToString(this)
    private fun String.fromBase64Url(): ByteArray = urlDecoder.decode(this)

    private fun userVerification(value: UserVerificationRequirement?): String = when (value) {
        UserVerificationRequirement.REQUIRED -> "required"
        UserVerificationRequirement.DISCOURAGED -> "discouraged"
        else -> "preferred"
    }

    private fun descriptors(list: List<PublicKeyCredentialDescriptor>?): JSONArray = JSONArray().apply {
        for (descriptor in list.orEmpty()) {
            put(JSONObject().apply {
                put("type", descriptor.typeAsString)
                put("id", descriptor.id.toBase64Url())
            })
        }
    }

    fun buildGetRequestJson(options: PublicKeyCredentialRequestOptions): String {
        val json = JSONObject()
        json.put("rpId", options.rpId)
        json.put("challenge", options.challenge.toBase64Url())
        val allowList = options.allowList.orEmpty()
        if (allowList.isNotEmpty()) {
            json.put("allowCredentials", descriptors(allowList))
        }
        json.put("userVerification", userVerification(options.requireUserVerification))
        return json.toString()
    }

    fun buildCreateRequestJson(options: PublicKeyCredentialCreationOptions): String {
        val json = JSONObject()
        json.put("rp", JSONObject().apply {
            put("id", options.rp.id)
            put("name", options.rp.name)
            options.rp.icon?.let { put("icon", it) }
        })
        json.put("user", JSONObject().apply {
            put("id", options.user.id.toBase64Url())
            put("name", options.user.name)
            put("displayName", options.user.displayName)
            options.user.icon?.let { put("icon", it) }
        })
        json.put("challenge", options.challenge.toBase64Url())
        json.put("pubKeyCredParams", JSONArray().apply {
            for (param in options.parameters.orEmpty()) {
                put(JSONObject().apply {
                    put("type", param.typeAsString)
                    put("alg", param.algorithmIdAsInteger)
                })
            }
        })
        val excludeList = options.excludeList.orEmpty()
        if (excludeList.isNotEmpty()) {
            json.put("excludeCredentials", descriptors(excludeList))
        }
        val selection = options.authenticatorSelection
        val residentKey = when {
            selection?.requireResidentKey == true -> "required"
            selection?.residentKeyRequirement == ResidentKeyRequirement.RESIDENT_KEY_REQUIRED -> "required"
            selection?.residentKeyRequirement == ResidentKeyRequirement.RESIDENT_KEY_PREFERRED -> "preferred"
            else -> "discouraged"
        }
        json.put("authenticatorSelection", JSONObject().apply {
            put("residentKey", residentKey)
            put("requireResidentKey", residentKey == "required")
            put("userVerification", userVerification(selection?.requireUserVerification))
        })
        json.put("attestation", "none")
        return json.toString()
    }

    fun parseAssertionResponse(json: String): AuthenticatorAssertionResponse {
        try {
            val root = JSONObject(json)
            val rawId = if (root.has("rawId") && !root.isNull("rawId")) root.getString("rawId") else root.getString("id")
            val response = root.getJSONObject("response")
            if (!response.has("clientDataJSON") || response.isNull("clientDataJSON")) {
                throw RequestHandlingException(ErrorCode.DATA_ERR, "Credential Manager response missing clientDataJSON")
            }
            val clientDataJSON = response.getString("clientDataJSON")
            val authenticatorData = response.getString("authenticatorData")
            val signature = response.getString("signature")
            val userHandle = when {
                !response.has("userHandle") || response.isNull("userHandle") -> null
                else -> response.getString("userHandle").takeIf { it.isNotEmpty() }?.fromBase64Url()
            }
            return AuthenticatorAssertionResponse(
                rawId.fromBase64Url(),
                clientDataJSON.fromBase64Url(),
                authenticatorData.fromBase64Url(),
                signature.fromBase64Url(),
                userHandle
            )
        } catch (e: JSONException) {
            throw RequestHandlingException(ErrorCode.DATA_ERR, "Malformed Credential Manager response")
        } catch (e: IllegalArgumentException) {
            throw RequestHandlingException(ErrorCode.DATA_ERR, "Malformed Credential Manager response")
        }
    }

    fun parseAttestationResponse(json: String): AuthenticatorAttestationResponse {
        try {
            val root = JSONObject(json)
            val rawId = if (root.has("rawId") && !root.isNull("rawId")) root.getString("rawId") else root.getString("id")
            val response = root.getJSONObject("response")
            if (!response.has("clientDataJSON") || response.isNull("clientDataJSON")) {
                throw RequestHandlingException(ErrorCode.DATA_ERR, "Credential Manager response missing clientDataJSON")
            }
            val clientDataJSON = response.getString("clientDataJSON")
            val attestationObject = response.getString("attestationObject")
            val transports = response.optJSONArray("transports")?.let { array ->
                Array(array.length()) { index -> array.getString(index) }
            } ?: emptyArray()
            return AuthenticatorAttestationResponse(
                rawId.fromBase64Url(),
                clientDataJSON.fromBase64Url(),
                attestationObject.fromBase64Url(),
                transports
            )
        } catch (e: JSONException) {
            throw RequestHandlingException(ErrorCode.DATA_ERR, "Malformed Credential Manager response")
        } catch (e: IllegalArgumentException) {
            throw RequestHandlingException(ErrorCode.DATA_ERR, "Malformed Credential Manager response")
        }
    }
}
