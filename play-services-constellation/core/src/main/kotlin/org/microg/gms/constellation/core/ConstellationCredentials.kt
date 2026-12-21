/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Process
import android.os.UserManager
import android.util.Log
import com.google.android.gms.auth.appcert.IAppCertService
import com.google.android.gms.droidguard.DroidGuardClient
import com.google.android.gms.iid.InstanceID
import com.google.android.gms.tasks.await
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.microg.gms.constellation.core.proto.ClientAuth
import org.microg.gms.constellation.core.proto.DeviceID
import org.microg.gms.constellation.core.proto.DroidGuardSignals
import org.microg.gms.constellation.core.proto.IIDTokenAuth
import org.microg.gms.constellation.core.proto.ProtoTimestamp
import org.microg.gms.settings.SettingsContract
import java.security.KeyPair
import java.security.MessageDigest
import java.security.Signature

private const val TAG = "ConstellationCreds"

class ConstellationCredentials(
    private val context: Context,
    private val storage: ConstellationStorage
) {
    data class SignedIid(
        val iidToken: String,
        val signature: ByteArray,
        val timestamp: ProtoTimestamp,
        val timestampMillis: Long
    )

    suspend fun getIidToken(senderId: String = DEFAULT_SENDER_ID): String = withContext(Dispatchers.IO) {
        val iid = InstanceID.getInstance(context.applicationContext)
        val token = iid.getToken(senderId, IID_SCOPE)
        if (token.isNullOrEmpty()) {
            throw IllegalStateException("InstanceID returned an empty token")
        }
        token
    }

    fun getKeyPair(): KeyPair = storage.getOrCreateKeyPair()

    fun signPayload(iidToken: String, epochMillis: Long = System.currentTimeMillis()): SignedIid {
        val keyPair = getKeyPair()
        val timestamp = VerificationStatusMapper.timestampFromMillis(epochMillis)
        val signatureBytes = signIidString(keyPair, iidToken, timestamp)
        return SignedIid(
            iidToken = iidToken,
            signature = signatureBytes,
            timestamp = timestamp,
            timestampMillis = epochMillis
        )
    }

    suspend fun buildClientAuth(iidToken: String): ClientAuth {
        val signed = signPayload(iidToken)
        return ClientAuth(
            device_id = buildDeviceId(iidToken),
            signature = signed.signature.toByteString(),
            sign_timestamp = signed.timestamp
        )
    }

    fun buildIidTokenAuth(iidToken: String): IIDTokenAuth {
        val signed = signPayload(iidToken)
        return IIDTokenAuth(
            iid_token = signed.iidToken,
            client_sign = signed.signature.toByteString(),
            sign_timestamp = signed.timestamp
        )
    }

    fun buildDeviceId(iidToken: String): DeviceID {
        val androidId = readAndroidId()
        val userSerial = readUserSerial()
        return DeviceID(
            iid_token = iidToken,
            primary_device_id = androidId,
            user_serial = userSerial,
            gms_android_id = androidId
        )
    }

    fun readAndroidId(): Long {
        return try {
            SettingsContract.getSettings(
                context,
                SettingsContract.CheckIn.getContentUri(context),
                arrayOf(SettingsContract.CheckIn.ANDROID_ID)
            ) { cursor -> cursor.getLong(0) }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read Android ID from CheckIn settings", e)
            0L
        }
    }

    fun readUserSerial(): Long {
        return try {
            val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
            userManager?.getSerialNumberForUser(Process.myUserHandle()) ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    suspend fun fetchDroidGuardSignals(iidToken: String, rpcName: String): DroidGuardSignals? {
        val cachedToken = storage.getDroidGuardToken()
        val dgResult = withTimeoutOrNull(DROIDGUARD_TIMEOUT_MS) {
            try {
                val input = hashMapOf(
                    "iidHash" to computeDroidGuardIidHash(iidToken),
                    "rpc" to rpcName
                )
                DroidGuardClient.getResults(context.applicationContext, DROIDGUARD_FLOW, input).await()
            } catch (e: Exception) {
                Log.w(TAG, "DroidGuard attestation unavailable for $rpcName: ${e.javaClass.simpleName}")
                null
            }
        }
        if (dgResult.isNullOrEmpty() && cachedToken.isNullOrEmpty()) {
            return null
        }
        return DroidGuardSignals(
            droidguard_result = dgResult.orEmpty(),
            droidguard_token = cachedToken.orEmpty()
        )
    }

    suspend fun fetchSpatulaHeaderBestEffort(): String? = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val actions = listOf(ACTION_APP_CERT_MODERN, ACTION_APP_CERT_LEGACY)
        for (action in actions) {
            val header = bindAndQuerySpatula(appContext, action)
            if (!header.isNullOrEmpty()) return@withContext header
        }
        null
    }

    private suspend fun bindAndQuerySpatula(appContext: Context, action: String): String? {
        val binderDeferred = CompletableDeferred<IBinder?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                binderDeferred.complete(service)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                binderDeferred.complete(null)
            }
        }
        val intent = Intent(action).setPackage(appContext.packageName)
        var bound = false
        return try {
            bound = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            if (!bound) return null
            val binder = withTimeoutOrNull(APP_CERT_BIND_TIMEOUT_MS) { binderDeferred.await() } ?: return null
            val service = IAppCertService.Stub.asInterface(binder) ?: return null
            withTimeoutOrNull(APP_CERT_CALL_TIMEOUT_MS) {
                service.getSpatulaHeader(appContext.packageName)
            }
        } catch (e: Exception) {
            Log.d(TAG, "AppCert spatula header unavailable via $action: ${e.javaClass.simpleName}")
            null
        } finally {
            if (bound) {
                runCatching { appContext.unbindService(connection) }
            }
        }
    }

    companion object {
        const val DEFAULT_SENDER_ID = "496232013492"
        const val READ_ONLY_SENDER_ID = "745476177629"
        const val IID_SCOPE = "GCM"
        const val DROIDGUARD_FLOW = "constellation_verify"

        private const val ACTION_APP_CERT_MODERN = "com.google.android.gms.auth.APP_CERT"
        private const val ACTION_APP_CERT_LEGACY = "com.google.android.gms.auth.be.appcert.AppCertService"
        private const val DROIDGUARD_TIMEOUT_MS = 15_000L
        private const val APP_CERT_BIND_TIMEOUT_MS = 3_000L
        private const val APP_CERT_CALL_TIMEOUT_MS = 5_000L

        fun formatSigningInput(iidToken: String, timestamp: ProtoTimestamp): String {
            return "$iidToken:${timestamp.seconds}:${timestamp.nanos}"
        }

        fun signIidString(keyPair: KeyPair, iidToken: String, timestamp: ProtoTimestamp): ByteArray {
            val payload = formatSigningInput(iidToken, timestamp).toByteArray(Charsets.UTF_8)
            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(keyPair.private)
            signer.update(payload)
            return signer.sign()
        }

        fun verifyIidSignature(keyPair: KeyPair, iidToken: String, timestamp: ProtoTimestamp, signatureBytes: ByteArray): Boolean {
            val payload = formatSigningInput(iidToken, timestamp).toByteArray(Charsets.UTF_8)
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(keyPair.public)
            verifier.update(payload)
            return verifier.verify(signatureBytes)
        }

        fun computeDroidGuardIidHash(iidToken: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(iidToken.toByteArray(Charsets.UTF_8))
            val padded = digest.copyOf(64)
            return ByteString.of(*padded).base64().trimEnd('=').take(32)
        }
    }
}
