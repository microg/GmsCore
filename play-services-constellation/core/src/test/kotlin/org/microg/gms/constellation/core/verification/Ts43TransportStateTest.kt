/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core.verification

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.telephony.TelephonyManager
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.microg.gms.constellation.core.proto.ServiceEntitlementRequest
import org.microg.gms.constellation.core.verification.ts43.EapAkaService
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.spy
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Ts43TransportStateTest {
    private val context = mock(Context::class.java)
    private val telephony = mock(TelephonyManager::class.java)

    init {
        val packages = mock(PackageManager::class.java)
        val info = mock(PackageInfo::class.java).apply { versionName = "test" }
        `when`(context.packageName).thenReturn("org.example.test")
        `when`(context.packageManager).thenReturn(packages)
        `when`(packages.getPackageInfo("org.example.test", 0)).thenReturn(info)
        `when`(telephony.simOperator).thenReturn("310260")
        `when`(telephony.subscriberId).thenReturn("310260000000000")
        `when`(telephony.imei).thenReturn("000000000000001")
    }

    @Test
    fun sessionCookieRemainsAvailable() {
        var now = 1_000L
        val jar = Ts43CookieJar { now }
        val url = "https://carrier.example/ts43".toHttpUrl()
        val cookie = Cookie.Builder()
            .name("session")
            .value("v")
            .hostOnlyDomain("carrier.example")
            .path("/")
            .build()

        jar.saveFromResponse(url, listOf(cookie))
        now += 10_000

        assertEquals(listOf(cookie), jar.loadForRequest(url))
    }

    @Test
    fun persistentCookieRemainsAvailableBeforeExpiry() {
        var now = 1_000L
        val jar = Ts43CookieJar { now }
        val url = "https://carrier.example/ts43".toHttpUrl()
        val cookie = cookie("eInfo", "v", 2_000)

        jar.saveFromResponse(url, listOf(cookie))
        now = 1_999

        assertEquals(listOf(cookie), jar.loadForRequest(url))
    }

    @Test
    fun alreadyExpiredCookieIsNotStored() {
        val now = 2_000L
        val jar = Ts43CookieJar { now }
        val url = "https://carrier.example/ts43".toHttpUrl()

        jar.saveFromResponse(url, listOf(cookie("eInfo", "stale", 1_999)))

        assertTrue(jar.loadForRequest(url).isEmpty())
    }

    @Test
    fun deletionHeaderEvictsExistingCookie() {
        var now = 1_000L
        val jar = Ts43CookieJar { now }
        val url = "https://carrier.example/ts43".toHttpUrl()
        jar.saveFromResponse(url, listOf(cookie("eInfo", "live", 10_000)))
        now = 2_000

        jar.saveFromResponse(url, listOf(cookie("eInfo", "delete", 1_999)))

        assertTrue(jar.loadForRequest(url).isEmpty())
    }

    @Test
    fun expiresAtDeadline() {
        var now = 1_999L
        val jar = Ts43CookieJar { now }
        val url = "https://carrier.example/ts43".toHttpUrl()
        val cookie = cookie("eInfo", "v", 2_000)
        jar.saveFromResponse(url, listOf(cookie))
        assertFalse(jar.loadForRequest(url).isEmpty())

        now = 2_000

        assertTrue(jar.loadForRequest(url).isEmpty())
    }

    @Test
    fun expiredEntryIsEvictedPermanently() {
        var now = 1_000L
        val jar = Ts43CookieJar { now }
        val url = "https://carrier.example/ts43".toHttpUrl()
        jar.saveFromResponse(url, listOf(cookie("eInfo", "v", 2_000)))
        now = 2_001
        assertTrue(jar.loadForRequest(url).isEmpty())

        now = 1_500

        assertTrue(jar.loadForRequest(url).isEmpty())
    }

    @Test
    fun deletionPreservesOtherCookiePaths() {
        var now = 1_000L
        val jar = Ts43CookieJar { now }
        val root = "https://carrier.example/".toHttpUrl()
        val ts43 = "https://carrier.example/ts43".toHttpUrl()
        val rootCookie = cookie("eInfo", "root", 10_000, "/")
        val scopedCookie = cookie("eInfo", "scoped", 10_000, "/ts43")
        jar.saveFromResponse(ts43, listOf(rootCookie, scopedCookie))
        now = 2_000

        jar.saveFromResponse(ts43, listOf(cookie("eInfo", "delete-root", 1_999, "/")))

        assertEquals(listOf(scopedCookie), jar.loadForRequest(ts43))
        assertTrue(jar.loadForRequest(root).isEmpty())
    }

    @Test
    fun liveReplacementPreservesCookieIdentitySemantics() {
        val jar = Ts43CookieJar { 1_000L }
        val url = "https://carrier.example/ts43".toHttpUrl()
        val old = cookie("eInfo", "old", 10_000)
        val replacement = cookie("eInfo", "new", 20_000)
        jar.saveFromResponse(url, listOf(old))

        jar.saveFromResponse(url, listOf(replacement))

        assertEquals(listOf(replacement), jar.loadForRequest(url))
    }

    @Test
    fun securePathAndHostConstraintsRemainEnforced() {
        val jar = Ts43CookieJar { 1_000L }
        val httpsTs43 = "https://carrier.example/ts43/step".toHttpUrl()
        val httpTs43 = "http://carrier.example/ts43/step".toHttpUrl()
        val otherPath = "https://carrier.example/other".toHttpUrl()
        val otherHost = "https://other.example/ts43/step".toHttpUrl()
        val secure = Cookie.Builder()
            .name("secure")
            .value("v")
            .hostOnlyDomain("carrier.example")
            .path("/ts43")
            .secure()
            .build()
        jar.saveFromResponse(httpsTs43, listOf(secure))

        assertEquals(listOf(secure), jar.loadForRequest(httpsTs43))
        assertTrue(jar.loadForRequest(httpTs43).isEmpty())
        assertTrue(jar.loadForRequest(otherPath).isEmpty())
        assertTrue(jar.loadForRequest(otherHost).isEmpty())
    }

    @Test
    fun eapBodyReadIOExceptionIsMappedToTs43NetworkError() {
        val body = object : ResponseBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength() = -1L
            override fun source(): BufferedSource = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long =
                    throw IOException("synthetic body read failure")

                override fun timeout(): Timeout = Timeout.NONE
                override fun close() = Unit
            }.buffer()
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body)
                    .build()
            }
            .build()
        val history = mutableListOf<String>()
        val failure = runCatching {
            invokeBuildPayload(client, EapAkaService(telephony), history)
        }.exceptionOrNull()

        assertEquals("Ts43ApiException", failure?.javaClass?.simpleName)
        assertEquals(30, exceptionErrorCode(failure!!))
        assertEquals(-1, exceptionHttpStatus(failure))
        assertEquals(1, history.count { it.startsWith("GET ") || it.startsWith("POST ") })
        assertEquals(0, history.count { it.startsWith("RESP ") })
    }

    @Test
    fun nonSuccessEapStatusIsPreservedWhenErrorBodyWouldFailToRead() {
        val reads = AtomicInteger()
        val body = object : ResponseBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength() = -1L
            override fun source(): BufferedSource = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    reads.incrementAndGet()
                    throw IOException("synthetic error-body read failure")
                }

                override fun timeout(): Timeout = Timeout.NONE
                override fun close() = Unit
            }.buffer()
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .body(body)
                    .build()
            }
            .build()
        val history = mutableListOf<String>()
        val failure = runCatching {
            invokeBuildPayload(client, EapAkaService(telephony), history)
        }.exceptionOrNull()

        assertEquals("Ts43ApiException", failure?.javaClass?.simpleName)
        assertEquals(31, exceptionErrorCode(failure!!))
        assertEquals(503, exceptionHttpStatus(failure))
        assertEquals(0, reads.get())
        assertEquals(1, history.count { it.startsWith("GET ") || it.startsWith("POST ") })
        assertEquals(1, history.count { it.startsWith("RESP 503 ") })
    }

    @Test
    fun thirdEapChallengeCanCompleteOnFourthRequest() {
        val requestCount = AtomicInteger()
        val authCount = AtomicInteger()
        val challengeBody = """{"eap-relay-packet":"server-challenge"}"""
        val tokenBody = """{"Token":{"token":"reference-compatible-token"}}"""
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val requestNumber = requestCount.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        (if (requestNumber <= 3) challengeBody else tokenBody)
                            .toResponseBody("application/json".toMediaType())
                    )
                    .build()
            }
            .build()
        val eapAka = spy(EapAkaService(telephony))
        doAnswer {
            authCount.incrementAndGet()
            "client-response"
        }.`when`(eapAka).performSimAkaAuth(anyString(), anyString())
        val history = mutableListOf<String>()

        val result = invokeBuildPayload(client, eapAka, history) as ServiceEntitlementRequest?

        assertEquals("reference-compatible-token", result?.authentication_token)
        assertEquals(4, requestCount.get())
        assertEquals(3, authCount.get())
        assertEquals(4, history.count { it.startsWith("GET ") || it.startsWith("POST ") })
        assertEquals(4, history.count { it.startsWith("RESP ") })
        assertTrue(history[0].startsWith("GET "))
        assertTrue(history[2].startsWith("POST "))
        assertTrue(history[4].startsWith("POST "))
        assertTrue(history[6].startsWith("POST "))
    }

    @Test
    fun exhaustedEapAttemptsDoNotRecordAnUnexecutedFifthRequest() {
        val requestCount = AtomicInteger()
        val authCount = AtomicInteger()
        val responseBody = """{"eap-relay-packet":"server-challenge"}"""
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(responseBody.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val eapAka = spy(EapAkaService(telephony))
        doAnswer {
            authCount.incrementAndGet()
            "client-response"
        }.`when`(eapAka).performSimAkaAuth(anyString(), anyString())
        val history = mutableListOf<String>()

        assertNull(invokeBuildPayload(client, eapAka, history))
        assertEquals(4, requestCount.get())
        assertEquals(3, authCount.get())
        assertEquals(4, history.count { it.startsWith("GET ") || it.startsWith("POST ") })
        assertEquals(4, history.count { it.startsWith("RESP ") })
        assertTrue(history[0].startsWith("GET "))
        assertTrue(history[2].startsWith("POST "))
        assertTrue(history[4].startsWith("POST "))
        assertTrue(history[6].startsWith("POST "))
    }

    private fun cookie(
        name: String,
        value: String,
        expiresAt: Long,
        path: String = "/"
    ): Cookie = Cookie.Builder()
        .name(name)
        .value(value)
        .hostOnlyDomain("carrier.example")
        .path(path)
        .expiresAt(expiresAt)
        .build()

    private fun invokeBuildPayload(
        client: OkHttpClient,
        eapAkaService: EapAkaService,
        history: MutableList<String>
    ): Any? {
        val method = Class.forName("org.microg.gms.constellation.core.verification.Ts43VerifierKt")
            .declaredMethods.single { it.name == "buildOdsaRequestPayload" }
            .apply { isAccessible = true }
        return try {
            method.invoke(
                null,
                context,
                telephony,
                eapAkaService,
                client,
                history,
                "https://carrier.example/ts43",
                null,
                ServiceEntitlementRequest(),
                null
            )
        } catch (error: InvocationTargetException) {
            throw error.targetException
        }
    }

    private fun exceptionErrorCode(error: Throwable): Int {
        val value = error.javaClass.getDeclaredMethod("getErrorCode")
            .apply { isAccessible = true }
            .invoke(error)
        return value.javaClass.getDeclaredMethod("getValue").invoke(value) as Int
    }

    private fun exceptionHttpStatus(error: Throwable): Int =
        error.javaClass.getDeclaredMethod("getHttpStatus")
            .apply { isAccessible = true }
            .invoke(error) as Int
}
