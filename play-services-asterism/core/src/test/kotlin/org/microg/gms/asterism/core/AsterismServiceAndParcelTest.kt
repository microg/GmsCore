/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.asterism.core

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Bundle
import android.os.DeadObjectException
import android.os.IBinder
import com.google.android.gms.asterism.GetAsterismConsentRequest
import com.google.android.gms.asterism.GetAsterismConsentResponse
import com.google.android.gms.asterism.SetAsterismConsentRequest
import com.google.android.gms.asterism.SetAsterismConsentRequestStatus
import com.google.android.gms.asterism.SetAsterismConsentResponse
import com.google.android.gms.asterism.asterismClient
import com.google.android.gms.asterism.buildGetAsterismConsentResponse
import com.google.android.gms.asterism.consent
import com.google.android.gms.asterism.internal.IAsterismCallbacks
import com.google.android.gms.asterism.isDevicePnvrFlow
import com.google.android.gms.asterism.status
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.safeparcel.SafeParcelable
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.microg.gms.constellation.core.ConstellationStateStore
import org.microg.gms.constellation.core.proto.AsterismClient
import org.microg.gms.constellation.core.proto.AsterismConsent.DeviceConsentVersion
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.ConsentSource
import org.microg.gms.constellation.core.proto.ConsentVersion
import java.util.concurrent.ConcurrentHashMap

class AsterismServiceAndParcelTest {

    @Test
    fun setAsterismConsentRequest19FieldWireSchemaAndResponses() {
        assertFieldTags(SetAsterismConsentRequest::class.java, (1..19).toSet())
        assertFieldTags(GetAsterismConsentRequest::class.java, setOf(1, 2))
        assertFieldTags(GetAsterismConsentResponse::class.java, setOf(1, 2, 3, 4, 5))
        assertFieldTags(SetAsterismConsentResponse::class.java, setOf(1, 2, 3))

        assertNotNull(SetAsterismConsentRequest.CREATOR)
        assertNotNull(GetAsterismConsentRequest.CREATOR)
        assertNotNull(GetAsterismConsentResponse.CREATOR)
        assertNotNull(SetAsterismConsentResponse.CREATOR)

        val extras = Bundle()
        val request = SetAsterismConsentRequest(
            42,
            AsterismClient.RCS.value,
            1,
            intArrayOf(101, 202),
            1735600000000L,
            Consent.CONSENTED.value,
            extras,
            SetAsterismConsentRequestStatus.RCS.value,
            "2026.12.0",
            "en_IN",
            "https://policies.google.com/terms",
            "ToS text",
            "v3",
            "user@example.com",
            "rcs_default_on",
            "messages_onboarding",
            ConsentVersion.RCS_DEFAULT_ON_LEGAL_FYI.value,
            ConsentSource.AM_PROFILES.value,
            DeviceConsentVersion.PHONE_VERIFICATION_REACHABILITY_INTL_SMS_CALLS.value
        )

        assertEquals(42, request.requestCode)
        assertEquals(AsterismClient.RCS, request.asterismClient)
        assertEquals(1, request.flowContextValue)
        assertArrayEquals(intArrayOf(101, 202), request.tosResourceIds)
        assertEquals(1735600000000L, request.timestamp)
        assertEquals(Consent.CONSENTED, request.consent)
        assertEquals(SetAsterismConsentRequestStatus.RCS, request.status)
        assertEquals("2026.12.0", request.clientVersion)
        assertEquals("en_IN", request.language)
        assertEquals("https://policies.google.com/terms", request.tosUrl)
        assertEquals("ToS text", request.tosContent)
        assertEquals("v3", request.tosVersion)
        assertEquals("user@example.com", request.accountName)
        assertEquals("rcs_default_on", request.consentVariant)
        assertEquals("messages_onboarding", request.consentTrigger)
        assertEquals(ConsentVersion.RCS_DEFAULT_ON_LEGAL_FYI.value, request.consentVersionValue)
        assertEquals(ConsentSource.AM_PROFILES.value, request.deviceConsentSourceValue)
        assertEquals(
            DeviceConsentVersion.PHONE_VERIFICATION_REACHABILITY_INTL_SMS_CALLS.value,
            request.deviceConsentVersionValue
        )
        assertFalse(request.isDevicePnvrFlow())

        val getReq = GetAsterismConsentRequest(7, AsterismClient.RCS.value)
        assertEquals(7, getReq.requestCode)
        assertEquals(AsterismClient.RCS, getReq.asterismClient)

        val getResp = buildGetAsterismConsentResponse(
            7,
            Consent.EXPIRED,
            "iid_tok",
            "fid_tok",
            ConsentVersion.RCS_CONSENT
        )
        // EXPIRED maps to NO_CONSENT (2) for client wire compatibility
        assertEquals(Consent.NO_CONSENT.value, getResp.consentStateValue)
        assertEquals("iid_tok", getResp.gmscoreIidToken)
        assertEquals("fid_tok", getResp.fid)
        assertEquals(ConsentVersion.RCS_CONSENT.value, getResp.consentTypeValue)

        val setResp = SetAsterismConsentResponse(42, "iid_tok", "fid_tok")
        assertEquals(42, setResp.requestCode)
        assertEquals("iid_tok", setResp.gmscoreIidToken)
        assertEquals("fid_tok", setResp.fid)
    }

