/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

@file:RequiresApi(Build.VERSION_CODES.LOLLIPOP_MR1)
@file:SuppressLint("HardwareIds")
@file:Suppress("DEPRECATION")

package org.microg.gms.constellation.core.proto.builder

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.UserManager
import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Base64
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import org.microg.gms.constellation.core.proto.NetworkSignal
import org.microg.gms.constellation.core.proto.SimNetworkInfo
import org.microg.gms.constellation.core.proto.SimOperatorInfo
import org.microg.gms.constellation.core.proto.TelephonyInfo
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

private const val TAG = "TelephonyInfoBuilder"

@SuppressLint("MissingPermission")
operator fun TelephonyInfo.Companion.invoke(context: Context, subscriptionId: Int): TelephonyInfo {
    val tm = context.getSystemService<TelephonyManager>()
    val subscriptionManager = context.getSystemService<SubscriptionManager>()
    val targetTm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && subscriptionId >= 0) {
        tm?.createForSubscriptionId(subscriptionId)
    } else {
        tm
    }

    val simState = when (targetTm?.simState) {
        TelephonyManager.SIM_STATE_READY -> TelephonyInfo.SimState.SIM_STATE_READY
        else -> TelephonyInfo.SimState.SIM_STATE_NOT_READY
    }

    val phoneType = when (targetTm?.phoneType) {
        TelephonyManager.PHONE_TYPE_GSM -> TelephonyInfo.PhoneType.PHONE_TYPE_GSM
        TelephonyManager.PHONE_TYPE_CDMA -> TelephonyInfo.PhoneType.PHONE_TYPE_CDMA
        TelephonyManager.PHONE_TYPE_SIP -> TelephonyInfo.PhoneType.PHONE_TYPE_SIP
        else -> TelephonyInfo.PhoneType.PHONE_TYPE_UNKNOWN
    }

    val networkRoaming = if (targetTm?.isNetworkRoaming == true) {
        TelephonyInfo.RoamingState.ROAMING_ROAMING
    } else {
        TelephonyInfo.RoamingState.ROAMING_HOME
    }

    val cm = context.getSystemService<ConnectivityManager>()
    val activeNetwork = runCatching { cm?.activeNetworkInfo }.getOrNull()
    val connectivityState = when {
        activeNetwork == null -> TelephonyInfo.ConnectivityState.CONNECTIVITY_UNKNOWN
        activeNetwork.isRoaming -> TelephonyInfo.ConnectivityState.CONNECTIVITY_ROAMING
        else -> TelephonyInfo.ConnectivityState.CONNECTIVITY_HOME
    }

    val simInfo = SimNetworkInfo(
        country_iso = targetTm?.simCountryIso?.lowercase(Locale.ROOT) ?: "",
        operator_ = targetTm?.simOperator ?: "",
        operator_name = targetTm?.simOperatorName ?: ""
    )

    val networkInfo = SimNetworkInfo(
        country_iso = targetTm?.networkCountryIso?.lowercase(Locale.ROOT) ?: "",
        operator_ = targetTm?.networkOperator ?: "",
        operator_name = targetTm?.networkOperatorName ?: ""
    )

    val (activeSubCount, activeSubCountMax) = getActiveSubCounts(subscriptionManager)
    val groupIdLevel1 = runCatching { targetTm?.groupIdLevel1 }.getOrNull().orEmpty()

    return TelephonyInfo(
        phone_type = phoneType,
        group_id_level1 = groupIdLevel1,
        sim_info = simInfo,
        network_info = networkInfo,
        network_roaming = networkRoaming,
        connectivity_state = connectivityState,
        sms_capability = getSmsCapability(context, targetTm),
        active_sub_count = activeSubCount,
        active_sub_count_max = activeSubCountMax,
        sim_state = simState,
        service_state = getServiceState(targetTm),
        sim_carrier_id = getSimCarrierId(targetTm),
        is_embedded = false
    )
}

private fun getSmsCapability(
    context: Context,
    telephonyManager: TelephonyManager?
): TelephonyInfo.SmsCapability {
    val hasReadSms = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
        PackageManager.PERMISSION_GRANTED
    val hasSendSms = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
        PackageManager.PERMISSION_GRANTED
    if (!hasReadSms || !hasSendSms) {
        return TelephonyInfo.SmsCapability.SMS_DEFAULT_CAPABILITY
    }

    val isSmsRestricted = runCatching {
        context.getSystemService<UserManager>()
            ?.userRestrictions
            ?.getBoolean(UserManager.DISALLOW_SMS) == true
    }.getOrDefault(false)
    if (isSmsRestricted) {
        return TelephonyInfo.SmsCapability.SMS_RESTRICTED
    }

    return if (telephonyManager?.isSmsCapable == true) {
        TelephonyInfo.SmsCapability.SMS_CAPABLE
    } else {
        TelephonyInfo.SmsCapability.SMS_NOT_CAPABLE
    }
}

