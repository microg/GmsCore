/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.wearable

import okio.ByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.microg.wearable.proto.ChannelControlRequest
import org.microg.wearable.proto.ChannelRequest
import org.microg.wearable.proto.Connect
import org.microg.wearable.proto.MessagePiece
import org.microg.wearable.proto.Request
import org.microg.wearable.proto.RootMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException

class WearableConnectionTest {

    private class TestStreamConnection(
        input: ByteArray,
        private val out: ByteArrayOutputStream = ByteArrayOutputStream(),
        listener: Listener = NoOpListener
    ) : StreamWearableConnection(ByteArrayInputStream(input), out, null, listener) {
        fun readNext(): RootMessage? = readMessage()
        fun writePieceRaw(piece: MessagePiece) = writeMessagePiece(piece)
        fun writtenBytes(): ByteArray = out.toByteArray()
    }

    private object NoOpListener : WearableConnection.Listener {
        override fun onConnected(connection: WearableConnection) {}
        override fun onMessage(connection: WearableConnection, message: RootMessage) {}
        override fun onDisconnected() {}
    }

    @Test
    fun roundTripConnectAndRpcFields() {
        val original = RootMessage.Builder()
            .connect(
                Connect.Builder()
                    .id("phone-node-1")
                    .name("Pixel")
                    .peerAndroidId(0x123456789ABCDEFL)
                    .peerVersion(2)
                    .peerMinimumVersion(1)
                    .networkId("net-42")
                    .packageName("com.example.companion")
                    .migrating(false)
                    .androidSdkVersion(34)
                    .build()
            )
            .build()

        val writer = TestStreamConnection(ByteArray(0))
        writer.writeMessage(original)

        val reader = TestStreamConnection(writer.writtenBytes())
        val decoded = reader.readNext()
        assertNotNull(decoded)
        assertEquals("phone-node-1", decoded!!.connect?.id)
        assertEquals("Pixel", decoded.connect?.name)
        assertEquals(2, decoded.connect?.peerVersion)
        assertEquals(1, decoded.connect?.peerMinimumVersion)
        assertEquals("com.example.companion", decoded.connect?.packageName)
        assertEquals(34, decoded.connect?.androidSdkVersion)
        assertNull(reader.readNext())
    }

    @Test
    fun roundTripMultiPieceFragmentationAndReassembly() {
        val payload = ByteArray(512) { (it * 31 and 0xFF).toByte() }
        val original = RootMessage.Builder()
            .rpcRequest(
                Request.Builder()
                    .requestId(7)
                    .packageName("com.example.watchapp")
                    .targetNodeId("watch-1")
                    .sourceNodeId("phone-1")
                    .path("/rpc/echo")
                    .rawData(ByteString.of(payload, 0, payload.size))
                    .requiresResponse(true)
                    .senderRequestId(7)
                    .priority(1)
                    .build()
            )
            .build()

        val writer = TestStreamConnection(ByteArray(0))
        writer.setMaxOutboundPieceBytes(64)
        writer.writeMessage(original)

        val reader = TestStreamConnection(writer.writtenBytes())
        val decoded = reader.readNext()
        assertNotNull(decoded)
        val req = decoded!!.rpcRequest
        assertNotNull(req)
        assertEquals(7, req!!.requestId)
        assertEquals(true, req.requiresResponse)
        assertEquals(7, req.senderRequestId)
        assertEquals("/rpc/echo", req.path)
        assertArrayEquals(payload, req.rawData!!.toByteArray())
        assertNull(reader.readNext())
    }

    @Test
    fun channelControlRequestUsesSfixed64WireType() {
        val control = ChannelControlRequest.Builder()
            .type(ChannelControlRequest.Type.CHANNEL_CONTROL_OPEN.value)
            .channelId(-42L)
            .fromChannelOperator(true)
            .packageName("com.example.app")
            .path("/channel/stream")
            .build()

        assertEquals(1, ChannelControlRequest.Type.CHANNEL_CONTROL_OPEN.value)
        assertEquals(2, ChannelControlRequest.Type.CHANNEL_CONTROL_OPEN_ACK.value)
        assertEquals(3, ChannelControlRequest.Type.CHANNEL_CONTROL_CLOSE.value)

        val encoded = ChannelControlRequest.ADAPTER.encode(control)
        // Field 2 with wire type 1 (64-bit fixed) has tag byte (2 << 3) | 1 = 0x11
        var foundFixed64Tag = false
        for (b in encoded) {
            if (b.toInt() == 0x11) {
                foundFixed64Tag = true
                break
            }
        }
        assertTrue("Expected sfixed64 tag 0x11 for channelId field 2", foundFixed64Tag)

        val root = RootMessage.Builder()
            .channelRequest(
                Request.Builder()
                    .request(
                        ChannelRequest.Builder()
                            .channelControlRequest(control)
                            .version(2)
                            .build()
                    )
                    .build()
            )
            .build()

        val writer = TestStreamConnection(ByteArray(0))
        writer.writeMessage(root)
        val decoded = TestStreamConnection(writer.writtenBytes()).readNext()
        val decodedCtrl = decoded?.channelRequest?.request?.channelControlRequest
        assertNotNull(decodedCtrl)
        assertEquals(-42L, decodedCtrl!!.channelId)
        assertEquals("/channel/stream", decodedCtrl.path)
    }

