/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.transport.screenlock

import android.app.KeyguardManager
import android.os.Build.VERSION.SDK_INT
import android.util.Base64
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricPrompt
import androidx.core.content.getSystemService
import androidx.fragment.app.FragmentActivity
import com.google.android.gms.fido.fido2.api.common.*
import com.google.android.gms.safetynet.SafetyNet
import com.google.android.gms.tasks.await
import kotlinx.coroutines.suspendCancellableCoroutine
import org.microg.gms.common.Constants
import org.microg.gms.fido.core.*
import org.microg.gms.fido.core.protocol.*
import org.microg.gms.fido.core.transport.AuthenticatorResponseWithUser
import org.microg.gms.fido.core.transport.Transport
import org.microg.gms.fido.core.transport.TransportHandler
import org.microg.gms.fido.core.transport.TransportHandlerCallback
import org.microg.gms.utils.toBase64
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val KEY_ATTESTATION_OID = "1.3.6.1.4.1.11129.2.1.17"

internal fun Array<Certificate>.hasKeyAttestationExtension(): Boolean {
    val leaf = firstOrNull() as? X509Certificate ?: return false
    // Retrying key generation without an attestation challenge can still produce a time-valid certificate.
    return runCatching {
        leaf.checkValidity()
        leaf.getExtensionValue(KEY_ATTESTATION_OID)?.isNotEmpty() == true
    }.getOrDefault(false)
}