    @Test
    fun asterismValidationPnvrStateAndDeadObjectCallbackSafety() = runTest {
        val context: Context = InMemoryAsterismContext()
        var lastIsPnvr: Boolean? = null
        var lastStatus: Status? = null
        var lastSetResp: SetAsterismConsentResponse? = null

        val callbacks = object : IAsterismCallbacks.Stub() {
            override fun onConsentFetched(status: Status?, response: GetAsterismConsentResponse?) {
                lastStatus = status
            }

            override fun onConsentRegistered(status: Status?, response: SetAsterismConsentResponse?) {
                lastStatus = status
                lastSetResp = response
            }

            override fun onIsPnvrConstellationDevice(status: Status?, isPnvrDevice: Boolean) {
                lastStatus = status
                lastIsPnvr = isPnvrDevice
            }
        }

        handleGetIsPnvrConstellationDevice(context, callbacks)
        assertEquals(Status.SUCCESS, lastStatus)
        assertEquals(false, lastIsPnvr)

        ConstellationStateStore.storePnvrNotice(
            context,
            Consent.CONSENTED,
            ConsentSource.ANDROID_DEVICE_SETTINGS,
            DeviceConsentVersion.PHONE_VERIFICATION_REACHABILITY_INTL_SMS_CALLS
        )
        handleGetIsPnvrConstellationDevice(context, callbacks)
        assertEquals(Status.SUCCESS, lastStatus)
        assertEquals(true, lastIsPnvr)

        // Reject CONSENT_UNKNOWN cleanly without throwing
        val invalidConsentReq = SetAsterismConsentRequest(
            99,
            AsterismClient.RCS.value,
            0,
            null,
            null,
            Consent.CONSENT_UNKNOWN.value,
            null,
            SetAsterismConsentRequestStatus.RCS.value,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            ConsentVersion.RCS_CONSENT.value,
            0,
            0
        )
        handleSetAsterismConsent(context, callbacks, invalidConsentReq)
        assertEquals(Status.INTERNAL_ERROR, lastStatus)
        assertNotNull(lastSetResp)
        assertEquals(99, lastSetResp?.requestCode)

        // DeadObjectException inside callback must be swallowed cleanly by AsterismCallbacksWrapper
        val deadWrapper = AsterismCallbacksWrapper(object : IAsterismCallbacks {
            override fun onConsentFetched(status: Status?, response: GetAsterismConsentResponse?) {
                throw DeadObjectException()
            }

            override fun onConsentRegistered(status: Status?, response: SetAsterismConsentResponse?) {
                throw DeadObjectException()
            }

            override fun onIsPnvrConstellationDevice(status: Status?, isPnvrDevice: Boolean) {
                throw DeadObjectException()
            }

            override fun asBinder(): IBinder = callbacks.asBinder()
        })
        deadWrapper.onConsentFetched(Status.SUCCESS, null)
        deadWrapper.onConsentRegistered(Status.SUCCESS, null)
        deadWrapper.onIsPnvrConstellationDevice(Status.SUCCESS, true)
        assertTrue(true)
    }

    private fun assertFieldTags(clazz: Class<*>, expectedTags: Set<Int>) {
        val actualTags = clazz.declaredFields
            .mapNotNull { it.getAnnotation(SafeParcelable.Field::class.java)?.value }
            .toSet()
        assertEquals("Mismatched @Field tags on ${clazz.simpleName}", expectedTags, actualTags)
    }
}

private class InMemoryAsterismContext : ContextWrapper(null) {
    private val stores = ConcurrentHashMap<String, InMemoryAsterismPrefs>()

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        stores.getOrPut(name) { InMemoryAsterismPrefs() }
}

private class InMemoryAsterismPrefs : SharedPreferences {
    private val data = ConcurrentHashMap<String, Any>()

    override fun getAll(): MutableMap<String, *> = HashMap(data)
    override fun getString(key: String, defValue: String?): String? = data[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (data[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String, defValue: Int): Int = data[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = data[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = data[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = data.containsKey(key)
    override fun edit(): SharedPreferences.Editor = EditorImpl()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    private inner class EditorImpl : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
            apply { staged[key] = values?.toSet() }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { staged[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply { staged[key] = null }
        override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
        override fun commit(): Boolean {
            if (clearAll) data.clear()
            for ((k, v) in staged) {
                if (v == null) data.remove(k) else data[k] = v
            }
            return true
        }
        override fun apply() {
            commit()
        }
    }
}
