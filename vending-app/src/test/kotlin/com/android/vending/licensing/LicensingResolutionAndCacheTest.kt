/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.vending.licensing

import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class LicensingResolutionAndCacheTest {

    @Test
    fun resolveLicenseAcrossAccounts_returnsFirstLicensedAccountImmediately() = runBlocking {
        val checked = mutableListOf<String>()
        val result = resolveLicenseAcrossAccounts(
            accounts = listOf("first@example.com", "second@example.com"),
            purchaseFreeApps = true,
            checkAccount = { acct ->
                checked += acct
                if (acct == "first@example.com") V2Response(LICENSED, "jwt-1") else ErrorResponse(NOT_LICENSED)
            },
            acquireFreeApp = { error("should not auto-purchase when already licensed") }
        )

        assertEquals(listOf("first@example.com"), checked)
        assertEquals(LICENSED, result.result)
        assertEquals("jwt-1", (result as V2Response).jwt)
    }

    @Test
    fun resolveLicenseAcrossAccounts_iteratesSubsequentAccountForAutoPurchaseOnRegionMismatch() = runBlocking {
        val acquiredOn = mutableListOf<String>()
        var jpPurchased = false
        val result = resolveLicenseAcrossAccounts(
            accounts = listOf("us@example.com", "jp@example.com"),
            purchaseFreeApps = true,
            checkAccount = { acct ->
                if (acct == "jp@example.com" && jpPurchased) {
                    V2Response(LICENSED, "jp-jwt")
                } else {
                    ErrorResponse(NOT_LICENSED)
                }
            },
            acquireFreeApp = { acct ->
                acquiredOn += acct
                if (acct == "jp@example.com") {
                    jpPurchased = true
                    true
                } else {
                    false
                }
            }
        )

        assertEquals(listOf("us@example.com", "jp@example.com"), acquiredOn)
        assertEquals(LICENSED, result.result)
        assertEquals("jp-jwt", (result as V2Response).jwt)
    }

    @Test
    fun resolveLicenseAcrossAccounts_handlesOfflineIOExceptionGracefully() = runBlocking {
        val result = resolveLicenseAcrossAccounts(
            accounts = listOf("offline@example.com"),
            purchaseFreeApps = true,
            checkAccount = { throw IOException("Unable to resolve host android.googleapis.com") },
            acquireFreeApp = { throw IOException("Offline") }
        )

        assertTrue(result is ErrorResponse)
        assertEquals(ERROR_CONTACTING_SERVER, result.result)
    }

    @Test
    fun licenseResponseCache_storesAndServesV1AndV2ResponsesWithinTtl() {
        var now = 1_700_000_000_000L
        val prefs = InMemorySharedPreferences()
        val cache = LicenseResponseCache(prefs, ttlMs = 10_000L, clock = { now })

        cache.recordIfLicensed("com.example.game", 42, V1Response(LICENSED, "0|123|com.example.game|42", "sig-base64"))
        cache.recordIfLicensed("com.bushiroad.sirius", 104, V2Response(LICENSED, "eyJhbGciOiJSUzI1NiJ9.payload.sig"))

        val cachedV1 = cache.getCachedFallback("com.example.game", 42, V1Parameters(999L)) as V1Response
        assertEquals(LICENSED, cachedV1.result)
        assertEquals("0|123|com.example.game|42", cachedV1.signedData)
        assertEquals("sig-base64", cachedV1.signature)

        val cachedV2 = cache.getCachedFallback("com.bushiroad.sirius", 104, V2Parameters) as V2Response
        assertEquals(LICENSED, cachedV2.result)
        assertEquals("eyJhbGciOiJSUzI1NiJ9.payload.sig", cachedV2.jwt)

        // Different versionCode does not match stale cache
        assertNull(cache.getCachedFallback("com.example.game", 43, V1Parameters(999L)))

        // Expired entries return null
        now += 15_000L
        assertNull(cache.getCachedFallback("com.example.game", 42, V1Parameters(999L)))
        assertNull(cache.getCachedFallback("com.bushiroad.sirius", 104, V2Parameters))
    }

    @Test
    fun licenseResponseCache_ignoresNegativeResponses() {
        val prefs = InMemorySharedPreferences()
        val cache = LicenseResponseCache(prefs)

        cache.recordIfLicensed("com.unlicensed.app", 1, ErrorResponse(NOT_LICENSED))
        cache.recordIfLicensed("com.unlicensed.app", 1, V1Response(NOT_LICENSED, "data", "sig"))
        cache.recordIfLicensed("com.unlicensed.app", 1, V2Response(NOT_LICENSED, null))

        assertNull(cache.getCachedFallback("com.unlicensed.app", 1, V1Parameters(1L)))
        assertNull(cache.getCachedFallback("com.unlicensed.app", 1, V2Parameters))
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = ConcurrentHashMap<String, Any>()

        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = key != null && data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val updates = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { updates[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply { updates[key] = values?.toSet() }
            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { updates[key] = value }
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { updates[key] = value }
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { updates[key] = value }
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { updates[key] = value }
            override fun remove(key: String): SharedPreferences.Editor = apply { updates[key] = null }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                for ((k, v) in updates) {
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }
}
