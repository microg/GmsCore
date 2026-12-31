/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

@file:RequiresApi(Build.VERSION_CODES.O)

package org.microg.gms.constellation.core.proto.builder

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.UserManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Base64
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import androidx.core.content.getSystemService
import com.google.android.gms.droidguard.DroidGuard
import com.google.android.gms.tasks.await
import okio.ByteString.Companion.toByteString
import org.microg.gms.common.Constants
import org.microg.gms.constellation.core.ConstellationStateStore
import org.microg.gms.constellation.core.GServices
import org.microg.gms.constellation.core.authManager
import org.microg.gms.constellation.core.proto.ClientInfo
import org.microg.gms.constellation.core.proto.CountryInfo
import org.microg.gms.constellation.core.proto.DeviceID
import org.microg.gms.constellation.core.proto.DeviceType
import org.microg.gms.constellation.core.proto.DroidGuardSignals
import org.microg.gms.constellation.core.proto.GaiaSignals
import org.microg.gms.constellation.core.proto.NetworkSignal
import org.microg.gms.constellation.core.proto.SimOperatorInfo
import org.microg.gms.constellation.core.proto.UserProfileType
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

private const val TAG = "ClientInfoBuilder"
private const val PREFS_NAME = "constellation_prefs"

@SuppressLint("HardwareIds")
suspend operator fun ClientInfo.Companion.invoke(
    context: Context,
    buildContext: RequestBuildContext,
    rpc: String,
    omitDroidGuardSignals: Boolean = false
): ClientInfo {
    val packageInfo = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0)
    }.getOrNull()
    val locale = Locale.getDefault().let { "${it.language}_${it.country}" }

    return ClientInfo(
        device_id = DeviceID(context, buildContext.iidToken),
        client_public_key = context.authManager.getOrCreateKeyPair().public.encoded.toByteString(),
        locale = locale,
        gmscore_version_number = Constants.GMS_VERSION_CODE / 1000,
        gmscore_version = packageInfo?.versionName ?: "",
        android_sdk_version = Build.VERSION.SDK_INT,
        user_profile_type = UserProfileType.REGULAR_USER,
        gaia_tokens = buildContext.gaiaTokens,
        country_info = CountryInfo(context),
        connectivity_infos = NetworkSignal.getList(context),
        model = Build.MODEL,
        manufacturer = Build.MANUFACTURER,
        partial_sim_infos = SimOperatorInfo.getList(context),
        device_type = DeviceType.DEVICE_TYPE_PHONE,
        is_wearable_standalone = false,
        gaia_signals = GaiaSignals(context),
        device_fingerprint = Build.FINGERPRINT,
        droidguard_signals = if (omitDroidGuardSignals) {
            null
        } else {
            DroidGuardSignals(context, buildContext.iidToken, rpc)
        }
    )
}

@SuppressLint("HardwareIds")
operator fun DeviceID.Companion.invoke(context: Context, iidToken: String): DeviceID {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var gmsAndroidId = prefs.getLong("gms_android_id", 0L)
    if (gmsAndroidId == 0L) {
        gmsAndroidId = GServices.getLong(context.contentResolver, "android_id", 0L)
        if (gmsAndroidId == 0L) {
            val androidIdStr = runCatching {
                android.provider.Settings.Secure.getString(context.contentResolver, "android_id")
            }.getOrNull()
            gmsAndroidId = androidIdStr?.toLongOrNull(16)
                ?: (Build.ID.hashCode().toLong() and 0x7FFFFFFFFFFFFFFFL)
        }
        prefs.edit { putLong("gms_android_id", gmsAndroidId) }
    }

    val userSerial = try {
        context.getSystemService<UserManager>()?.getSerialNumberForUser(Process.myUserHandle()) ?: 0L
    } catch (_: Exception) {
        0L
    }

    var primaryDeviceId = prefs.getLong("primary_device_id", 0L)
    val isSystemUser = try {
        context.getSystemService<UserManager>()?.isSystemUser ?: true
    } catch (_: Exception) {
        true
    }
    if (primaryDeviceId == 0L && isSystemUser) {
        primaryDeviceId = gmsAndroidId
        prefs.edit { putLong("primary_device_id", primaryDeviceId) }
    }

    return DeviceID(
        iid_token = iidToken,
        primary_device_id = primaryDeviceId,
        user_serial = userSerial,
        gms_android_id = gmsAndroidId
    )
}

@SuppressLint("MissingPermission")
operator fun CountryInfo.Companion.invoke(context: Context): CountryInfo {
    val simCountries = mutableListOf<String>()
    val networkCountries = mutableListOf<String>()

    try {
        val sm = context.getSystemService<SubscriptionManager>()
        val tm = context.getSystemService<TelephonyManager>()

        sm?.activeSubscriptionInfoList?.forEach { info ->
            val targetTm = tm?.createForSubscriptionId(info.subscriptionId)
            targetTm?.networkCountryIso?.takeIf { it.isNotBlank() }?.let {
                networkCountries.add(it.lowercase(Locale.ROOT))
            }
            info.countryIso?.takeIf { it.isNotBlank() }?.let {
                simCountries.add(it.lowercase(Locale.ROOT))
            }
        }
    } catch (e: SecurityException) {
        Log.w(TAG, "No permission to access subscription country info", e)
    }

    if (simCountries.isEmpty()) {
        val tm = context.getSystemService<TelephonyManager>()
        tm?.simCountryIso?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }?.let {
            simCountries.add(it)
        }
    }
    if (networkCountries.isEmpty()) {
        val tm = context.getSystemService<TelephonyManager>()
        tm?.networkCountryIso?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }?.let {
            networkCountries.add(it)
        }
    }

    return CountryInfo(sim_countries = simCountries, network_countries = networkCountries)
}

suspend operator fun DroidGuardSignals.Companion.invoke(
    context: Context,
    iidToken: String,
    rpc: String
): DroidGuardSignals? {
    val cachedToken = ConstellationStateStore.loadDroidGuardToken(context)
    if (!cachedToken.isNullOrBlank()) {
        return DroidGuardSignals(droidguard_token = cachedToken, droidguard_result = "")
    }

    val digest = MessageDigest.getInstance("SHA-256")
        .digest(iidToken.toByteArray(StandardCharsets.UTF_8))
    val iidHash = Base64.encodeToString(
        digest.copyOf(64),
        Base64.NO_PADDING or Base64.NO_WRAP
    ).substring(0, 32)

    return try {
        val client = DroidGuard.getClient(context)
        val data = mapOf(
            "iidHash" to iidHash,
            "rpc" to rpc
        )
        val result = client.getResults("constellation_verify", data, null).await()
        DroidGuardSignals(droidguard_result = result, droidguard_token = "")
    } catch (e: Exception) {
        Log.w(TAG, "DroidGuard constellation_verify generation unavailable", e)
        null
    }
}
