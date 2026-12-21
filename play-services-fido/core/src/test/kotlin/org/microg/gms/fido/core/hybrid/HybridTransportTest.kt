/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.hybrid

import com.google.android.gms.fido.common.Transport
import com.upokecenter.cbor.CBORObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.microg.gms.fido.core.hybrid.controller.HybridAuthenticatorController
import org.microg.gms.fido.core.hybrid.controller.HybridClientController
import org.microg.gms.fido.core.protocol.AsInt32Sequence
import org.microg.gms.fido.core.protocol.AsStringSequence
import org.microg.gms.fido.core.protocol.decodeAsPublicKeyCredentialDescriptor
import org.microg.gms.fido.core.protocol.encodeAsCbor
import org.microg.gms.fido.core.protocol.msgs.AuthenticatorGetInfoResponse
import org.microg.gms.fido.core.transport.hybrid.HybridTransportHandler

class HybridTransportTest {

    @Test
    fun cborStringAndIntSequencesDecodeAllElements() {
        val strings = CBORObject.NewArray().apply {
            Add("usb")
            Add("nfc")
            Add("hybrid")
        }
        assertEquals(listOf("usb", "nfc", "hybrid"), strings.AsStringSequence().toList())

        val emptyStrings = CBORObject.NewArray()
        assertEquals(emptyList<String>(), emptyStrings.AsStringSequence().toList())

        val ints = CBORObject.NewArray().apply {
            Add(1)
            Add(2)
        }
        assertEquals(listOf(1, 2), ints.AsInt32Sequence().toList())
    }

    @Test
    fun descriptorDecodesKnownTransportsAndIgnoresUnknownOnes() {
        val cbor = CBORObject.NewMap().apply {
            set("type", "public-key".encodeAsCbor())
            set("id", byteArrayOf(1, 2, 3, 4).encodeAsCbor())
            set("transports", listOf("usb", "nfc", "hybrid", "cable", "smart-card").encodeAsCbor { it.encodeAsCbor() })
        }

        val descriptor = cbor.decodeAsPublicKeyCredentialDescriptor()
        assertEquals(
            listOf(Transport.USB, Transport.NFC, Transport.HYBRID, Transport.HYBRID),
            descriptor.transports
        )
    }

    @Test
    fun getInfoRoundTripPreservesTransportsAndMetadata() {
        val aaguid = ByteArray(16) { it.toByte() }
        val original = AuthenticatorGetInfoResponse(
            versions = listOf("FIDO_2_0", "FIDO_2_1"),
            extensions = listOf("prf"),
            aaguid = aaguid,
            options = AuthenticatorGetInfoResponse.Companion.Options(
                residentKey = true,
                userPresence = true,
                userVerification = true,
                platformDevice = false
            ),
            pinUvAuthProtocols = listOf(1, 2),
            transports = listOf("internal", "hybrid", "usb", "nfc")
        )

        val decoded = AuthenticatorGetInfoResponse.decodeFromCbor(CBORObject.DecodeFromBytes(original.encodePayload()))
        assertEquals(listOf("FIDO_2_0", "FIDO_2_1"), decoded.versions)
        assertEquals(listOf("prf"), decoded.extensions)
        assertArrayEquals(aaguid, decoded.aaguid)
        assertEquals(listOf(1, 2), decoded.pinUvAuthProtocols)
        assertEquals(listOf("internal", "hybrid", "usb", "nfc"), decoded.transports)
    }

    @Test
    fun postHandshakeMessageRoundTripExtractsRealTransports() {
        val getInfo = AuthenticatorGetInfoResponse(
            versions = listOf("FIDO_2_0", "FIDO_2_1"),
            aaguid = ByteArray(16),
            extensions = listOf("prf"),
            options = AuthenticatorGetInfoResponse.Companion.Options(
                residentKey = true,
                userPresence = true,
                userVerification = true,
                platformDevice = false
            ),
            transports = listOf("usb", "nfc", "hybrid")
        )

        val postHandshakeBytes = HybridAuthenticatorController.buildPostHandshakeMessage(getInfo)
        val parsed = HybridClientController.parsePostHandshakeGetInfo(postHandshakeBytes)

        assertNotNull(parsed)
        assertEquals(listOf("usb", "nfc", "hybrid"), parsed!!.transports)
    }

