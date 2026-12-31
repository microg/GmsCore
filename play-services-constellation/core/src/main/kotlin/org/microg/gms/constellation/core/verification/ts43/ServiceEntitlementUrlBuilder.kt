/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

@file:SuppressLint("HardwareIds", "MissingPermission")

package org.microg.gms.constellation.core.verification.ts43

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.microg.gms.constellation.core.proto.OdsaOperation
import org.microg.gms.constellation.core.proto.ServiceEntitlementRequest

private val SENSITIVE_QUERY_KEYS = setOf(
    "IMSI",
    "EAP_ID",
    "token",
    "temporary_token",
    "terminal_id",
    "terminal_iccid",
    "terminal_eid",
    "target_terminal_id",
    "target_terminal_iccid",
    "target_terminal_eid",
    "target_terminal_imeis",
    "target_terminal_sn",
    "old_terminal_id",
    "old_terminal_iccid",
    "companion_terminal_id",
    "companion_terminal_iccid",
    "companion_terminal_eid",
    "notif_token"
)

fun HttpUrl.toRedactedHistoryString(): String {
    if (querySize == 0) return toString()
    val sanitized = newBuilder()
    for (name in queryParameterNames) {
        if (name in SENSITIVE_QUERY_KEYS) {
            sanitized.setQueryParameter(name, "REDACTED")
        }
    }
    return sanitized.build().toString()
}

fun ServiceEntitlementRequest.formatUserAgent(packageVersion: String): String {
    val vendor = terminal_vendor.take(4)
    val model = terminal_model.take(10)
    val swVersion = terminal_software_version.take(20)
    return "PRD-TS43 term-$vendor/$model /$packageVersion OS-Android/$swVersion"
}

fun ServiceEntitlementRequest.userAgent(context: Context): String {
    val packageVersion = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")
    return formatUserAgent(packageVersion)
}

@RequiresApi(Build.VERSION_CODES.O)
fun ServiceEntitlementRequest.urlBuilderFromTelephony(
    telephonyManager: TelephonyManager,
    eapId: String,
    appIds: List<String> = emptyList()
) = ServiceEntitlementUrlBuilder(
    imsi = runCatching { telephonyManager.subscriberId }.getOrNull().orEmpty(),
    iccid = runCatching { telephonyManager.simSerialNumber }.getOrNull(),
    terminalId = runCatching { telephonyManager.imei }.getOrNull(),
    groupIdLevel1 = runCatching { telephonyManager.groupIdLevel1 }.getOrNull(),
    eapId = eapId,
    appIds = appIds,
    req = this
)

@RequiresApi(Build.VERSION_CODES.O)
fun OdsaOperation.urlBuilderFromTelephony(
    telephonyManager: TelephonyManager,
    serviceEntitlementRequest: ServiceEntitlementRequest? = null,
    appIds: List<String> = emptyList()
) = ServiceEntitlementUrlBuilder(
    imsi = runCatching { telephonyManager.subscriberId }.getOrNull().orEmpty(),
    iccid = runCatching { telephonyManager.simSerialNumber }.getOrNull(),
    terminalId = runCatching { telephonyManager.imei }.getOrNull(),
    groupIdLevel1 = runCatching { telephonyManager.groupIdLevel1 }.getOrNull(),
    eapId = "",
    appIds = appIds,
    req = serviceEntitlementRequest ?: ServiceEntitlementRequest(),
    odsa = this
)

