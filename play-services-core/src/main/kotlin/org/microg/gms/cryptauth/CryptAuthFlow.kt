package org.microg.gms.cryptauth

import android.accounts.Account
import android.app.KeyguardManager
import android.content.Context
import android.os.Bundle
import android.util.Base64
import android.util.Log
import com.google.android.gms.BuildConfig
import com.google.android.gms.common.Scopes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.microg.gms.auth.AuthConstants
import org.microg.gms.auth.AuthManager
import org.microg.gms.checkin.LastCheckinInfo
import org.microg.gms.common.Constants
import org.microg.gms.common.PackageUtils
import org.microg.gms.gcm.GcmConstants
import org.microg.gms.gcm.GcmDatabase
import org.microg.gms.gcm.RegisterRequest
import org.microg.gms.gcm.completeRegisterRequest
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.MessageDigest

private const val TAG = "CryptAuthFlow"

private const val GCM_REGISTER_SENDER = "16502139086"
private const val GCM_REGISTER_SUBTYPE = "16502139086"
private const val GCM_REGISTER_SUBSCRIPTION = "16502139086"
private const val GCM_REGISTER_SCOPE = "GCM"
private const val GCM_REGISTER_CLIV = "iid-202414000"
private const val GCM_REGISTER_INFO = "0wqs6iYsl_URQEb1aBJ6XhzCbHSr-hg"

private const val RSA_KEY_SIZE = 2048

private const val AFTER_REQUEST_DELAY = 5000L

suspend fun Context.sendDeviceScreenlockState(account: Account): Boolean = withContext(Dispatchers.IO) {
    // Ensure that device is checked in
    val checkinInfo = LastCheckinInfo.read(this@sendDeviceScreenlockState)
    if (checkinInfo.androidId == 0L) {
        Log.w(TAG, "Device is not checked in, as it doesn't have an Android ID. Cannot perform cryptauth flow.")
        return@withContext false
    }

    // Instance ID token for use in CryptAuth query
    val instanceId = EnrollmentStore(this@sendDeviceScreenlockState).use { store ->
        store.instanceId ?: store.getOrCreateInstanceId(generateAppId())
    }
    val instanceToken = registerForCryptAuth(checkinInfo, instanceId).getString(GcmConstants.EXTRA_REGISTRATION_ID)
    if (instanceToken == null) {
        Log.w(TAG, "No instance ID was gathered. Is GCM enabled, has there been a checkin?")
        return@withContext false
    }

    try {
        // Auth token for use in CryptAuth query
        val authToken = authenticateForCryptAuth(account)
        if (authToken == null) {
            Log.w(TAG, "Authentication failed. Cannot perform cryptauth flow.")
            return@withContext false
        }
        enrollCryptAuthKeys(authToken, account, instanceId, instanceToken, checkinInfo.androidId)
        delay(AFTER_REQUEST_DELAY)
        true
    } catch (e: IOException) {
        Log.w(TAG, "CryptAuth enrollment failed (${e.javaClass.simpleName})")
        false
    } catch (e: java.security.GeneralSecurityException) {
        Log.w(TAG, "CryptAuth key operation failed (${e.javaClass.simpleName})")
        false
    } catch (e: org.json.JSONException) {
        Log.w(TAG, "Unexpected CryptAuth response format")
        false
    }
}

private suspend fun Context.registerForCryptAuth(checkinInfo: LastCheckinInfo, instanceId: String): Bundle = completeRegisterRequest(
    context = this,
    database = GcmDatabase(this),
    request = RegisterRequest().build(this)
        .checkin(checkinInfo)
        .app("com.google.android.gms", (PackageUtils.firstSignatureDigest(this, packageName) ?: throw IOException("Package signature is unavailable")).lowercase(), BuildConfig.VERSION_CODE)
        .sender(GCM_REGISTER_SENDER)
        .extraParam("subscription", GCM_REGISTER_SUBSCRIPTION)
        .extraParam("X-subscription", GCM_REGISTER_SUBSCRIPTION)
        .extraParam("subtype", GCM_REGISTER_SUBTYPE)
        .extraParam("X-subtype", GCM_REGISTER_SUBTYPE)
        .extraParam("app_ver", BuildConfig.VERSION_CODE.toString())
        .extraParam("osv", "29")
        .extraParam("cliv", GCM_REGISTER_CLIV)
        .extraParam("gmsv", BuildConfig.VERSION_CODE.toString())
        .extraParam("appid", instanceId)
        .extraParam("scope", GCM_REGISTER_SCOPE)
        .extraParam("app_ver_name","%09d".format(BuildConfig.VERSION_CODE).let {
            "${it.substring(0, 2)}.${it.substring(2, 4)}.${it.substring(4, 6)} (190800-{{cl}})"
        })
        .info(GCM_REGISTER_INFO)
)

private suspend fun Context.authenticateForCryptAuth(account: Account): String? {
    val cryptAuthServiceOauth2 = AuthConstants.SCOPE_OAUTH2 + Scopes.CRYPTAUTH
    val authManager = AuthManager(this, account.name, Constants.GMS_PACKAGE_NAME, cryptAuthServiceOauth2)
    authManager.accountType = account.type
    return withContext(Dispatchers.IO) { authManager.requestAuth(false).auth }
}

/**
 * Generates an app / instance ID based on the hash of the public key of an RSA keypair.
 * The key itself is never used.
 */
fun generateAppId(): String {
    val rsaGenerator = KeyPairGenerator.getInstance("RSA")
    rsaGenerator.initialize(RSA_KEY_SIZE)
    val keyPair = rsaGenerator.generateKeyPair()

    val digest = MessageDigest.getInstance("SHA1").digest(keyPair.public.encoded)
    digest[0] = ((112 + (0xF and digest[0].toInt())) and 0xFF).toByte()
    return Base64.encodeToString(
        digest, 0, 8, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    )
}

fun Context.isLockscreenConfigured(): Boolean {
    val service: KeyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    return if (android.os.Build.VERSION.SDK_INT >= 23) {
        service.isDeviceSecure
    } else {
        service.isKeyguardSecure
    }
}
