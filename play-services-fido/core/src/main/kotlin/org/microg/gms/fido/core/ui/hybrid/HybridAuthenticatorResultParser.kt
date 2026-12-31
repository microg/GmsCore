/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.ui.hybrid

import android.app.Activity
import androidx.activity.result.ActivityResult
import com.google.android.gms.fido.Fido.FIDO2_KEY_CREDENTIAL_EXTRA
import com.google.android.gms.fido.fido2.api.common.AuthenticatorAssertionResponse
import com.google.android.gms.fido.fido2.api.common.AuthenticatorAttestationResponse
import com.google.android.gms.fido.fido2.api.common.AuthenticatorErrorResponse
import com.google.android.gms.fido.fido2.api.common.ErrorCode
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredential
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialDescriptor
import com.google.android.gms.fido.fido2.api.common.PublicKeyCredentialUserEntity
import org.microg.gms.fido.core.protocol.AttestationObject
import org.microg.gms.fido.core.protocol.msgs.AuthenticatorGetAssertionResponse
import org.microg.gms.fido.core.protocol.msgs.AuthenticatorMakeCredentialResponse
import org.microg.gms.fido.core.transport.CtapStatus
import org.microg.gms.fido.core.transport.CtapStatusException
import org.microg.gms.fido.core.ui.AuthenticatorActivity

/** Converts an AuthenticatorActivity result into a CTAP response or a specific CTAP error status. */
internal object HybridAuthenticatorResultParser {
    fun toMakeCredentialResponse(result: ActivityResult): AuthenticatorMakeCredentialResponse {
        val data = result.okData()
        val publicKeyCredential = data.parsePublicKeyCredential()
        val response = publicKeyCredential.response
        if (response is AuthenticatorErrorResponse) {
            throw CtapStatusException(toCtapStatus(response.errorCode), response.errorMessage)
        }
        if (response !is AuthenticatorAttestationResponse) {
            throw CtapStatusException(CtapStatus.CTAP1_ERR_OTHER)
        }
        val attestationObject = AttestationObject.decode(response.attestationObject)
        return AuthenticatorMakeCredentialResponse(
            authData = attestationObject.authData,
            fmt = attestationObject.fmt,
            attStmt = attestationObject.attStmt
        )
    }

    fun toGetAssertionResponse(result: ActivityResult): AuthenticatorGetAssertionResponse {
        val data = result.okData()
        val publicKeyCredential = data.parsePublicKeyCredential()
        val response = publicKeyCredential.response
        if (response is AuthenticatorErrorResponse) {
            throw CtapStatusException(toCtapStatus(response.errorCode), response.errorMessage)
        }
        if (response !is AuthenticatorAssertionResponse) {
            throw CtapStatusException(CtapStatus.CTAP1_ERR_OTHER)
        }
        val userEntity = data.getStringExtra(AuthenticatorActivity.KEY_USER_JSON)?.let { PublicKeyCredentialUserEntity.parseJson(it) }
            ?: response.userHandle?.let { PublicKeyCredentialUserEntity(it, "", null, "") }

        return AuthenticatorGetAssertionResponse(
            credential = PublicKeyCredentialDescriptor("public-key", response.keyHandle, null),
            authData = response.authenticatorData,
            signature = response.signature,
            user = userEntity,
            numberOfCredentials = 1
        )
    }

    fun toCtapStatus(errorCode: ErrorCode): CtapStatus = when (errorCode) {
        ErrorCode.ABORT_ERR, ErrorCode.SECURITY_ERR -> CtapStatus.CTAP2_ERR_OPERATION_DENIED
        ErrorCode.TIMEOUT_ERR -> CtapStatus.CTAP2_ERR_USER_ACTION_TIMEOUT
        ErrorCode.NOT_ALLOWED_ERR -> CtapStatus.CTAP2_ERR_NO_CREDENTIALS
        ErrorCode.NOT_SUPPORTED_ERR -> CtapStatus.CTAP2_ERR_UNSUPPORTED_OPTION
        ErrorCode.DATA_ERR -> CtapStatus.CTAP1_ERR_INVALID_PARAMETER
        else -> CtapStatus.CTAP1_ERR_OTHER
    }

    private fun ActivityResult.okData() = if (resultCode != Activity.RESULT_OK) {
        throw CtapStatusException(CtapStatus.CTAP2_ERR_OPERATION_DENIED, "Authenticator canceled")
    } else {
        data ?: throw CtapStatusException(CtapStatus.CTAP2_ERR_OPERATION_DENIED, "Authenticator canceled")
    }

    private fun android.content.Intent.parsePublicKeyCredential(): PublicKeyCredential {
        val bytes = getByteArrayExtra(FIDO2_KEY_CREDENTIAL_EXTRA)
            ?: throw CtapStatusException(CtapStatus.CTAP1_ERR_OTHER)
        return try {
            PublicKeyCredential.deserializeFromBytes(bytes)
        } catch (e: Exception) {
            throw CtapStatusException(CtapStatus.CTAP1_ERR_OTHER, cause = e)
        }
    }
}