class ServiceEntitlementUrlBuilder(
    private val imsi: String,
    private val iccid: String?,
    private val terminalId: String?,
    private val groupIdLevel1: String?,
    private val eapId: String,
    private val appIds: List<String>,
    private val req: ServiceEntitlementRequest,
    private val odsa: OdsaOperation? = null
) {
    fun buildUrl(entitlementUrl: String): HttpUrl {
        val baseUrl = entitlementUrl.toHttpUrl()
        val vendor = req.terminal_vendor.take(4)
        val model = req.terminal_model.take(10)
        val swVersion = req.terminal_software_version.take(20)

        return baseUrl.newBuilder().apply {
            when {
                req.authentication_token.isNotEmpty() -> {
                    addQueryParameter("token", req.authentication_token)
                    if (imsi.isNotEmpty()) addQueryParameter("IMSI", imsi)
                }
                req.temporary_token.isNotEmpty() -> {
                    addQueryParameter("temporary_token", req.temporary_token)
                }
                eapId.isNotEmpty() -> {
                    addQueryParameter("EAP_ID", eapId)
                }
            }

            addQueryParameter("terminal_id", terminalId ?: req.terminal_id)
            if (req.gid1.isNotEmpty()) {
                addQueryParameter("GID1", req.gid1)
            } else if ((req.entitlement_version.toBigDecimalOrNull()?.toInt() ?: 0) >= 12) {
                groupIdLevel1?.takeIf { it.isNotEmpty() }?.let { addQueryParameter("GID1", it) }
            }
            if (req.app_version.isNotEmpty()) addQueryParameter("app_version", req.app_version)
            addQueryParameter("terminal_vendor", vendor)
            addQueryParameter("terminal_model", model)
            addQueryParameter("terminal_sw_version", swVersion)
            addQueryParameter("app_name", req.app_name)
            if (req.boost_type.isNotEmpty()) addQueryParameter("boost_type", req.boost_type)

            if (appIds.isNotEmpty()) {
                appIds.forEach { addQueryParameter("app", it) }
            } else {
                addQueryParameter("app", "ap2014")
            }

            addQueryParameter("vers", req.configuration_version.toString())
            addQueryParameter("entitlement_version", req.entitlement_version)
            if (req.notification_token.isNotEmpty()) {
                addQueryParameter("notif_action", req.notification_action.toString())
                addQueryParameter("notif_token", req.notification_token)
            }

            odsa?.let { op ->
                addQueryParameter("operation", op.operation)
                if (op.operation_type != -1) {
                    addQueryParameter("operation_type", op.operation_type.toString())
                }
                if (op.operation_targets.isNotEmpty()) {
                    addQueryParameter("operation_targets", op.operation_targets.joinToString(","))
                }
                if (op.terminal_iccid.isNotEmpty()) {
                    addQueryParameter("terminal_iccid", op.terminal_iccid)
                } else if (!iccid.isNullOrEmpty()) {
                    addQueryParameter("terminal_iccid", iccid)
                }

                if (op.terminal_eid.isNotEmpty()) addQueryParameter("terminal_eid", op.terminal_eid)
                if (op.target_terminal_id.isNotEmpty()) addQueryParameter("target_terminal_id", op.target_terminal_id)
                if (op.target_terminal_iccid.isNotEmpty()) addQueryParameter("target_terminal_iccid", op.target_terminal_iccid)
                if (op.target_terminal_eid.isNotEmpty()) addQueryParameter("target_terminal_eid", op.target_terminal_eid)
                if (op.target_terminal_model.isNotEmpty()) addQueryParameter("target_terminal_model", op.target_terminal_model)
                if (op.target_terminal_serial_number.isNotEmpty()) addQueryParameter("target_terminal_sn", op.target_terminal_serial_number)
                op.target_terminal_ids.forEach { id -> addQueryParameter("target_terminal_imeis", id) }
                if (op.old_terminal_id.isNotEmpty()) addQueryParameter("old_terminal_id", op.old_terminal_id)
                if (op.old_terminal_iccid.isNotEmpty()) addQueryParameter("old_terminal_iccid", op.old_terminal_iccid)
                if (op.companion_terminal_id.isNotEmpty()) addQueryParameter("companion_terminal_id", op.companion_terminal_id)
                if (op.companion_terminal_vendor.isNotEmpty()) addQueryParameter("companion_terminal_vendor", op.companion_terminal_vendor)
                if (op.companion_terminal_model.isNotEmpty()) addQueryParameter("companion_terminal_model", op.companion_terminal_model)
                if (op.companion_terminal_software_version.isNotEmpty()) {
                    addQueryParameter("companion_terminal_sw_version", op.companion_terminal_software_version)
                }
                if (op.companion_terminal_friendly_name.isNotEmpty()) {
                    addQueryParameter("companion_terminal_friendly_name", op.companion_terminal_friendly_name)
                }
                if (op.companion_terminal_service.isNotEmpty()) {
                    addQueryParameter("companion_terminal_service", op.companion_terminal_service)
                }
                if (op.companion_terminal_iccid.isNotEmpty()) addQueryParameter("companion_terminal_iccid", op.companion_terminal_iccid)
                if (op.companion_terminal_eid.isNotEmpty()) addQueryParameter("companion_terminal_eid", op.companion_terminal_eid)
            }
        }.build()
    }
}
