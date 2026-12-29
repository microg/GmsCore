/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointInfoTest {
    @Test
    fun roundTrip() {
        val info = EndpointInfo(1, false, 1, ByteArray(16) { it.toByte() }, "Pixel 8")
        assertEquals(info, EndpointInfo.decode(info.encode()))
    }

    @Test
    fun hiddenAndDeviceType() {
        val info = EndpointInfo(1, true, 3, ByteArray(16) { 0x2A }, "平板")
        val back = EndpointInfo.decode(info.encode())
        assertTrue(back.hidden)
        assertEquals(3, back.deviceType)
        assertEquals("平板", back.name)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTruncated() {
        EndpointInfo.decode(byteArrayOf(1, 2))
    }

    @Test
    fun mdnsInstanceName() {
        val name = MdnsInstance.instanceName("AB12")
        assertEquals("I0FCMTL8n14AAA", name)
        assertEquals(14, name.length)
        assertFalse(name.contains('='))
    }

    @Test
    fun frameRoundTripAndPartial() {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val framed = FrameCodec.frame(payload)
        val (out, consumed) = FrameCodec.deframe(framed)!!
        assertArrayEquals(payload, out)
        assertEquals(framed.size, consumed)
        assertNull(FrameCodec.deframe(framed.copyOf(6)))
        val two = framed + framed
        val first = FrameCodec.deframe(two)!!
        val second = FrameCodec.deframe(two, first.second)!!
        assertArrayEquals(payload, second.first)
    }
}
