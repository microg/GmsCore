/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import org.microg.gms.nearby.sharing.proto.KeepAliveFrame
import org.microg.gms.nearby.sharing.proto.OfflineFrame
import org.microg.gms.nearby.sharing.proto.V1Frame
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

class PhysicalEndpointChannel(
    val mediumName: String,
    rawInput: InputStream,
    rawOutput: OutputStream,
    private val onCloseHook: Closeable? = null,
) : Closeable {
    private val input = DataInputStream(rawInput)
    private val output = DataOutputStream(rawOutput)
    private val writeLock = Any()
    private val readLock = Any()

    @Volatile
    private var closed = false

    fun writeRawPacket(bytes: ByteArray) = synchronized(writeLock) {
        if (closed) throw IOException("Channel closed ($mediumName)")
        if (bytes.size > QuickShareConstants.MAX_FRAME_SIZE_BYTES) {
            throw IOException("Outgoing frame exceeds 5 MiB limit: ${bytes.size}")
        }
        output.writeInt(bytes.size)
        output.write(bytes)
        output.flush()
    }

    fun readRawPacket(): ByteArray = synchronized(readLock) {
        if (closed) throw EOFException("Channel closed ($mediumName)")
        val length = input.readInt()
        if (length < 0 || length > QuickShareConstants.MAX_FRAME_SIZE_BYTES) {
            throw IOException("Invalid incoming frame size on $mediumName: $length")
        }
        val buf = ByteArray(length)
        input.readFully(buf)
        buf
    }

    fun writePlainOfflineFrame(frame: OfflineFrame) {
        writeRawPacket(OfflineFrame.ADAPTER.encode(frame))
    }

    fun readPlainOfflineFrame(): OfflineFrame {
        return OfflineFrame.ADAPTER.decode(readRawPacket())
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { input.close() }
        runCatching { output.close() }
        runCatching { onCloseHook?.close() }
    }

    companion object {
        fun fromSocket(mediumName: String, socket: Socket, extraCleanup: Closeable? = null): PhysicalEndpointChannel {
            return PhysicalEndpointChannel(
                mediumName = mediumName,
                rawInput = socket.getInputStream(),
                rawOutput = socket.getOutputStream(),
                onCloseHook = Closeable {
                    runCatching { socket.close() }
                    runCatching { extraCleanup?.close() }
                }
            )
        }
    }
}

/**
 * Wraps an active [PhysicalEndpointChannel] and optional [D2DSecureContext], allowing hot-swapping
 * the underlying transport socket during Nearby Connections `BANDWIDTH_UPGRADE_NEGOTIATION` while
 * preserving the continuous D2D sequence numbers and encryption keys.
 */
class SwappableEncryptedChannel(
    initialChannel: PhysicalEndpointChannel,
) : Closeable {
    @Volatile
    private var activeChannel: PhysicalEndpointChannel = initialChannel

    @Volatile
    private var secureContext: D2DSecureContext? = null

    private val swapLock = Any()

    val currentMediumName: String
        get() = activeChannel.mediumName

    fun enableEncryption(context: D2DSecureContext) {
        this.secureContext = context
    }

    fun requireSecureContext(): D2DSecureContext =
        secureContext ?: throw IllegalStateException("D2D encryption not yet established")

    fun currentPhysicalChannel(): PhysicalEndpointChannel = activeChannel

    fun swapPhysicalChannel(newChannel: PhysicalEndpointChannel): PhysicalEndpointChannel = synchronized(swapLock) {
        val old = activeChannel
        activeChannel = newChannel
        old
    }

    fun writeOfflineFrame(frame: OfflineFrame) {
        val encoded = OfflineFrame.ADAPTER.encode(frame)
        val ctx = secureContext
        val wireBytes = if (ctx != null) ctx.encodeMessageToPeer(encoded) else encoded
        activeChannel.writeRawPacket(wireBytes)
    }

    fun writeEncryptedFrameOn(target: PhysicalEndpointChannel, frame: OfflineFrame) {
        val ctx = requireSecureContext()
        val encoded = OfflineFrame.ADAPTER.encode(frame)
        target.writeRawPacket(ctx.encodeMessageToPeer(encoded))
    }

    fun readEncryptedFrameFrom(target: PhysicalEndpointChannel): OfflineFrame {
        val ctx = requireSecureContext()
        val raw = target.readRawPacket()
        val plain = ctx.decodeMessageFromPeer(raw)
        return OfflineFrame.ADAPTER.decode(plain)
    }

    /**
     * Reads the next non-KEEP_ALIVE [OfflineFrame]. Automatically replies to incoming KEEP_ALIVE
     * pings so long transfers or PIN confirmation pauses never time out.
     */
    fun readNextOfflineFrame(
        onBandwidthUpgradeFrame: ((OfflineFrame) -> Unit)? = null,
    ): OfflineFrame {
        while (true) {
            val ch = activeChannel
            val raw = ch.readRawPacket()
            val ctx = secureContext
            val plain = if (ctx != null) ctx.decodeMessageFromPeer(raw) else raw
            val frame = OfflineFrame.ADAPTER.decode(plain)
            val v1 = frame.v1
            if (v1?.type == V1Frame.FrameType.KEEP_ALIVE) {
                val ka = v1.keep_alive
                if (ka != null && ka.ack != true) {
                    runCatching {
                        writeOfflineFrame(
                            OfflineFrame(
                                version = OfflineFrame.Version.V1,
                                v1 = V1Frame(
                                    type = V1Frame.FrameType.KEEP_ALIVE,
                                    keep_alive = KeepAliveFrame(ack = true, seq_num = ka.seq_num),
                                )
                            )
                        )
                    }
                }
                continue
            }
            if (v1?.type == V1Frame.FrameType.BANDWIDTH_UPGRADE_NEGOTIATION && onBandwidthUpgradeFrame != null) {
                onBandwidthUpgradeFrame(frame)
                continue
            }
            return frame
        }
    }

    override fun close() {
        runCatching { activeChannel.close() }
    }
}