@RequiresApi(23)
class ScreenLockTransportHandler(private val activity: FragmentActivity, callback: TransportHandlerCallback? = null) :
    TransportHandler(Transport.SCREEN_LOCK, callback) {
    private val store by lazy { ScreenLockCredentialStore(activity) }
    private val database by lazy { Database(activity) }

    override val isSupported: Boolean
        get() = activity.getSystemService<KeyguardManager>()?.isDeviceSecure == true

    suspend fun showBiometricPrompt(applicationName: String, signature: Signature?) {
        suspendCancellableCoroutine<BiometricPrompt.AuthenticationResult> { continuation ->
            val prompt = BiometricPrompt(activity, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    continuation.resume(result)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val errorMessage = when (errorCode) {
                        BiometricPrompt.ERROR_CANCELED, BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_NEGATIVE_BUTTON -> "User canceled verification"
                        else -> errString.toString()
                    }
                    continuation.resumeWithException(RequestHandlingException(ErrorCode.NOT_ALLOWED_ERR, errorMessage))
                }
            })
            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle(activity.getString(R.string.fido_biometric_prompt_title))
                .setDescription(
                    activity.getString(
                        R.string.fido_biometric_prompt_body,
                        applicationName
                    )
                )
                .setNegativeButtonText(activity.getString(android.R.string.cancel))
                .build()
            invokeStatusChanged(TransportHandlerCallback.STATUS_WAITING_FOR_USER)
            if (signature != null) {
                prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(signature))
            } else {
                prompt.authenticate(promptInfo)
            }
            continuation.invokeOnCancellation { prompt.cancelAuthentication() }
        }
    }

    suspend fun getActiveSignature(
        options: RequestOptions,
        callingPackage: String,
        keyId: ByteArray
    ): Signature {
        val signature =
            store.getSignature(options.rpId, keyId) ?: throw RequestHandlingException(ErrorCode.INVALID_STATE_ERR)
        showBiometricPrompt(getApplicationName(activity, options, callingPackage), signature)
        return signature
    }

    fun getCredentialData(aaguid: ByteArray, credentialId: CredentialId, coseKey: CoseKey) = AttestedCredentialData(
        aaguid,
        credentialId.encode(),
        coseKey.encode()
    )

    fun getAuthenticatorData(
        rpId: String,
        credentialData: AttestedCredentialData?,
        userPresent: Boolean = true,
        userVerified: Boolean = true,
        signCount: Int = 0
    ) = AuthenticatorData(
        rpId.toByteArray().digest("SHA-256"),
        userPresent = userPresent,
        userVerified = userVerified,
        signCount = signCount,
        attestedCredentialData = credentialData
    )

    suspend fun register(
        options: RequestOptions,
        callerPackage: String
    ): AuthenticatorResponseWithUser<AuthenticatorAttestationResponse> {
        if (options.type != RequestOptionsType.REGISTER) throw RequestHandlingException(ErrorCode.INVALID_STATE_ERR)
        val knownRegistrationInfo = database.getKnownRegistrationInfo(options.rpId)
            .filter { it.transport == Transport.SCREEN_LOCK }
        for (descriptor in options.registerOptions.excludeList.orEmpty()) {
            val credentialBase64 = descriptor.id.toBase64(Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE)
            val excluded = knownRegistrationInfo.any { it.credential == credentialBase64 }
            if (store.containsKey(options.rpId, descriptor.id) || excluded) {
                throw RequestHandlingException(
                    ErrorCode.NOT_ALLOWED_ERR,
                    "An excluded credential has already been registered with the device"
                )
            }
        }
        val (clientData, clientDataHash) = getClientDataAndHash(activity, options, callerPackage)
        val keyId = store.createKey(options.rpId, clientDataHash)
        val publicKey =
            store.getPublicKey(options.rpId, keyId) ?: throw RequestHandlingException(ErrorCode.INVALID_STATE_ERR)

        // We're ignoring the signature object as we don't need it for registration
        val signature = getActiveSignature(options, callerPackage, keyId)

        val skipAttestation = options.registerOptions.skipAttestation
        val attestationChain = if (!skipAttestation && SDK_INT >= 24) {
            runCatching { store.getCertificateChain(options.rpId, keyId) }.getOrNull()
                ?.takeIf { it.hasKeyAttestationExtension() }
        } else null
        val useSafetyNet = !skipAttestation && SDK_INT < 24
        val aaguid = if (attestationChain != null || useSafetyNet) AAGUID else ByteArray(16)

        val (x, y) = (publicKey as ECPublicKey).w.let { it.affineX to it.affineY }
        val coseKey = CoseKey(EC2Algorithm.ES256, x, y, 1, 32)
        val credentialId = CredentialId(1, keyId, options.rpId, publicKey)

        val credentialData = getCredentialData(aaguid, credentialId, coseKey)
        val authenticatorData = getAuthenticatorData(options.rpId, credentialData)

        val attestationObject = when {
            attestationChain != null -> try {
                createAndroidKeyAttestation(signature, authenticatorData, clientDataHash, attestationChain)
            } catch (e: Exception) {
                Log.w("FidoScreenLockTransport", e)
                NoneAttestationObject(authenticatorData)
            }
            useSafetyNet -> try {
                createSafetyNetAttestation(authenticatorData, clientDataHash)
            } catch (e: Exception) {
                Log.w("FidoScreenLockTransport", e)
                NoneAttestationObject(authenticatorData)
            }
            else -> NoneAttestationObject(authenticatorData)
        }

        return AuthenticatorResponseWithUser(
            AuthenticatorAttestationResponse(
                credentialId.encode(),
                clientData,
                attestationObject.encode(),
                arrayOf("internal")
            ),
            options.registerOptions.user
        )
    }

    @RequiresApi(24)
    private fun createAndroidKeyAttestation(
        signature: Signature,
        authenticatorData: AuthenticatorData,
        clientDataHash: ByteArray,
        attestationChain: Array<Certificate>
    ): AndroidKeyAttestationObject {
        signature.update(authenticatorData.encode() + clientDataHash)
        val sig = signature.sign()
        return AndroidKeyAttestationObject(
            authenticatorData,
            EC2Algorithm.ES256,
            sig,
            attestationChain.map { it.encoded })
    }

    private suspend fun createSafetyNetAttestation(
        authenticatorData: AuthenticatorData,
        clientDataHash: ByteArray
    ): AndroidSafetyNetAttestationObject {
        val response = SafetyNet.getClient(activity).attest(
            (authenticatorData.encode() + clientDataHash).digest("SHA-256"),
            "AIzaSyDqVnJBjE5ymo--oBJt3On7HQx9xNm1RHA"
        ).await()
        return AndroidSafetyNetAttestationObject(
            authenticatorData,
            Constants.GMS_VERSION_CODE.toString(),
            response.jwsResult.toByteArray()
        )
    }

    suspend fun sign(
        options: RequestOptions,
        callerPackage: String,
        credentialIdString: String?
    ): AuthenticatorResponseWithUser<AuthenticatorAssertionResponse> {
        if (options.type != RequestOptionsType.SIGN) throw RequestHandlingException(ErrorCode.INVALID_STATE_ERR)
        if (options.signOptions.allowList.isNullOrEmpty() && credentialIdString == null) throw RequestHandlingException(ErrorCode.NOT_ALLOWED_ERR)
        val knownRegistrationInfo = database.getKnownRegistrationInfo(options.rpId)
                .filter { it.transport == Transport.SCREEN_LOCK }
                .associateBy { runCatching { CredentialId.decodeTypeAndDataByBase64(it.credential) }.getOrNull() }
                .filterKeys { it != null && it.first == 1.toByte() && store.containsKey(options.rpId, it.second) }
                .mapKeys { CredentialId(it.key!!.first, it.key!!.second, options.rpId, store.getPublicKey(options.rpId, it.key!!.second)!!) }
        val credential = runCatching { credentialIdString?.let { CredentialId.decodeTypeAndDataByBase64(it) } }.getOrNull()
        val candidates = if (options.signOptions.allowList.isNullOrEmpty()) {
            knownRegistrationInfo
                .filterKeys { credential == null || (credential.first == it.type && credential.second.contentEquals(it.data)) }
        } else {
            options.signOptions.allowList.orEmpty()
                .mapNotNull { runCatching { CredentialId.decodeTypeAndData(it.id) }.getOrNull() }
                .filter { it.first == 1.toByte() && store.containsKey(options.rpId, it.second) }
                .map { CredentialId(it.first, it.second, options.rpId, store.getPublicKey(options.rpId, it.second)!!) }
                .associateWith { knownRegistrationInfo[it] }
        }
        if (candidates.isEmpty()) {
            // Show a biometric prompt even if no matching key to effectively rate-limit
            showBiometricPrompt(getApplicationName(activity, options, callerPackage), null)
            throw RequestHandlingException(
                ErrorCode.NOT_ALLOWED_ERR,
                "Cannot find credential in local KeyStore or database"
            )
        }
        val (credentialId, credentialUserInfo) = candidates.entries.first()
        val actualUser = credentialUserInfo?.let { PublicKeyCredentialUserEntity.parseJson(it.userJson) }
        val (clientData, clientDataHash) = getClientDataAndHash(activity, options, callerPackage)
        val keyId = credentialId.data
        val authenticatorData = getAuthenticatorData(options.rpId, null)

        val signature = getActiveSignature(options, callerPackage, keyId)
        signature.update(authenticatorData.encode() + clientDataHash)
        val sig = signature.sign()

        return AuthenticatorResponseWithUser(
            AuthenticatorAssertionResponse(
                credentialId.encode(),
                clientData,
                authenticatorData.encode(),
                sig,
                actualUser?.id
            ),
            actualUser
        )
    }

    @RequiresApi(24)
    override suspend fun start(
        options: RequestOptions,
        callerPackage: String,
        pinRequested: Boolean,
        pin: String?,
        credentialIdString: String?
    ): AuthenticatorResponseWithUser<*> =
        when (options.type) {
            RequestOptionsType.REGISTER -> register(options, callerPackage)
            RequestOptionsType.SIGN -> sign(options, callerPackage, credentialIdString)
        }

    override fun shouldBeUsedInstantly(options: RequestOptions, credential: String?): Boolean {
        if (options.type != RequestOptionsType.SIGN) return false
        for (descriptor in options.signOptions.allowList.orEmpty()) {
            try {
                val (type, data) = CredentialId.decodeTypeAndData(descriptor.id)
                if (type == 1.toByte() && store.containsKey(options.rpId, data)) {
                    return true
                }
            } catch (e: Exception) {
                // Ignore
            }
        }
        if (credential != null &&
            database.getKnownRegistrationTransport(options.rpId, credential) == Transport.SCREEN_LOCK) {
            try {
                val (type, data) = CredentialId.decodeTypeAndDataByBase64(credential)
                if (type == 1.toByte() && store.containsKey(options.rpId, data)) {
                    return true
                }
            } catch (e: Exception) {
                // Ignore
            }
        }
        return false
    }

    companion object {
        private val AAGUID = byteArrayOf(
            0xb9.toByte(), 0x3f, 0xd9.toByte(), 0x61, 0xf2.toByte(), 0xe6.toByte(), 0x46, 0x2f,
            0xb1.toByte(), 0x22, 0x82.toByte(), 0x00, 0x22, 0x47, 0xde.toByte(), 0x78
        )
    }
}
