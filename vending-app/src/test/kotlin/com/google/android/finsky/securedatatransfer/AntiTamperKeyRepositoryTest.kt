/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.securedatatransfer

import android.content.SharedPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.security.Key
import java.security.KeyStoreException
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class AntiTamperKeyRepositoryTest {
    private val vmKey = random(32)
    private val protectionKey = random(32)
    private val keyStore = FakeKeyStore()
    private val fetches = Collections.synchronizedList(mutableListOf<ByteArray?>())
    private var answer: suspend (ByteArray?) -> AntiTamperEncryptionKeyData = { wrappingKey -> success(wrapped = wrappingKey != null) }
    private lateinit var prefs: InMemorySharedPreferences
    private lateinit var repository: AntiTamperKeyRepository

    @Before
    fun setUp() {
        prefs = InMemorySharedPreferences()
        repository = AntiTamperKeyRepository(AntiTamperKeyCache(prefs, keyStore), keyStore) { packageName, versionCode, wrappingKey ->
            assertEquals(PACKAGE, packageName)
            assertTrue(versionCode > 0)
            fetches += wrappingKey
            answer(wrappingKey)
        }
    }

    @Test
    fun wrappedProtectionKeyIsKeptInTheKeyStoreAndOnlyThePayloadInPreferences() = runBlocking {
        val first = repository.rawKey(PACKAGE, VERSION)!!
        assertArrayEquals(vmKey, first.bytes)
        assertTrue(first.wrapped)
        assertEquals(1, fetches.size)
        assertArrayEquals(keyStore.spki, fetches.single())
        assertTrue(keyStore.wrappedImports.contains(ALIAS))
        assertTrue(keyStore.keys.containsKey(ALIAS))

        val stored = prefs.getString("$PACKAGE:$VERSION", null)!!
        assertTrue(stored.startsWith("wrapped:"))
        assertFalse(stored.contains(Base64.getEncoder().encodeToString(vmKey)))
        assertFalse(stored.contains(Base64.getEncoder().encodeToString(protectionKey)))

        val cached = repository.rawKey(PACKAGE, VERSION)!!
        assertArrayEquals(vmKey, cached.bytes)
        assertTrue(cached.wrapped)
        assertEquals(1, fetches.size)
    }

    @Test
    fun unusableWrappedKeyAsksOnceMoreWithoutAWrappingKey() = runBlocking {
        keyStore.failWrappedImport = true
        val first = repository.rawKey(PACKAGE, VERSION)!!
        assertArrayEquals(vmKey, first.bytes)
        assertFalse(first.wrapped)
        assertEquals(2, fetches.size)
        assertArrayEquals(keyStore.spki, fetches[0])
        assertNull(fetches[1])
        assertTrue(prefs.getString("$PACKAGE:$VERSION", null)!!.startsWith("unwrapped:"))
        assertTrue(keyStore.unwrappedImports.contains(ALIAS))

        val cached = repository.rawKey(PACKAGE, VERSION)!!
        assertArrayEquals(vmKey, cached.bytes)
        assertFalse(cached.wrapped)
        assertEquals(2, fetches.size)
    }

    @Test
    fun wrappedPayloadThatDoesNotDecryptAlsoFallsBack() = runBlocking {
        answer = { wrappingKey -> if (wrappingKey != null) success(wrapped = true, payloadKey = random(32)) else success(wrapped = false) }
        val result = repository.rawKey(PACKAGE, VERSION)!!
        assertArrayEquals(vmKey, result.bytes)
        assertFalse(result.wrapped)
        assertEquals(listOf(true, false), fetches.map { it != null })
    }

    @Test
    fun withoutHardwareKeystoreAsksUnwrappedOnly() = runBlocking {
        keyStore.spki = null
        val result = repository.rawKey(PACKAGE, VERSION)!!
        assertArrayEquals(vmKey, result.bytes)
        assertFalse(result.wrapped)
        assertEquals(1, fetches.size)
        assertNull(fetches.single())
    }

    @Test
    fun wrappingKeyFailureAsksUnwrappedOnly() = runBlocking {
        keyStore.failWrappingKey = true
        val result = repository.rawKey(PACKAGE, VERSION)!!
        assertArrayEquals(vmKey, result.bytes)
        assertFalse(result.wrapped)
        assertEquals(1, fetches.size)
        assertNull(fetches.single())
    }

    @Test
    fun refusalsAreNotCached() = runBlocking {
        for (status in listOf(
            SecureDataTransferClient.STATUS_NOT_TRUSTED,
            SecureDataTransferClient.STATUS_ENCRYPTION_KEY_NOT_REQUIRED,
            SecureDataTransferClient.STATUS_NOT_LICENSED,
        )) {
            fetches.clear()
            answer = { AntiTamperEncryptionKeyData.Builder().status(status).build() }
            assertNull(repository.rawKey(PACKAGE, VERSION))
            assertEquals(1, fetches.size)
            assertTrue(prefs.all.isEmpty())
        }
        answer = { wrappingKey -> success(wrapped = wrappingKey != null) }
        assertArrayEquals(vmKey, repository.rawKey(PACKAGE, VERSION)!!.bytes)
    }

    @Test
    fun evictedProtectionKeyIsFetchedAgain() = runBlocking {
        repository.rawKey(PACKAGE, VERSION)
        keyStore.keys.remove(ALIAS)
        assertArrayEquals(vmKey, repository.rawKey(PACKAGE, VERSION)!!.bytes)
        assertEquals(2, fetches.size)
    }

    @Test
    fun corruptedEntryIsDroppedAndFetchedAgain() = runBlocking {
        repository.rawKey(PACKAGE, VERSION)
        prefs.edit().putString("$PACKAGE:$VERSION", "wrapped:" + Base64.getEncoder().encodeToString(random(44))).commit()
        assertArrayEquals(vmKey, repository.rawKey(PACKAGE, VERSION)!!.bytes)
        assertEquals(2, fetches.size)
    }

    @Test
    fun keyStoreThatCannotKeepTheKeyStillAnswersWithoutCaching() = runBlocking {
        keyStore.spki = null
        keyStore.failUnwrappedImport = true
        val first = repository.rawKey(PACKAGE, VERSION)!!
        assertArrayEquals(vmKey, first.bytes)
        assertFalse(first.wrapped)
        assertTrue(prefs.all.isEmpty())
        assertFalse(keyStore.keys.containsKey(ALIAS))
        assertArrayEquals(vmKey, repository.rawKey(PACKAGE, VERSION)!!.bytes)
        assertEquals(2, fetches.size)
    }

    @Test
    fun newVersionReplacesTheOldOne() = runBlocking {
        repository.rawKey(PACKAGE, VERSION)
        repository.rawKey(PACKAGE, VERSION + 1)
        assertEquals(setOf("$PACKAGE:${VERSION + 1}"), prefs.all.keys)
        assertFalse(keyStore.keys.containsKey(ALIAS))
        assertTrue(keyStore.keys.containsKey(AntiTamperKeyCache.alias(PACKAGE, VERSION + 1)))
    }

    @Test
    fun concurrentRequestsShareOneFetch() {
        val gate = CompletableDeferred<Unit>()
        answer = { wrappingKey -> gate.await(); success(wrapped = wrappingKey != null) }
        val pool = Executors.newFixedThreadPool(4)
        try {
            val calls = (1..4).map { pool.submit(Callable { runBlocking { repository.rawKey(PACKAGE, VERSION) } }) }
            while (fetches.isEmpty()) Thread.sleep(5)
            Thread.sleep(100)
            gate.complete(Unit)
            calls.forEach { assertArrayEquals(vmKey, it.get(10, TimeUnit.SECONDS)!!.bytes) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, fetches.size)
    }

    @Test
    fun fetchFailuresPropagate() {
        answer = { throw IOException("offline") }
        assertThrows(IOException::class.java) { runBlocking { repository.rawKey(PACKAGE, VERSION) } }
        assertTrue(prefs.all.isEmpty())
    }

    private fun success(wrapped: Boolean, payloadKey: ByteArray = protectionKey): AntiTamperEncryptionKeyData {
        val iv = random(12)
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(payloadKey, "AES"), GCMParameterSpec(128, iv))
            doFinal(vmKey)
        }
        return AntiTamperEncryptionKeyData.Builder()
            .status(SecureDataTransferClient.STATUS_SUCCESS)
            .encrypted_key_payload((iv + sealed).toByteString())
            .apply {
                if (wrapped) wrapped_protection_key(protectionKey.toByteString()) else unwrapped_protection_key(protectionKey.toByteString())
            }
            .build()
    }

    private class FakeKeyStore : ProtectionKeyStore {
        var spki: ByteArray? = byteArrayOf(0x30, 0x01, 0x02)
        var failWrappingKey = false
        var failWrappedImport = false
        var failUnwrappedImport = false
        val keys = ConcurrentHashMap<String, Key>()
        val wrappedImports = Collections.synchronizedSet(mutableSetOf<String>())
        val unwrappedImports = Collections.synchronizedSet(mutableSetOf<String>())

        override fun wrappingKeySpki(): ByteArray? {
            if (failWrappingKey) throw KeyStoreException("No KeyMint")
            return spki
        }

        override fun importWrapped(alias: String, secureKeyWrapper: ByteArray) {
            if (failWrappedImport) throw KeyStoreException("importWrappedKey failed")
            wrappedImports += alias
            keys[alias] = SecretKeySpec(secureKeyWrapper.copyOf(), "AES")
        }

        override fun importUnwrapped(alias: String, rawKey: ByteArray) {
            if (failUnwrappedImport) throw KeyStoreException("import failed")
            unwrappedImports += alias
            keys[alias] = SecretKeySpec(rawKey.copyOf(), "AES")
        }

        override fun key(alias: String): Key? = keys[alias]

        override fun delete(alias: String) {
            keys.remove(alias)
        }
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

    private companion object {
        const val PACKAGE = "com.feverup.fever"
        const val VERSION = 1486
        val ALIAS = AntiTamperKeyCache.alias(PACKAGE, VERSION)
        fun random(size: Int) = ByteArray(size).also(SecureRandom()::nextBytes)
    }
}
