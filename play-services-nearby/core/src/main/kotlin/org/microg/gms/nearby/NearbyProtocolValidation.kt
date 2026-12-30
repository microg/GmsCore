
package org.microg.gms.nearby.protocol

/**
 * Validation helpers for Nearby protocol inputs.
 *
 * Keeps malformed network input from reaching protocol parsers.
 */
object NearbyProtocolValidation {

    const val MAX_ENDPOINT_NAME_BYTES = 255
    const val MAX_FRAME_SIZE = 5 * 1024 * 1024

    fun validateEndpointName(name: String): Boolean {
        val bytes = name.toByteArray(Charsets.UTF_8)
        return name.isNotBlank() &&
            bytes.size <= MAX_ENDPOINT_NAME_BYTES
    }

    fun validateEndpointId(id: ByteArray): Boolean {
        return id.size == 16
    }

    fun validateFrameLength(length: Int): Boolean {
        return length in 0..MAX_FRAME_SIZE
    }

    fun validateDeviceType(deviceType: Int): Boolean {
        return deviceType in 0..7
    }

    fun validateProtocolVersion(version: Int): Boolean {
        return version in 0..7
    }
}
