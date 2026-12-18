/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.UserManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import okio.ByteString.Companion.toByteString
import org.microg.gms.common.Constants
import org.microg.gms.constellation.core.proto.ClientInfo
import org.microg.gms.constellation.core.proto.CountryInfo
import org.microg.gms.constellation.core.proto.DeviceID
import org.microg.gms.constellation.core.proto.DeviceType
import org.microg.gms.constellation.core.proto.DroidGuardSignals
import org.microg.gms.constellation.core.proto.NetworkSignal
import org.microg.gms.constellation.core.proto.SIMAssociation
import org.microg.gms.constellation.core.proto.SIMSlotInfo
import org.microg.gms.constellation.core.proto.SimNetworkInfo
import org.microg.gms.constellation.core.proto.SimOperatorInfo
import org.microg.gms.constellation.core.proto.TelephonyInfo
import org.microg.gms.constellation.core.proto.TelephonyPhoneNumberType
import org.microg.gms.constellation.core.proto.UserProfileType
import org.microg.gms.profile.ProfileManager
import java.security.MessageDigest
import java.util.Locale

private const val TAG = "ConstellationSignals"

data class SimDescriptor(
    val slotIndex: Int,
    val subscriptionId: Int,
    val imsi: String?,
    val iccid: String?,
    val carrierId: Int,
    val simOperator: String?,
    val simOperatorName: String?,
    val simCountryIso: String?,
    val networkOperator: String?,
    val networkOperatorName: String?,
    val networkCountryIso: String?,
    val groupIdLevel1: String?,
    val readablePhoneNumber: String?,
    val isEmbedded: Boolean,
    val isRoaming: Boolean,
    val simState: Int,
    val phoneType: Int
)

class DeviceSignalCollector(private val context: Context) {