    @Test
    fun rejectsCorruptedSinglePieceDigest() {
        val msgBytes = RootMessage.ADAPTER.encode(
            RootMessage.Builder().connect(Connect.Builder().id("node-a").build()).build()
        )
        val writer = TestStreamConnection(ByteArray(0))
        writer.writePieceRaw(
            MessagePiece.Builder()
                .data(ByteString.of(msgBytes, 0, msgBytes.size))
                .digest("INVALID_DIGEST")
                .thisPiece(1)
                .totalPieces(1)
                .build()
        )

        val reader = TestStreamConnection(writer.writtenBytes())
        try {
            reader.readNext()
            fail("Expected IOException for digest mismatch")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("digest", ignoreCase = true))
        }
    }

    @Test
    fun rejectsCorruptedMultiPieceDigest() {
        val part1 = byteArrayOf(1, 2, 3, 4)
        val part2 = byteArrayOf(5, 6, 7, 8)
        val writer = TestStreamConnection(ByteArray(0))
        writer.writePieceRaw(
            MessagePiece.Builder()
                .data(ByteString.of(part1, 0, part1.size))
                .digest("WRONG_MERGED_DIGEST")
                .thisPiece(1)
                .totalPieces(2)
                .queueId(3)
                .build()
        )
        writer.writePieceRaw(
            MessagePiece.Builder()
                .data(ByteString.of(part2, 0, part2.size))
                .digest("WRONG_MERGED_DIGEST")
                .thisPiece(2)
                .totalPieces(2)
                .queueId(3)
                .build()
        )

        val reader = TestStreamConnection(writer.writtenBytes())
        try {
            reader.readNext()
            fail("Expected IOException for merged digest mismatch")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("digest", ignoreCase = true))
        }
    }

    @Test
    fun rejectsOversizedOrInvalidFrameLengths() {
        val oversized = ByteArrayOutputStream().apply {
            DataOutputStream(this).writeInt(WearableConnection.MAX_PIECE_SIZE_BYTES + 2048)
        }.toByteArray()
        try {
            TestStreamConnection(oversized).readNext()
            fail("Expected IOException for oversized frame")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("frame size", ignoreCase = true))
        }

        val zeroLen = ByteArrayOutputStream().apply {
            DataOutputStream(this).writeInt(0)
        }.toByteArray()
        try {
            TestStreamConnection(zeroLen).readNext()
            fail("Expected IOException for zero-length frame")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("frame size", ignoreCase = true))
        }
    }

    @Test
    fun rejectsOutOfOrderPieces() {
        val writer = TestStreamConnection(ByteArray(0))
        writer.writePieceRaw(
            MessagePiece.Builder()
                .data(ByteString.of(1, 2))
                .digest("abc")
                .thisPiece(2)
                .totalPieces(2)
                .queueId(9)
                .build()
        )

        val reader = TestStreamConnection(writer.writtenBytes())
        try {
            reader.readNext()
            fail("Expected IOException when piece 2 arrives before piece 1")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("before piece 1", ignoreCase = true))
        }
    }

    @Test
    fun rejectsExceedingMaxIncompleteQueues() {
        val writer = TestStreamConnection(ByteArray(0))
        for (queueId in 1..(WearableConnection.MAX_INCOMPLETE_QUEUES + 1)) {
            writer.writePieceRaw(
                MessagePiece.Builder()
                    .data(ByteString.of(queueId.toByte()))
                    .digest("digest-$queueId")
                    .thisPiece(1)
                    .totalPieces(2)
                    .queueId(queueId)
                    .build()
            )
        }

        val reader = TestStreamConnection(writer.writtenBytes())
        try {
            reader.readNext()
            fail("Expected IOException when exceeding MAX_INCOMPLETE_QUEUES")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("incomplete message queues", ignoreCase = true))
        }
    }
}
