
package org.microg.gms.nearby.protocol

import org.junit.Assert.*
import org.junit.Test

class NearbyProtocolValidationTest {

    @Test
    fun acceptsValidEndpointName() {
        assertTrue(
            NearbyProtocolValidation.validateEndpointName("Pixel 8")
        )
    }

    @Test
    fun rejectsEmptyEndpointName() {
        assertFalse(
            NearbyProtocolValidation.validateEndpointName("")
        )
    }

    @Test
    fun acceptsValidEndpointId() {
        assertTrue(
            NearbyProtocolValidation.validateEndpointId(ByteArray(16))
        )
    }

    @Test
    fun rejectsInvalidEndpointId() {
        assertFalse(
            NearbyProtocolValidation.validateEndpointId(ByteArray(8))
        )
    }

    @Test
    fun validatesFrameLength() {
        assertTrue(
            NearbyProtocolValidation.validateFrameLength(1024)
        )
        assertFalse(
            NearbyProtocolValidation.validateFrameLength(-1)
        )
    }

    @Test
    fun validatesDeviceType() {
        assertTrue(
            NearbyProtocolValidation.validateDeviceType(3)
        )
        assertFalse(
            NearbyProtocolValidation.validateDeviceType(8)
        )
    }

    @Test
    fun validatesProtocolVersion() {
        assertTrue(
            NearbyProtocolValidation.validateProtocolVersion(1)
        )
        assertFalse(
            NearbyProtocolValidation.validateProtocolVersion(9)
        )
    }
}