    fun hasReadPhoneState(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    fun hasReadPhoneNumbers(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_NUMBERS) == PackageManager.PERMISSION_GRANTED) {
                return true
            }
        }
        return hasReadPhoneState()
    }

    fun hasSendSms(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    fun hasReceiveSms(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission", "HardwareIds")
    fun collectActiveSims(): List<SimDescriptor> {
        val baseTm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return emptyList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && hasReadPhoneState()) {
            val subManager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            val activeSubs: List<SubscriptionInfo> = try {
                subManager?.activeSubscriptionInfoList.orEmpty()
            } catch (e: SecurityException) {
                Log.w(TAG, "Unable to read active subscriptions", e)
                emptyList()
            }
            if (activeSubs.isNotEmpty()) {
                return activeSubs.map { sub -> buildDescriptorForSubscription(baseTm, subManager, sub) }
            }
        }

        // Single-SIM / API 19-21 fallback
        val fallback = buildFallbackDescriptor(baseTm)
        return if (fallback != null) listOf(fallback) else emptyList()
    }

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP_MR1)
    @SuppressLint("MissingPermission", "HardwareIds")
    private fun buildDescriptorForSubscription(
        baseTm: TelephonyManager,
        subManager: SubscriptionManager?,
        sub: SubscriptionInfo
    ): SimDescriptor {
        val subId = sub.subscriptionId
        val tm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            baseTm.createForSubscriptionId(subId)
        } else {
            baseTm
        }

        val imsi = runCatching { tm.subscriberId }.getOrNull()?.takeIf { it.isNotBlank() }
        val iccid = runCatching { sub.iccId }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: runCatching { tm.simSerialNumber }.getOrNull()?.takeIf { it.isNotBlank() }
        val carrierId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { tm.simCarrierId }.getOrDefault(-1)
        } else {
            -1
        }
        val simOperator = runCatching { tm.simOperator }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: formatMccMnc(sub)
        val simOperatorName = runCatching { tm.simOperatorName }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: sub.carrierName?.toString()
        val simCountryIso = runCatching { tm.simCountryIso }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: sub.countryIso
        val networkOperator = runCatching { tm.networkOperator }.getOrNull()?.takeIf { it.isNotBlank() }
        val networkOperatorName = runCatching { tm.networkOperatorName }.getOrNull()?.takeIf { it.isNotBlank() }
        val networkCountryIso = runCatching { tm.networkCountryIso }.getOrNull()?.takeIf { it.isNotBlank() }
        val gid1 = runCatching { tm.groupIdLevel1 }.getOrNull()?.takeIf { it.isNotBlank() }
        val number = readPhoneNumberForSubscription(tm, subManager, sub)
        val isEmbedded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { sub.isEmbedded }.getOrDefault(false)
        } else {
            false
        }

        return SimDescriptor(
            slotIndex = sub.simSlotIndex,
            subscriptionId = subId,
            imsi = imsi,
            iccid = iccid,
            carrierId = carrierId,
            simOperator = simOperator,
            simOperatorName = simOperatorName,
            simCountryIso = simCountryIso?.lowercase(Locale.US),
            networkOperator = networkOperator,
            networkOperatorName = networkOperatorName,
            networkCountryIso = networkCountryIso?.lowercase(Locale.US),
            groupIdLevel1 = gid1,
            readablePhoneNumber = number,
            isEmbedded = isEmbedded,
            isRoaming = runCatching { tm.isNetworkRoaming }.getOrDefault(false),
            simState = runCatching { tm.simState }.getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN),
            phoneType = runCatching { tm.phoneType }.getOrDefault(TelephonyManager.PHONE_TYPE_NONE)
        )
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    private fun buildFallbackDescriptor(tm: TelephonyManager): SimDescriptor? {
        val state = runCatching { tm.simState }.getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)
        if (state == TelephonyManager.SIM_STATE_ABSENT) return null
        val imsi = if (hasReadPhoneState()) runCatching { tm.subscriberId }.getOrNull()?.takeIf { it.isNotBlank() } else null
        val iccid = if (hasReadPhoneState()) runCatching { tm.simSerialNumber }.getOrNull()?.takeIf { it.isNotBlank() } else null
        val carrierId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { tm.simCarrierId }.getOrDefault(-1)
        } else {
            -1
        }
        val number = if (hasReadPhoneNumbers()) {
            runCatching { tm.line1Number }.getOrNull()?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        return SimDescriptor(
            slotIndex = 0,
            subscriptionId = -1,
            imsi = imsi,
            iccid = iccid,
            carrierId = carrierId,
            simOperator = runCatching { tm.simOperator }.getOrNull()?.takeIf { it.isNotBlank() },
            simOperatorName = runCatching { tm.simOperatorName }.getOrNull()?.takeIf { it.isNotBlank() },
            simCountryIso = runCatching { tm.simCountryIso }.getOrNull()?.lowercase(Locale.US),
            networkOperator = runCatching { tm.networkOperator }.getOrNull()?.takeIf { it.isNotBlank() },
            networkOperatorName = runCatching { tm.networkOperatorName }.getOrNull()?.takeIf { it.isNotBlank() },
            networkCountryIso = runCatching { tm.networkCountryIso }.getOrNull()?.lowercase(Locale.US),
            groupIdLevel1 = runCatching { tm.groupIdLevel1 }.getOrNull()?.takeIf { it.isNotBlank() },
            readablePhoneNumber = number,
            isEmbedded = false,
            isRoaming = runCatching { tm.isNetworkRoaming }.getOrDefault(false),
            simState = state,
            phoneType = runCatching { tm.phoneType }.getOrDefault(TelephonyManager.PHONE_TYPE_NONE)
        )
    }

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP_MR1)
    @SuppressLint("MissingPermission", "HardwareIds")
    private fun readPhoneNumberForSubscription(
        tm: TelephonyManager,
        subManager: SubscriptionManager?,
        sub: SubscriptionInfo
    ): String? {
        if (!hasReadPhoneNumbers()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && subManager != null) {
            val number = runCatching { subManager.getPhoneNumber(sub.subscriptionId) }.getOrNull()
            if (!number.isNullOrBlank()) return number
        }
        val line1 = runCatching { tm.line1Number }.getOrNull()
        if (!line1.isNullOrBlank()) return line1
        @Suppress("DEPRECATION")
        return runCatching { sub.number }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP_MR1)
    @Suppress("DEPRECATION")
    private fun formatMccMnc(sub: SubscriptionInfo): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val mcc = sub.mccString
            val mnc = sub.mncString
            if (!mcc.isNullOrBlank() && !mnc.isNullOrBlank()) "$mcc$mnc" else null
        } else {
            val mcc = sub.mcc
            val mnc = sub.mnc
            if (mcc > 0 && mnc >= 0) {
                String.format(Locale.US, "%03d%02d", mcc, mnc)
            } else {
                null
            }
        }
    }

    fun buildSimAssociation(sim: SimDescriptor, phoneNumberHint: String? = null): SIMAssociation {
        val imsis = listOfNotNull(sim.imsi)
        val numbers = mutableListOf<SIMAssociation.TelephonyPhoneNumber>()
        val candidate = sim.readablePhoneNumber ?: phoneNumberHint
        if (!candidate.isNullOrBlank()) {
            numbers.add(
                SIMAssociation.TelephonyPhoneNumber(
                    phone_number = candidate,
                    phone_number_type = TelephonyPhoneNumberType.PHONE_NUMBER_SOURCE_UICC
                )
            )
        }
        return SIMAssociation(
            sim_info = SIMAssociation.SIMInfo(
                imsi = imsis,
                sim_readable_number = candidate.orEmpty(),
                telephony_phone_number = numbers,
                iccid = sim.iccid.orEmpty()
            ),
            sim_slot = SIMSlotInfo(
                slot_index = sim.slotIndex,
                subscription_id = sim.subscriptionId
            )
        )
    }

    fun buildTelephonyInfo(sim: SimDescriptor, activeSubCount: Int): TelephonyInfo {
        val phoneType = when (sim.phoneType) {
            TelephonyManager.PHONE_TYPE_GSM -> TelephonyInfo.PhoneType.PHONE_TYPE_GSM
            TelephonyManager.PHONE_TYPE_CDMA -> TelephonyInfo.PhoneType.PHONE_TYPE_CDMA
            TelephonyManager.PHONE_TYPE_SIP -> TelephonyInfo.PhoneType.PHONE_TYPE_SIP
            else -> TelephonyInfo.PhoneType.PHONE_TYPE_UNKNOWN
        }
        val simState = when (sim.simState) {
            TelephonyManager.SIM_STATE_READY -> TelephonyInfo.SimState.SIM_STATE_READY
            TelephonyManager.SIM_STATE_UNKNOWN -> TelephonyInfo.SimState.SIM_STATE_UNKNOWN
            else -> TelephonyInfo.SimState.SIM_STATE_NOT_READY
        }
        val smsCapability = when {
            hasSendSms() -> TelephonyInfo.SmsCapability.SMS_CAPABLE
            else -> TelephonyInfo.SmsCapability.SMS_RESTRICTED
        }
        val roaming = if (sim.isRoaming) {
            TelephonyInfo.RoamingState.ROAMING_ROAMING
        } else {
            TelephonyInfo.RoamingState.ROAMING_HOME
        }
        val carrierIdCap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            TelephonyInfo.ToggleState.TOGGLE_ENABLED
        } else {
            TelephonyInfo.ToggleState.TOGGLE_DISABLED
        }
        return TelephonyInfo(
            phone_type = phoneType,
            group_id_level1 = sim.groupIdLevel1.orEmpty(),
            sim_info = SimNetworkInfo(
                country_iso = sim.simCountryIso.orEmpty(),
                operator_ = sim.simOperator.orEmpty(),
                operator_name = sim.simOperatorName.orEmpty()
            ),
            network_info = SimNetworkInfo(
                country_iso = sim.networkCountryIso.orEmpty(),
                operator_ = sim.networkOperator.orEmpty(),
                operator_name = sim.networkOperatorName.orEmpty()
            ),
            network_roaming = roaming,
            connectivity_state = if (sim.isRoaming) {
                TelephonyInfo.ConnectivityState.CONNECTIVITY_ROAMING
            } else {
                TelephonyInfo.ConnectivityState.CONNECTIVITY_HOME
            },
            sms_capability = smsCapability,
            active_sub_count = activeSubCount,
            active_sub_count_max = maxOf(activeSubCount, 1),
            sim_state = simState,
            service_state = if (sim.simState == TelephonyManager.SIM_STATE_READY) {
                TelephonyInfo.ServiceState.SERVICE_STATE_IN_SERVICE
            } else {
                TelephonyInfo.ServiceState.SERVICE_STATE_OUT_OF_SERVICE
            },
            is_embedded = sim.isEmbedded,
            carrier_id_capability = carrierIdCap,
            sim_carrier_id = sim.carrierId.toLong()
        )
    }

    fun buildClientInfo(
        deviceId: DeviceID,
        publicKeyBytes: ByteArray?,
        droidGuardSignals: DroidGuardSignals?,
        sims: List<SimDescriptor>
    ): ClientInfo {
        ProfileManager.ensureInitialized(context)
        val simCountries = sims.mapNotNull { it.simCountryIso?.takeIf(String::isNotBlank) }.distinct()
        val networkCountries = sims.mapNotNull { it.networkCountryIso?.takeIf(String::isNotBlank) }.distinct()
        val partialSims = sims.mapNotNull { sim ->
            val op = sim.simOperator
            val hash = sim.imsi?.let { sha256Hex(it) }.orEmpty()
            if (op.isNullOrBlank() && hash.isEmpty()) null
            else SimOperatorInfo(imsi_hash = hash, sim_operator = op.orEmpty())
        }
        val localeTag = currentLocaleTag()
        val gmsVersionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
        return ClientInfo(
            device_id = deviceId,
            client_public_key = publicKeyBytes?.toByteString() ?: okio.ByteString.EMPTY,
            locale = localeTag,
            gmscore_version_number = Constants.GMS_VERSION_CODE,
            gmscore_version = gmsVersionName,
            android_sdk_version = Build.VERSION.SDK_INT,
            droidguard_signals = droidGuardSignals,
            user_profile_type = detectUserProfileType(),
            country_info = if (simCountries.isNotEmpty() || networkCountries.isNotEmpty()) {
                CountryInfo(sim_countries = simCountries, network_countries = networkCountries)
            } else {
                null
            },
            connectivity_infos = collectNetworkSignals(),
            model = org.microg.gms.profile.Build.MODEL.orEmpty(),
            manufacturer = org.microg.gms.profile.Build.MANUFACTURER.orEmpty(),
            partial_sim_infos = partialSims,
            device_type = detectDeviceType(),
            device_fingerprint = org.microg.gms.profile.Build.FINGERPRINT.orEmpty()
        )
    }

    @SuppressLint("MissingPermission")
    private fun collectNetworkSignals(): List<NetworkSignal> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return emptyList()
        val signals = mutableListOf<NetworkSignal>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val active = runCatching { cm.activeNetwork }.getOrNull()
            val caps = active?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
            if (caps != null) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    signals.add(
                        NetworkSignal(
                            type = NetworkSignal.Type.TYPE_WIFI,
                            state = NetworkSignal.State.STATE_CONNECTED,
                            availability = NetworkSignal.Availability.AVAILABLE
                        )
                    )
                }
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    signals.add(
                        NetworkSignal(
                            type = NetworkSignal.Type.TYPE_MOBILE,
                            state = NetworkSignal.State.STATE_CONNECTED,
                            availability = NetworkSignal.Availability.AVAILABLE
                        )
                    )
                }
            }
        } else {
            @Suppress("DEPRECATION")
            val info = runCatching { cm.activeNetworkInfo }.getOrNull()
            @Suppress("DEPRECATION")
            if (info != null && info.isConnected) {
                val type = when (info.type) {
                    ConnectivityManager.TYPE_WIFI -> NetworkSignal.Type.TYPE_WIFI
                    ConnectivityManager.TYPE_MOBILE -> NetworkSignal.Type.TYPE_MOBILE
                    else -> NetworkSignal.Type.TYPE_UNKNOWN
                }
                signals.add(
                    NetworkSignal(
                        type = type,
                        state = NetworkSignal.State.STATE_CONNECTED,
                        availability = NetworkSignal.Availability.AVAILABLE
                    )
                )
            }
        }
        return signals
    }

    private fun detectUserProfileType(): UserProfileType {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
            if (um != null && runCatching { um.isManagedProfile }.getOrDefault(false)) {
                return UserProfileType.MANAGED_PROFILE
            }
        }
        return UserProfileType.REGULAR_USER
    }

    private fun detectDeviceType(): DeviceType {
        val pm = context.packageManager
        return when {
            pm.hasSystemFeature("android.hardware.type.watch") -> DeviceType.DEVICE_TYPE_WEARABLE
            pm.hasSystemFeature("android.hardware.type.automotive") -> DeviceType.DEVICE_TYPE_AUTOMOTIVE
            pm.hasSystemFeature("android.software.leanback") -> DeviceType.DEVICE_TYPE_TV
            else -> DeviceType.DEVICE_TYPE_PHONE
        }
    }

    private fun currentLocaleTag(): String {
        val locale = Locale.getDefault()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            locale.toLanguageTag()
        } else {
            val country = locale.country
            if (country.isNullOrEmpty()) locale.language else "${locale.language}-$country"
        }
    }

    companion object {
        fun sha256Hex(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
            }
            return sb.toString()
        }
    }
}
