/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.transport.credentialmanager

import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException
import androidx.fragment.app.FragmentActivity
import com.google.android.gms.fido.fido2.api.common.AuthenticatorAssertionResponse
import com.google.android.gms.fido.fido2.api.common.AuthenticatorAttestationResponse
import com.google.android.gms.fido.fido2.api.common.BrowserRequestOptions
import com.google.android.gms.fido.fido2.api.common.ErrorCode
import com.google.android.gms.fido.fido2.api.common.RequestOptions
import kotlinx.coroutines.CancellationException
import org.microg.gms.fido.core.RequestHandlingException
import org.microg.gms.fido.core.RequestOptionsType
import org.microg.gms.fido.core.getOrigin
import org.microg.gms.fido.core.registerOptions
import org.microg.gms.fido.core.signOptions
import org.microg.gms.fido.core.transport.AuthenticatorResponseWithUser
import org.microg.gms.fido.core.transport.Transport
import org.microg.gms.fido.core.transport.TransportHandler
import org.microg.gms.fido.core.transport.TransportHandlerCallback
import org.microg.gms.fido.core.type

private const val LOG_TAG = "FidoCredManager"
private const val PERMISSION_SET_ORIGIN = "android.permission.CREDENTIAL_MANAGER_SET_ORIGIN"

/** Forwards an incoming hybrid request to Android Credential Manager (Android 14+). */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class CredentialManagerTransportHandler(
    private val activity: FragmentActivity,
    callback: TransportHandlerCallback? = null
) : TransportHandler(Transport.CREDENTIAL_MANAGER, callback) {
    private val originPermissionGranted: Boolean by lazy {
        val granted = ContextCompat.checkSelfPermission(activity, PERMISSION_SET_ORIGIN) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            Log.w(LOG_TAG, "CREDENTIAL_MANAGER_SET_ORIGIN permission not granted; Credential Manager transport disabled")
        }
        granted
    }

    override val isSupported: Boolean
        get() = originPermissionGranted

    override suspend fun start(
        options: RequestOptions,
        callerPackage: String,
        pinRequested: Boolean,
        pin: String?,
        credentialIdString: String?
    ): AuthenticatorResponseWithUser<*> {
        val clientDataHash = (options as? BrowserRequestOptions)?.clientDataHash
            ?: throw RequestHandlingException(ErrorCode.DATA_ERR, "Credential Manager transport requires clientDataHash")
        val origin = getOrigin(activity, options, callerPackage)
        invokeStatusChanged(TransportHandlerCallback.STATUS_WAITING_FOR_USER)
        return try {
            when (options.type) {
                RequestOptionsType.SIGN -> performGetCredential(options, origin, clientDataHash)
                RequestOptionsType.REGISTER -> performCreateCredential(options, origin, clientDataHash)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RequestHandlingException) {
            logFailure(e)
            throw e
        } catch (e: Exception) {
            logFailure(e)
            throw CredentialManagerErrorMapper.toRequestHandlingException(e)
        }
    }

    private suspend fun performGetCredential(
        options: RequestOptions,
        origin: String,
        clientDataHash: ByteArray
    ): AuthenticatorResponseWithUser<AuthenticatorAssertionResponse> {
        val signOptions = options.signOptions
        Log.d(
            LOG_TAG,
            "getCredential start type=SIGN rpId=${signOptions.rpId} origin=$origin " +
                "clientDataHashLen=${clientDataHash.size} allowListCount=${signOptions.allowList.orEmpty().size} " +
                "userVerification=${signOptions.requireUserVerification ?: "preferred"}"
        )
        val requestJson = CredentialManagerJson.buildGetRequestJson(signOptions)
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(GetPublicKeyCredentialOption(requestJson, clientDataHash))
            .setOrigin(origin)
            .build()
        val result = CredentialManager.create(activity).getCredential(activity, request)
        val credential = result.credential
        if (credential !is PublicKeyCredential) {
            throw RequestHandlingException(ErrorCode.DATA_ERR, "Credential Manager returned unexpected credential type")
        }
        val response = CredentialManagerJson.parseAssertionResponse(credential.authenticationResponseJson)
        Log.d(
            LOG_TAG,
            "getCredential success credentialIdLen=${response.keyHandle.size} " +
                "clientDataJSONLen=${response.clientDataJSON.size} " +
                "authenticatorDataLen=${response.authenticatorData.size} " +
                "signatureLen=${response.signature.size} userHandleLen=${response.userHandle?.size ?: 0}"
        )
        return AuthenticatorResponseWithUser(response, null)
    }

    private suspend fun performCreateCredential(
        options: RequestOptions,
        origin: String,
        clientDataHash: ByteArray
    ): AuthenticatorResponseWithUser<AuthenticatorAttestationResponse> {
        val registerOptions = options.registerOptions
        Log.d(
            LOG_TAG,
            "createCredential start type=REGISTER rpId=${registerOptions.rp.id} origin=$origin " +
                "clientDataHashLen=${clientDataHash.size} excludeListCount=${registerOptions.excludeList.orEmpty().size} " +
                "userVerification=${registerOptions.authenticatorSelection?.requireUserVerification ?: "preferred"}"
        )
        val requestJson = CredentialManagerJson.buildCreateRequestJson(registerOptions)
        val request = CreatePublicKeyCredentialRequest(requestJson, clientDataHash, false, origin, null, false)
        val result = CredentialManager.create(activity).createCredential(activity, request)
        if (result !is CreatePublicKeyCredentialResponse) {
            throw RequestHandlingException(ErrorCode.DATA_ERR, "Credential Manager returned unexpected response type")
        }
        val response = CredentialManagerJson.parseAttestationResponse(result.registrationResponseJson)
        Log.d(
            LOG_TAG,
            "createCredential success credentialIdLen=${response.keyHandle.size} " +
                "clientDataJSONLen=${response.clientDataJSON.size} " +
                "attestationObjectLen=${response.attestationObject.size} transportsCount=${response.transports.size}"
        )
        return AuthenticatorResponseWithUser(response, registerOptions.user)
    }

    @SuppressLint("RestrictedApi")
    private fun providerErrorType(e: Exception): String? = when (e) {
        is GetCredentialException -> e.type
        is CreateCredentialException -> e.type
        else -> null
    }

    private fun logFailure(e: Exception) {
        Log.w(LOG_TAG, "Credential Manager failed: ${e.javaClass.simpleName} type=${providerErrorType(e)} message=${e.message}")
    }
}
