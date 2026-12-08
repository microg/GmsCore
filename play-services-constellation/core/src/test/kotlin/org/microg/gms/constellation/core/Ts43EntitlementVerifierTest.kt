/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.microg.gms.constellation.core.proto.OdsaOperation
import org.microg.gms.constellation.core.proto.ServiceEntitlementRequest

class Ts43EntitlementVerifierTest {

    @Test
    fun buildEntitlementUrlAppliesFieldLimitsAndDefaults() {
        val serviceReq = ServiceEntitlementRequest(
            entitlement_version = "5.0",
            terminal_id = "IMEI123456789012345",
            terminal_vendor = "LONGVENDORNAME",
            terminal_model = "VERY_LONG_MODEL_NAME",
            terminal_software_version = "ANDROID_15_BUILD_VER_LONG_STRING",
            app_name = "com.google.android.apps.messaging",
            app_version = "20250101",
            authentication_token = "SECRET_AUTH_TOKEN",
            temporary_token = "SECRET_TEMP_TOKEN",
            configuration_version = 1,
            gid1 = "BA01"
        )
        val op = OdsaOperation(
            operation = "GetPhoneNumber",
            operation_type = 2,
            terminal_iccid = "8901260000000000000F"
        )

        val url = Ts43EntitlementVerifier.buildEntitlementUrl(
            baseUrl = "https://aes.carrier.example/entitlement",
            appId = "",
            serviceReq = serviceReq,
            operation = op,
            imsi = "310260123456789",
            eapId = "0310260123456789@wlan.mnc260.mcc310.3gppnetwork.org",
            sim = null,
            authTokenOverride = null
        )

        assertNotNull(url)
        url!!
        assertEquals("ap2014", url.queryParameter("app"))
        assertEquals("1", url.queryParameter("vers"))
        assertEquals("5.0", url.queryParameter("entitlement_version"))
        assertEquals("LONG", url.queryParameter("terminal_vendor"))
        assertEquals("VERY_LONG_", url.queryParameter("terminal_model"))
        assertEquals("ANDROID_15_BUILD_VER", url.queryParameter("terminal_sw_version"))
        assertEquals("GetPhoneNumber", url.queryParameter("operation"))
        assertEquals("2", url.queryParameter("operation_type"))
        assertEquals("BA01", url.queryParameter("GID1"))

        val redacted = Ts43EntitlementVerifier.redactUrl(url)
        assertTrue(redacted.contains("app=ap2014"))
        assertTrue(redacted.contains("operation=GetPhoneNumber"))
        assertTrue(redacted.contains("IMSI=<redacted>"))
        assertTrue(redacted.contains("EAP_ID=<redacted>"))
        assertTrue(redacted.contains("token=<redacted>"))
        assertTrue(redacted.contains("temporary_token=<redacted>"))
        assertTrue(redacted.contains("terminal_id=<redacted>"))
        assertTrue(redacted.contains("terminal_iccid=<redacted>"))
        assertFalse(redacted.contains("310260123456789"))
        assertFalse(redacted.contains("SECRET_AUTH_TOKEN"))
        assertFalse(redacted.contains("SECRET_TEMP_TOKEN"))
        assertFalse(redacted.contains("IMEI123456789012345"))
        assertFalse(redacted.contains("8901260000000000000F"))
    }
}
