package org.microg.gms.cryptauth

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import org.microg.gms.auth.AuthConstants
import org.microg.gms.auth.appcert.AppCertManager
import com.google.android.gms.BuildConfig
import cryptauthv2.ApplicationSpecificMetadata
import cryptauthv2.ClientAppMetadata
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.microg.gms.common.Constants
import org.microg.gms.common.DeviceConfiguration
import org.microg.gms.common.PackageUtils
import org.microg.gms.common.Utils
import org.microg.gms.profile.Build
import java.io.IOException
import kotlin.math.roundToInt


private const val CRYPTAUTH_BASE_URL = "https://cryptauthenrollment.googleapis.com"

private const val API_KEY = "AIzaSyAP-gfH3qvi6vgHZbSYwQ_XHqV_mXHhzIk"

internal suspend fun Context.enrollCryptAuthKeys(authToken: String, account: Account, instanceId: String, instanceToken: String, androidId: Long) {
    // CryptAuth sync request tells server whether or not screenlock is enabled

    val deviceConfig = DeviceConfiguration(this)
    val clientAppMetadata = ClientAppMetadata(
        application_specific_metadata = listOf(
            ApplicationSpecificMetadata(
                gcm_registration_id = instanceToken.toByteArray().toByteString(),
                notification_enabled = true,
                device_software_version = "%09d".format(BuildConfig.VERSION_CODE).let {
                    "${it.substring(0, 2)}.${it.substring(2, 4)}.${it.substring(4, 6)} (190800-{{cl}})"
                },
                device_software_version_code = BuildConfig.VERSION_CODE.toLong(),
                device_software_package = Constants.GMS_PACKAGE_NAME
            )
        ),
        instance_id = instanceId,
        instance_id_token = instanceToken,
        android_device_id = androidId,
        locale = Utils.getLocale(this).toString().replace("_", "-"),
        device_os_version = Build.DISPLAY ?: "",
        device_os_version_code = Build.VERSION.SDK_INT.toLong(),
        device_os_release = Build.VERSION.CODENAME?: "",
        device_display_diagonal_mils = (deviceConfig.diagonalInch / 1000).roundToInt(),
        device_model = Build.MODEL ?: "",
        device_manufacturer = Build.MANUFACTURER ?: "",
        device_type = ClientAppMetadata.DeviceType.ANDROID,
        using_secure_screenlock = isLockscreenConfigured(),
        bluetooth_radio_supported = true, // TODO actual value? doesn't seem relevant
        // bluetooth_radio_enabled = false,
        ble_radio_supported = true, // TODO: actual value? doesn't seem relevant
        mobile_data_supported = true, // TODO: actual value? doesn't seem relevant
        // droid_guard_response = "…"
    )
        .encodeByteString()
        .base64()

    val jsonBody = JSONObject(mapOf(
        "applicationName" to Constants.GMS_PACKAGE_NAME,
        "clientVersion" to "1.0.0",
        "clientMetadata" to JSONObject(mapOf(
            "invocationReason" to "NEW_ACCOUNT"
        )),
        "clientAppMetadata" to clientAppMetadata,
    ))

    val spatulaHeader = AppCertManager(this).getSpatulaHeader(packageName)
    val certificate = PackageUtils.firstSignatureDigest(this, packageName) ?: throw IOException("Package signature is unavailable")
    enrollCryptAuthKeys(account, jsonBody, EnrollmentGrpcTransport(CRYPTAUTH_BASE_URL, authToken, API_KEY, packageName, certificate, spatulaHeader))
}

internal fun Context.enrollCryptAuthKeys(account: Account, metadata: JSONObject, transport: EnrollmentProtocol.Transport) {
    EnrollmentStore(this).use { store ->
        val accountId = "${account.type}:${account.name}"
        store.lockAccount(accountId).use {
            // Read and, if needed, create the generation while holding the same lock as enrollment writes.
            val accountManager = AccountManager.get(this)
            val generation = accountManager.getUserData(account, EnrollmentAccountReceiver.GENERATION_USERDATA)
                    ?: EnrollmentAccountReceiver.newGeneration().also {
                        accountManager.setUserData(account, EnrollmentAccountReceiver.GENERATION_USERDATA, it)
                    }
            val storedGeneration = store.getGeneration(accountId)
            if (storedGeneration != null && storedGeneration != generation) {
                // Same-name re-adds must not inherit the removed account's credentials, including below API 26.
                store.removeAccount(accountId)
            }
            store.bindLegacyAccount(accountId, account.name, generation)
            val present = (AuthConstants.DEFAULT_ACCOUNT_TYPE == account.type || AuthConstants.WORK_ACCOUNT_TYPE == account.type) &&
                    accountManager.getAccountsByType(account.type).any { it.name == account.name }
            if (!present) throw IOException("CryptAuth account no longer exists")
            for (stored in store.enumerateAccounts()) {
                val separator = stored.indexOf(':')
                val type = if (separator < 0) AuthConstants.DEFAULT_ACCOUNT_TYPE else stored.substring(0, separator)
                val name = if (separator < 0) stored else stored.substring(separator + 1)
                val expectedGeneration = store.getGeneration(stored)
                if (type != AuthConstants.DEFAULT_ACCOUNT_TYPE && type != AuthConstants.WORK_ACCOUNT_TYPE ||
                        !accountManager.getAccountsByType(type).any { it.name == name }) {
                    store.removeAccountIfGeneration(stored, expectedGeneration)
                }
            }
            val protocol = EnrollmentProtocol(store, accountId, generation, listOf("PublicKey", "authzen", "fido:android_software_key"))
            protocol.run(metadata, transport)
        }
    }
}