    @Test
    fun parsePostHandshakeGetInfoHandlesLeadingStatusByteAndDirectMap() {
        val getInfo = AuthenticatorGetInfoResponse(
            versions = listOf("FIDO_2_1"),
            aaguid = ByteArray(16),
            transports = listOf("usb")
        )

        val withStatusPrefix = CBORObject.NewMap().apply {
            set(1, CBORObject.FromObject(byteArrayOf(0x00) + getInfo.encodePayload()))
        }.EncodeToBytes()
        assertEquals(listOf("usb"), HybridClientController.parsePostHandshakeGetInfo(withStatusPrefix)?.transports)

        val directMap = CBORObject.NewMap().apply {
            set(1, getInfo.encodePayloadAsCbor())
        }.EncodeToBytes()
        assertEquals(listOf("usb"), HybridClientController.parsePostHandshakeGetInfo(directMap)?.transports)
    }

    @Test
    fun parsePostHandshakeGetInfoReturnsNullWhenMissingOrInvalid() {
        val withoutKey1 = CBORObject.NewMap().apply {
            set(3, CBORObject.NewArray().apply { Add("ctap") })
        }.EncodeToBytes()
        assertNull(HybridClientController.parsePostHandshakeGetInfo(withoutKey1))
        assertNull(HybridClientController.parsePostHandshakeGetInfo(ByteArray(0)))
        assertNull(HybridClientController.parsePostHandshakeGetInfo(CBORObject.NewArray().EncodeToBytes()))
    }

    @Test
    fun resolveTransportsUsesRemoteValuesAndNormalizesLegacyCable() {
        assertArrayEquals(
            arrayOf("usb", "nfc"),
            HybridTransportHandler.resolveTransports(listOf("usb", "nfc"))
        )
        assertArrayEquals(
            arrayOf("internal", "hybrid", "usb", "nfc"),
            HybridTransportHandler.resolveTransports(listOf("internal", "hybrid", "usb", "nfc"))
        )
        assertArrayEquals(
            arrayOf("hybrid", "internal"),
            HybridTransportHandler.resolveTransports(listOf("cable", "hybrid", " internal ", ""))
        )
    }

    @Test
    fun resolveTransportsFallsBackToHybridOnlyWhenOmittedOrEmpty() {
        assertArrayEquals(arrayOf("hybrid"), HybridTransportHandler.resolveTransports(null))
        assertArrayEquals(arrayOf("hybrid"), HybridTransportHandler.resolveTransports(emptyList()))
        assertArrayEquals(arrayOf("hybrid"), HybridTransportHandler.resolveTransports(listOf(" ", "")))
    }

    @Test
    fun collectSupportedTransportsReflectsAvailableCapabilities() {
        assertEquals(
            listOf("internal", "hybrid", "usb", "nfc"),
            HybridAuthenticatorController.collectSupportedTransports(
                hasScreenLock = true,
                hasUsb = true,
                hasNfc = true
            )
        )
        assertEquals(
            listOf("hybrid", "usb", "nfc"),
            HybridAuthenticatorController.collectSupportedTransports(
                hasScreenLock = false,
                hasUsb = true,
                hasNfc = true
            )
        )
        assertEquals(
            listOf("internal", "hybrid"),
            HybridAuthenticatorController.collectSupportedTransports(
                hasScreenLock = true,
                hasUsb = false,
                hasNfc = false
            )
        )
        assertEquals(
            listOf("hybrid"),
            HybridAuthenticatorController.collectSupportedTransports(
                hasScreenLock = false,
                hasUsb = false,
                hasNfc = false
            )
        )
    }
}
