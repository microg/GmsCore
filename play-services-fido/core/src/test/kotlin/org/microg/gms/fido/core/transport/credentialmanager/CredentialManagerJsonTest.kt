/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.transport.credentialmanager

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.fido.fido2.api.common.AuthenticatorSelectionCriteria
import com.google.android.gms.fido.fido2.api.common.ErrorCode
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialCreationOptions
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialDescriptor
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialParameters
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialRequestOptions
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialRpEntity
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialUserEntity
import com.google.android.gms.fido.fido2.api.common.ResidentKeyRequirement
import com.google.android.gms.fido.fido2.api.common.UserVerificationRequirement
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.microg.gms.fido.core.RequestHandlingException
import org.microg.gms.fido.core.transport.Transport
import java.util.Base64

class CredentialManagerJsonTest {
    private fun b64(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun getOptions(
        challenge: ByteArray,
        allowList: List<PublicKeyCredentialDescriptor>?,
        userVerification: UserVerificationRequirement?
    ) = PublicKeyCredentialRequestOptions.Builder()
        .setRpId("example.com")
        .setChallenge(challenge)
        .setAllowList(allowList)
        .setRequireUserVerification(userVerification)
        .build()

    private fun createOptions(
        challenge: ByteArray = byteArrayOf(5, 6, 7),
        excludeList: List<PublicKeyCredentialDescriptor>? = listOf(
            PublicKeyCredentialDescriptor("public-key", byteArrayOf(8, 8), null)
        ),
        selection: AuthenticatorSelectionCriteria? = AuthenticatorSelectionCriteria.Builder()
            .setRequireResidentKey(true)
            .setResidentKeyRequirement(ResidentKeyRequirement.RESIDENT_KEY_REQUIRED)
            .setRequireUserVerification(UserVerificationRequirement.REQUIRED)
            .build()
    ) = PublicKeyCredentialCreationOptions.Builder()
        .setRp(PublicKeyCredentialRpEntity("example.com", "Example", null))
        .setUser(PublicKeyCredentialUserEntity(byteArrayOf(7, 7), "user", null, "User"))
        .setChallenge(challenge)
        .setParameters(listOf(PublicKeyCredentialParameters("public-key", -7)))
        .setExcludeList(excludeList)
        .setAuthenticatorSelection(selection)
        .build()

    @Test
    fun buildGetRequestJsonIncludesRpChallengeAllowListAndUserVerification() {
        val challenge = byteArrayOf(1, 2, 3)
        val descriptorId = byteArrayOf(4, 5, 6)
        val json = JSONObject(
            CredentialManagerJson.buildGetRequestJson(
                getOptions(
                    challenge,
                    listOf(PublicKeyCredentialDescriptor("public-key", descriptorId, null)),
                    UserVerificationRequirement.REQUIRED
                )
            )
        )
        assertEquals("example.com", json.getString("rpId"))
        assertEquals(b64(challenge), json.getString("challenge"))
        assertEquals("required", json.getString("userVerification"))
        val allow = json.getJSONArray("allowCredentials")
        assertEquals(1, allow.length())
        assertEquals("public-key", allow.getJSONObject(0).getString("type"))
        assertEquals(b64(descriptorId), allow.getJSONObject(0).getString("id"))
        assertFalse(allow.getJSONObject(0).has("transports"))
    }

    @Test
    fun buildGetRequestJsonOmitsEmptyAllowList() {
        val json = JSONObject(CredentialManagerJson.buildGetRequestJson(getOptions(byteArrayOf(1), emptyList(), null)))
        assertFalse(json.has("allowCredentials"))
    }

    @Test
    fun buildGetRequestJsonMapsUserVerification() {
        val discouraged = JSONObject(
            CredentialManagerJson.buildGetRequestJson(getOptions(byteArrayOf(1), null, UserVerificationRequirement.DISCOURAGED))
        )
        assertEquals("discouraged", discouraged.getString("userVerification"))
        val preferred = JSONObject(
            CredentialManagerJson.buildGetRequestJson(getOptions(byteArrayOf(1), null, null))
        )
        assertEquals("preferred", preferred.getString("userVerification"))
    }

    @Test
    fun parseAssertionResponseReturnsProviderClientDataVerbatim() {
        val sentinelClientData = "sentinel-provider-client-data".toByteArray()
        val rawId = byteArrayOf(9, 8, 7)
        val authenticatorData = byteArrayOf(1, 1, 1)
        val signature = byteArrayOf(2, 2, 2)
        val userHandle = byteArrayOf(3, 3, 3)
        val json = JSONObject().apply {
            put("id", "ignored-id")
            put("rawId", b64(rawId))
            put("response", JSONObject().apply {
                put("clientDataJSON", b64(sentinelClientData))
                put("authenticatorData", b64(authenticatorData))
                put("signature", b64(signature))
                put("userHandle", b64(userHandle))
            })
        }.toString()
        val response = CredentialManagerJson.parseAssertionResponse(json)
        assertArrayEquals(sentinelClientData, response.clientDataJSON)
        assertArrayEquals(rawId, response.keyHandle)
        assertArrayEquals(authenticatorData, response.authenticatorData)
        assertArrayEquals(signature, response.signature)
        assertArrayEquals(userHandle, response.userHandle)
    }

    @Test
    fun parseAssertionResponseFallsBackToIdAndHandlesMissingUserHandle() {
        val id = byteArrayOf(4, 4)
        val json = JSONObject().apply {
            put("id", b64(id))
            put("response", JSONObject().apply {
                put("clientDataJSON", b64("sentinel".toByteArray()))
                put("authenticatorData", b64(byteArrayOf(1)))
                put("signature", b64(byteArrayOf(2)))
                put("userHandle", JSONObject.NULL)
            })
        }.toString()
        val response = CredentialManagerJson.parseAssertionResponse(json)
        assertArrayEquals(id, response.keyHandle)
        assertNull(response.userHandle)

        val absentJson = JSONObject().apply {
            put("id", b64(id))
            put("response", JSONObject().apply {
                put("clientDataJSON", b64("sentinel".toByteArray()))
                put("authenticatorData", b64(byteArrayOf(1)))
                put("signature", b64(byteArrayOf(2)))
            })
        }.toString()
        assertNull(CredentialManagerJson.parseAssertionResponse(absentJson).userHandle)
    }

    @Test
    fun parseAssertionResponseRejectsMissingClientDataJson() {
        val json = JSONObject().apply {
            put("id", b64(byteArrayOf(1)))
            put("response", JSONObject().apply {
                put("authenticatorData", b64(byteArrayOf(1)))
                put("signature", b64(byteArrayOf(2)))
            })
        }.toString()
        try {
            CredentialManagerJson.parseAssertionResponse(json)
            throw AssertionError("Expected RequestHandlingException")
        } catch (e: RequestHandlingException) {
            assertEquals(ErrorCode.DATA_ERR, e.errorCode)
        }
    }

    @Test
    fun buildCreateRequestJsonMapsFieldsAndAuthenticatorSelection() {
        val json = JSONObject(CredentialManagerJson.buildCreateRequestJson(createOptions()))
        assertEquals("example.com", json.getJSONObject("rp").getString("id"))
        assertEquals("Example", json.getJSONObject("rp").getString("name"))
        assertFalse(json.getJSONObject("rp").has("icon"))
        val user = json.getJSONObject("user")
        assertEquals(b64(byteArrayOf(7, 7)), user.getString("id"))
        assertEquals("user", user.getString("name"))
        assertEquals("User", user.getString("displayName"))
        assertEquals(b64(byteArrayOf(5, 6, 7)), json.getString("challenge"))
        val params = json.getJSONArray("pubKeyCredParams")
        assertEquals(1, params.length())
        assertEquals("public-key", params.getJSONObject(0).getString("type"))
        assertEquals(-7, params.getJSONObject(0).getInt("alg"))
        val exclude = json.getJSONArray("excludeCredentials")
        assertEquals(1, exclude.length())
        assertEquals("public-key", exclude.getJSONObject(0).getString("type"))
        assertEquals(b64(byteArrayOf(8, 8)), exclude.getJSONObject(0).getString("id"))
        val selection = json.getJSONObject("authenticatorSelection")
        assertEquals("required", selection.getString("residentKey"))
        assertTrue(selection.getBoolean("requireResidentKey"))
        assertEquals("required", selection.getString("userVerification"))
        assertEquals("none", json.getString("attestation"))
    }

    @Test
    fun buildCreateRequestJsonMapsPreferredAndDiscouragedResidentKey() {
        val preferred = JSONObject(
            CredentialManagerJson.buildCreateRequestJson(
                createOptions(
                    selection = AuthenticatorSelectionCriteria.Builder()
                        .setResidentKeyRequirement(ResidentKeyRequirement.RESIDENT_KEY_PREFERRED)
                        .build()
                )
            )
        ).getJSONObject("authenticatorSelection")
        assertEquals("preferred", preferred.getString("residentKey"))
        assertFalse(preferred.getBoolean("requireResidentKey"))
        assertEquals("preferred", preferred.getString("userVerification"))

        val discouraged = JSONObject(
            CredentialManagerJson.buildCreateRequestJson(
                createOptions(
                    selection = AuthenticatorSelectionCriteria.Builder()
                        .setRequireResidentKey(false)
                        .setResidentKeyRequirement(ResidentKeyRequirement.RESIDENT_KEY_DISCOURAGED)
                        .setRequireUserVerification(UserVerificationRequirement.DISCOURAGED)
                        .build()
                )
            )
        ).getJSONObject("authenticatorSelection")
        assertEquals("discouraged", discouraged.getString("residentKey"))
        assertFalse(discouraged.getBoolean("requireResidentKey"))
        assertEquals("discouraged", discouraged.getString("userVerification"))
    }

    @Test
    fun parseAttestationResponseDecodesFieldsAndDefaultsTransports() {
        val rawId = byteArrayOf(4, 4)
        val clientData = "sentinel-provider-client-data".toByteArray()
        val attestationObject = byteArrayOf(1, 2, 3)
        val json = JSONObject().apply {
            put("rawId", b64(rawId))
            put("response", JSONObject().apply {
                put("clientDataJSON", b64(clientData))
                put("attestationObject", b64(attestationObject))
            })
        }.toString()
        val response = CredentialManagerJson.parseAttestationResponse(json)
        assertArrayEquals(rawId, response.keyHandle)
        assertArrayEquals(clientData, response.clientDataJSON)
        assertArrayEquals(attestationObject, response.attestationObject)
        assertArrayEquals(emptyArray<String>(), response.transports)
    }

    @Test
    fun errorMapperMapsCredentialManagerExceptions() {
        assertEquals(
            ErrorCode.SECURITY_ERR,
            CredentialManagerErrorMapper.toRequestHandlingException(SecurityException("denied")).errorCode
        )
        assertEquals(
            ErrorCode.ABORT_ERR,
            CredentialManagerErrorMapper.toRequestHandlingException(GetCredentialCancellationException("canceled")).errorCode
        )
        assertEquals(
            ErrorCode.NOT_ALLOWED_ERR,
            CredentialManagerErrorMapper.toRequestHandlingException(NoCredentialException("none")).errorCode
        )
        assertEquals(
            ErrorCode.UNKNOWN_ERR,
            CredentialManagerErrorMapper.toRequestHandlingException(RuntimeException("boom")).errorCode
        )
    }

    @Test
    fun knownRegistrationsPersistOnlyForLocalAndUsbTransports() {
        assertFalse(CredentialManagerTransportSupport.shouldPersistKnownRegistration(Transport.HYBRID))
        assertFalse(CredentialManagerTransportSupport.shouldPersistKnownRegistration(Transport.CREDENTIAL_MANAGER))
        assertTrue(CredentialManagerTransportSupport.shouldPersistKnownRegistration(Transport.SCREEN_LOCK))
        assertTrue(CredentialManagerTransportSupport.shouldPersistKnownRegistration(Transport.USB))
    }
}
