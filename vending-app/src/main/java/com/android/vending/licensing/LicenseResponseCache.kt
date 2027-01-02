/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.vending.licensing

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit

private const val TAG = "LicenseResponseCache"
private const val CACHE_PREFS_NAME = "licensing_response_cache"
internal const val DEFAULT_LICENSE_CACHE_TTL_MS = 30L * 24L * 60L * 60L * 1000L // 30 days

internal class LicenseResponseCache(
    private val prefs: SharedPreferences,
    private val ttlMs: Long = DEFAULT_LICENSE_CACHE_TTL_MS,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    constructor(context: Context) : this(
        context.getSharedPreferences(CACHE_PREFS_NAME, Context.MODE_PRIVATE)
    )

    fun putV1(packageName: String, versionCode: Int, response: V1Response) {
        if (response.result != LICENSED && response.result != LICENSED_OLD_KEY) return
        val prefix = keyPrefix("v1", packageName, versionCode)
        prefs.edit {
            putInt("$prefix:result", response.result)
            putString("$prefix:signedData", response.signedData)
            putString("$prefix:signature", response.signature)
            putLong("$prefix:timestamp", clock())
        }
    }

    fun getV1(packageName: String, versionCode: Int): V1Response? {
        val prefix = keyPrefix("v1", packageName, versionCode)
        val ts = prefs.getLong("$prefix:timestamp", 0L)
        if (ts <= 0L || clock() - ts > ttlMs) return null
        val signedData = prefs.getString("$prefix:signedData", null) ?: return null
        val signature = prefs.getString("$prefix:signature", null) ?: return null
        val result = prefs.getInt("$prefix:result", LICENSED)
        return V1Response(result, signedData, signature)
    }

    fun putV2(packageName: String, versionCode: Int, response: V2Response) {
        if (response.result != LICENSED || response.jwt.isNullOrEmpty()) return
        val prefix = keyPrefix("v2", packageName, versionCode)
        prefs.edit {
            putString("$prefix:jwt", response.jwt)
            putLong("$prefix:timestamp", clock())
        }
    }

    fun getV2(packageName: String, versionCode: Int): V2Response? {
        val prefix = keyPrefix("v2", packageName, versionCode)
        val ts = prefs.getLong("$prefix:timestamp", 0L)
        if (ts <= 0L || clock() - ts > ttlMs) return null
        val jwt = prefs.getString("$prefix:jwt", null)?.takeIf { it.isNotEmpty() } ?: return null
        return V2Response(LICENSED, jwt)
    }

    fun getCachedFallback(packageName: String, versionCode: Int, request: LicenseRequestParameters): LicenseResponse? {
        val cached = when (request) {
            is V1Parameters -> getV1(packageName, versionCode)
            is V2Parameters -> getV2(packageName, versionCode)
        }
        if (cached != null) {
            Log.i(TAG, "Serving cached license response for $packageName:$versionCode while server is unreachable")
        }
        return cached
    }

    fun recordIfLicensed(packageName: String, versionCode: Int, response: LicenseResponse) {
        when (response) {
            is V1Response -> putV1(packageName, versionCode, response)
            is V2Response -> putV2(packageName, versionCode, response)
            is ErrorResponse -> Unit
        }
    }

    private fun keyPrefix(protocol: String, packageName: String, versionCode: Int): String =
        "$protocol:$packageName:$versionCode"
}
