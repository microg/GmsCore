/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastTxtRecordTest {

    @Test
    fun parseFullRecord() {
        val rec = CastTxtRecord.parse(
            listOf(
                "id=abc123", "md=Chromecast", "fn=Living Room TV",
                "ca=5", "st=1", "rs=YouTube", "ic=/setup/icon.png", "ve=05",
            ),
        )!!
        assertEquals("abc123", rec.deviceId)
        assertEquals("Chromecast", rec.model)
        assertEquals("Living Room TV", rec.friendlyName)
        assertEquals("Living Room TV", rec.displayName)
        assertTrue(rec.supportsVideoOut)
        assertTrue(rec.supportsAudioOut)
        assertFalse(rec.supportsVideoIn)
        assertFalse(rec.isIdle)
        assertEquals("YouTube", rec.statusText)
        assertEquals(5, rec.txtVersion)
    }

    @Test
    fun missingIdRejected() {
        assertNull(CastTxtRecord.parse(listOf("md=Chromecast", "fn=TV")))
        assertNull(CastTxtRecord.parse(listOf("id=", "md=Chromecast")))
        assertNull(CastTxtRecord.parse(emptyList()))
    }

    @Test
    fun malformedFieldsFallBack() {
        val rec = CastTxtRecord.parse(
            listOf("id=x", "ca=notanumber", "st=", "ve=zz", "junk", "=orphan", "unknown=1"),
        )!!
        assertEquals(0, rec.capabilities)
        assertEquals(CastTxtRecord.STATUS_IDLE, rec.status)
        assertNull(rec.txtVersion)
        assertEquals("x", rec.displayName)
    }

    @Test
    fun groupCapabilityAndNameFallback() {
        val rec = CastTxtRecord.fromMap(mapOf("id" to "g1", "md" to "Google Home", "ca" to "36"))!!
        assertTrue(rec.isMultizoneGroup)
        assertTrue(rec.supportsAudioOut)
        assertEquals("Google Home", rec.displayName)
    }

    @Test
    fun valueMayContainEquals() {
        val rec = CastTxtRecord.parse(listOf("id=a=b", "fn=Room=1"))!!
        assertEquals("a=b", rec.deviceId)
        assertEquals("Room=1", rec.friendlyName)
    }
}