@SuppressLint("MissingPermission")
private fun getActiveSubCounts(subscriptionManager: SubscriptionManager?): Pair<Int, Int> {
    if (subscriptionManager == null) return 0 to 0
    return try {
        subscriptionManager.activeSubscriptionInfoCount to
            subscriptionManager.activeSubscriptionInfoCountMax
    } catch (e: SecurityException) {
        Log.w(TAG, "Unable to read active subscription counts", e)
        0 to 0
    }
}

@SuppressLint("MissingPermission")
private fun getServiceState(telephonyManager: TelephonyManager?): TelephonyInfo.ServiceState {
    val state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        try {
            telephonyManager?.serviceState?.state
        } catch (_: SecurityException) {
            null
        }
    } else {
        null
    }

    return when (state) {
        ServiceState.STATE_IN_SERVICE -> TelephonyInfo.ServiceState.SERVICE_STATE_IN_SERVICE
        ServiceState.STATE_OUT_OF_SERVICE -> TelephonyInfo.ServiceState.SERVICE_STATE_OUT_OF_SERVICE
        ServiceState.STATE_EMERGENCY_ONLY -> TelephonyInfo.ServiceState.SERVICE_STATE_EMERGENCY_ONLY
        ServiceState.STATE_POWER_OFF -> TelephonyInfo.ServiceState.SERVICE_STATE_POWER_OFF
        else -> TelephonyInfo.ServiceState.SERVICE_STATE_UNKNOWN
    }
}

private fun getSimCarrierId(telephonyManager: TelephonyManager?): Long {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        telephonyManager?.simCarrierId?.toLong() ?: -1L
    } else {
        -1L
    }
}

fun NetworkSignal.Companion.getList(context: Context): List<NetworkSignal> {
    val signals = mutableListOf<NetworkSignal>()
    try {
        val cm = context.getSystemService<ConnectivityManager>()
        cm?.activeNetworkInfo?.let { networkInfo ->
            val type = when (networkInfo.type) {
                ConnectivityManager.TYPE_WIFI -> NetworkSignal.Type.TYPE_WIFI
                ConnectivityManager.TYPE_MOBILE -> NetworkSignal.Type.TYPE_MOBILE
                else -> NetworkSignal.Type.TYPE_UNKNOWN
            }
            val state = when {
                networkInfo.isConnected -> NetworkSignal.State.STATE_CONNECTED
                networkInfo.isConnectedOrConnecting -> NetworkSignal.State.STATE_CONNECTING
                else -> NetworkSignal.State.STATE_DISCONNECTED
            }
            val availability = if (networkInfo.isAvailable) {
                NetworkSignal.Availability.AVAILABLE
            } else {
                NetworkSignal.Availability.NOT_AVAILABLE
            }
            signals.add(NetworkSignal(type = type, availability = availability, state = state))
        }
    } catch (e: Exception) {
        Log.w(TAG, "Unable to retrieve network state", e)
    }
    return signals
}

@SuppressLint("MissingPermission")
fun SimOperatorInfo.Companion.getList(context: Context): List<SimOperatorInfo> {
    val infos = mutableListOf<SimOperatorInfo>()
    try {
        val sm = context.getSystemService<SubscriptionManager>()
        val tm = context.getSystemService<TelephonyManager>()

        sm?.activeSubscriptionInfoList?.forEach { info ->
            val targetTm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                tm?.createForSubscriptionId(info.subscriptionId)
            } else {
                tm
            }
            targetTm?.subscriberId?.takeIf { it.isNotEmpty() }?.let { imsi ->
                val hash = Base64.encodeToString(
                    MessageDigest.getInstance("SHA-256")
                        .digest(imsi.toByteArray(StandardCharsets.UTF_8)),
                    Base64.NO_WRAP
                )
                infos.add(
                    SimOperatorInfo(
                        sim_operator = targetTm.simOperator ?: "",
                        imsi_hash = hash
                    )
                )
            }
        }
    } catch (e: SecurityException) {
        Log.w(TAG, "No permission to read SIM operator info", e)
    } catch (e: Exception) {
        Log.w(TAG, "Error building SIM operator hashes", e)
    }
    return infos
}
