/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast.discovery

/**
 * Parsed `_googlecast._tcp` mDNS TXT record (stage 1 of Cast discovery, #580).
 *
 * Pure logic: no Android, network or UI dependencies, so it can be unit
 * tested on the JVM. Fields follow the publicly documented Cast discovery
 * TXT keys: `id` (device id), `md` (model), `fn` (friendly name),
 * `ca` (capability bitmask), `st` (status), `rs` (running app status text),
 * `ic` (icon path), `ve` (TXT version).
 */
data class CastTxtRecord(
    val deviceId: String,
    val model: String?,
    val friendlyName: String?,
    val capabilities: Int,
    val status: Int,
    val statusText: String?,
    val iconPath: String?,
    val txtVersion: Int?,
) {
    /** Capability bits of the `ca` field (documented values). */
    val supportsVideoOut: Boolean get() = capabilities and CAP_VIDEO_OUT != 0
    val supportsVideoIn: Boolean get() = capabilities and CAP_VIDEO_IN != 0
    val supportsAudioOut: Boolean get() = capabilities and CAP_AUDIO_OUT != 0
    val supportsAudioIn: Boolean get() = capabilities and CAP_AUDIO_IN != 0
    val isMultizoneGroup: Boolean get() = capabilities and CAP_MULTIZONE_GROUP != 0

    /** `st` 0 = idle, 1 = app running. */
    val isIdle: Boolean get() = status == STATUS_IDLE

    /** Display name: friendly name, else model, else device id. */
    val displayName: String get() = friendlyName ?: model ?: deviceId

    companion object {
        const val SERVICE_TYPE = "_googlecast._tcp"
        const val DEFAULT_PORT = 8009

        const val CAP_VIDEO_OUT = 1
        const val CAP_VIDEO_IN = 2
        const val CAP_AUDIO_OUT = 4
        const val CAP_AUDIO_IN = 8
        const val CAP_MULTIZONE_GROUP = 32

        const val STATUS_IDLE = 0
        const val STATUS_RUNNING = 1

        /**
         * Parse raw TXT entries as delivered by mDNS (list of `key=value`
         * strings, value may be absent). Returns null when the mandatory
         * device id is missing or blank. Unknown keys are ignored, malformed
         * numeric fields fall back to 0 / null instead of failing.
         */
        fun parse(entries: List<String>): CastTxtRecord? {
            val map = HashMap<String, String>()
            for (entry in entries) {
                val eq = entry.indexOf('=')
                if (eq <= 0) continue
                map[entry.substring(0, eq)] = entry.substring(eq + 1)
            }
            return fromMap(map)
        }

        fun fromMap(map: Map<String, String>): CastTxtRecord? {
            val id = map["id"]?.takeIf { it.isNotBlank() } ?: return null
            return CastTxtRecord(
                deviceId = id,
                model = map["md"]?.takeIf { it.isNotBlank() },
                friendlyName = map["fn"]?.takeIf { it.isNotBlank() },
                capabilities = map["ca"]?.toIntOrNull() ?: 0,
                status = map["st"]?.toIntOrNull() ?: STATUS_IDLE,
                statusText = map["rs"]?.takeIf { it.isNotBlank() },
                iconPath = map["ic"]?.takeIf { it.isNotBlank() },
                txtVersion = map["ve"]?.toIntOrNull(),
            )
        }
    }
}

/** A discovered Cast device: TXT record plus the resolved endpoint. */
data class CastDiscoveredDevice(
    val txt: CastTxtRecord,
    val host: String,
    val port: Int = CastTxtRecord.DEFAULT_PORT,
) {
    val deviceId: String get() = txt.deviceId
    val displayName: String get() = txt.displayName
}
