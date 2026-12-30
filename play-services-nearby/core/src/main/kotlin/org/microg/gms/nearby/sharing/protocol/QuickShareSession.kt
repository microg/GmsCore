/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import okio.ByteString.Companion.toByteString
import org.microg.gms.nearby.sharing.proto.CertificateInfoFrame
import org.microg.gms.nearby.sharing.proto.ConnectionRequestFrame
import org.microg.gms.nearby.sharing.proto.ConnectionResponseFrame
import org.microg.gms.nearby.sharing.proto.DisconnectionFrame
import org.microg.gms.nearby.sharing.proto.FileMetadata
import org.microg.gms.nearby.sharing.proto.IntroductionFrame
import org.microg.gms.nearby.sharing.proto.OfflineFrame
import org.microg.gms.nearby.sharing.proto.OsInfo
import org.microg.gms.nearby.sharing.proto.PairedKeyEncryptionFrame
import org.microg.gms.nearby.sharing.proto.PairedKeyResultFrame
import org.microg.gms.nearby.sharing.proto.PayloadTransferFrame
import org.microg.gms.nearby.sharing.proto.PayloadTransferFrame.ControlMessage
import org.microg.gms.nearby.sharing.proto.PayloadTransferFrame.PacketType
import org.microg.gms.nearby.sharing.proto.PayloadTransferFrame.PayloadChunk
import org.microg.gms.nearby.sharing.proto.PayloadTransferFrame.PayloadHeader
import org.microg.gms.nearby.sharing.proto.SharingConnectionResponseFrame
import org.microg.gms.nearby.sharing.proto.SharingFrame
import org.microg.gms.nearby.sharing.proto.SharingOsType
import org.microg.gms.nearby.sharing.proto.SharingV1Frame
import org.microg.gms.nearby.sharing.proto.TextMetadata
import org.microg.gms.nearby.sharing.proto.UpgradeMedium
import org.microg.gms.nearby.sharing.proto.V1Frame
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

data class OutgoingFilePayload(
    val payloadId: Long,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val type: FileMetadata.Type = inferFileType(mimeType, fileName),
    val parentFolder: String? = null,
    val openStream: () -> InputStream,
) {
    companion object {
        fun inferFileType(mimeType: String, fileName: String): FileMetadata.Type {
            val lowerMime = mimeType.lowercase()
            return when {
                lowerMime.startsWith("image/") -> FileMetadata.Type.IMAGE
                lowerMime.startsWith("video/") -> FileMetadata.Type.VIDEO
                lowerMime.startsWith("audio/") -> FileMetadata.Type.AUDIO
                lowerMime == "application/vnd.android.package-archive" ||
                        fileName.lowercase().endsWith(".apk") -> FileMetadata.Type.ANDROID_APP
                else -> FileMetadata.Type.DOCUMENT
            }
        }
    }
}

data class OutgoingTextPayload(
    val payloadId: Long,
    val title: String,
    val text: String,
    val type: TextMetadata.Type = inferTextType(text),
) {
    val utf8Bytes: ByteArray = text.toByteArray(Charsets.UTF_8)

    companion object {
        fun inferTextType(text: String): TextMetadata.Type {
            val trimmed = text.trim()
            return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                TextMetadata.Type.URL
            } else {
                TextMetadata.Type.TEXT
            }
        }
    }
}

data class IncomingIntroductionOffer(
    val peerEndpointId: String,
    val peerDeviceName: String,
    val peerDeviceType: Int,
    val pinCode: String,
    val qrVerified: Boolean,
    val files: List<FileMetadata>,
    val texts: List<TextMetadata>,
    val totalBytes: Long,
)

interface IncomingFileSink : Closeable {
    val outputStream: OutputStream
    fun commit()
    fun abort()
}

interface IncomingPayloadSinkFactory {
    fun createFileSink(metadata: FileMetadata): IncomingFileSink
    fun onTextReceived(metadata: TextMetadata, text: String)
}

enum class SessionOutcomeStatus {
    COMPLETE,
    REJECTED,
    CANCELLED,
    TIMED_OUT,
    NOT_ENOUGH_SPACE,
    UNSUPPORTED_ATTACHMENT_TYPE,
    FAILED,
}

data class SessionOutcome(
    val status: SessionOutcomeStatus,
    val transferredBytes: Long,
    val totalBytes: Long,
    val pinCode: String? = null,
    val qrVerified: Boolean = false,
    val finalMedium: String? = null,
    val errorMessage: String? = null,
)

/**
 * Pure-JVM implementation of the end-to-end Quick Share (Nearby Connections + UKEY2 + Nearby Sharing)
 * state machine over any [PhysicalEndpointChannel], including mid-session Bandwidth Upgrade switching.
 */
object QuickShareSession {
    private val random = SecureRandom()

    fun runSender(
        initialPhysicalChannel: PhysicalEndpointChannel,
        localEndpointId: String,
        localEndpointInfo: EndpointInfo,
        files: List<OutgoingFilePayload>,
        texts: List<OutgoingTextPayload>,
        qrSenderKey: QrSenderKeyContext? = null,
        bwuProvider: BandwidthUpgradeMediumProvider? = null,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onPinReady: (pin: String, qrPreSigned: Boolean) -> Unit = { _, _ -> },
        onAwaitingReceiverAcceptance: () -> Unit = {},
        onMediumUpgraded: (mediumName: String) -> Unit = {},
        onProgress: (transferred: Long, total: Long) -> Unit = { _, _ -> },
    ): SessionOutcome {
        val totalBytes = files.sumOf { it.sizeBytes.coerceAtLeast(0L) } +
                texts.sumOf { it.utf8Bytes.size.toLong() }
        val channel = SwappableEncryptedChannel(initialPhysicalChannel)
        var pinCode: String? = null
        var qrVerified = false

        try {
            // 1. Plaintext OfflineFrame CONNECTION_REQUEST
            val advertisedMediums = bwuProvider?.supportedUpgradeMediums().orEmpty()
            channel.writeOfflineFrame(
                OfflineFrame(
                    version = OfflineFrame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.CONNECTION_REQUEST,
                        connection_request = ConnectionRequestFrame(
                            endpoint_id = localEndpointId,
                            endpoint_name = localEndpointInfo.deviceName ?: "Android",
                            endpoint_info = localEndpointInfo.encode().toByteString(),
                            nonce = random.nextInt() and 0x7FFFFFFF,
                            mediums = advertisedMediums,
                        )
                    )
                )
            )

            // 2. UKEY2 3-message handshake (raw length-prefixed frames)
            val ukeyClient = Ukey2ClientSession()
            channel.currentPhysicalChannel().writeRawPacket(ukeyClient.createClientInit())
            val serverInitBytes = channel.currentPhysicalChannel().readRawPacket()
            val (clientFinishBytes, handshake) = ukeyClient.processServerInitAndCreateClientFinish(serverInitBytes)
            channel.currentPhysicalChannel().writeRawPacket(clientFinishBytes)
            pinCode = handshake.pinCode

            // 3. Plaintext CONNECTION_RESPONSE exchange, then switch to D2D SecureMessage encryption
            val localConnResp = OfflineFrame(
                version = OfflineFrame.Version.V1,
                v1 = V1Frame(
                    type = V1Frame.FrameType.CONNECTION_RESPONSE,
                    connection_response = ConnectionResponseFrame(
                        status = 0,
                        response = ConnectionResponseFrame.ResponseStatus.ACCEPT,
                        os_info = OsInfo(type = OsInfo.OsType.ANDROID),
                    )
                )
            )
            channel.writeOfflineFrame(localConnResp)
            val peerConnResp = channel.readNextOfflineFrame()
            val peerStatus = peerConnResp.v1?.connection_response?.response
            if (peerStatus == ConnectionResponseFrame.ResponseStatus.REJECT) {
                return SessionOutcome(SessionOutcomeStatus.REJECTED, 0L, totalBytes, pinCode = pinCode)
            }

            channel.enableEncryption(handshake.secureContext)

            val bwuHandler: (OfflineFrame) -> Unit = { bwuOffline ->
                val bwu = bwuOffline.v1?.bandwidth_upgrade_negotiation
                if (bwu != null && bwuProvider != null) {
                    val upgraded = BandwidthUpgradeCoordinator.handleUpgradePathAvailableAsSender(
                        localChannel = channel,
                        localEndpointId = localEndpointId,
                        bwuFrame = bwu,
                        provider = bwuProvider,
                    )
                    if (upgraded != null) {
                        onMediumUpgraded(upgraded)
                    }
                }
            }

            // 4. PairedKeyEncryptionFrame + PairedKeyResultFrame (with optional QR ECDSA P1363 signature)
            val randomSig = ByteArray(72).also { random.nextBytes(it) }
            val randomHash = ByteArray(6).also { random.nextBytes(it) }
            val qrSignature = qrSenderKey?.signAuthStringP1363(handshake.authString)
            onPinReady(pinCode, qrSignature != null)

            writeSharingFrame(
                channel = channel,
                controlPayloadId = nextPayloadId(),
                sharingV1 = SharingV1Frame(
                    type = SharingV1Frame.FrameType.PAIRED_KEY_ENCRYPTION,
                    paired_key_encryption = PairedKeyEncryptionFrame(
                        signed_data = randomSig.toByteString(),
                        secret_id_hash = randomHash.toByteString(),
                        qr_code_handshake_data = qrSignature?.toByteString(),
                    )
                )
            )

            val peerPairedFrame = readNextSharingFrame(channel, bwuHandler)
            if (peerPairedFrame.type == SharingV1Frame.FrameType.CANCEL) {
                return SessionOutcome(SessionOutcomeStatus.CANCELLED, 0L, totalBytes, pinCode = pinCode)
            }

            writeSharingFrame(
                channel = channel,
                controlPayloadId = nextPayloadId(),
                sharingV1 = SharingV1Frame(
                    type = SharingV1Frame.FrameType.PAIRED_KEY_RESULT,
                    paired_key_result = PairedKeyResultFrame(
                        status = PairedKeyResultFrame.Status.UNABLE,
                        os_type = SharingOsType.ANDROID,
                    )
                )
            )

            val peerResultFrame = readNextSharingFrame(channel, bwuHandler)
            when (peerResultFrame.type) {
                SharingV1Frame.FrameType.CANCEL ->
                    return SessionOutcome(SessionOutcomeStatus.CANCELLED, 0L, totalBytes, pinCode = pinCode)
                SharingV1Frame.FrameType.PAIRED_KEY_RESULT -> {
                    qrVerified = peerResultFrame.paired_key_result?.status == PairedKeyResultFrame.Status.SUCCESS
                }
                SharingV1Frame.FrameType.CERTIFICATE_INFO -> {
                    // Drain optional CertificateInfoFrame then read PairedKeyResult
                    val next = readNextSharingFrame(channel, bwuHandler)
                    qrVerified = next.paired_key_result?.status == PairedKeyResultFrame.Status.SUCCESS
                }
                else -> Unit
            }

            // 5. IntroductionFrame describing all files and text payloads
            val intro = IntroductionFrame(
                file_metadata = files.mapIndexed { index, f ->
                    FileMetadata(
                        name = SafeFileNaming.sanitizeFileName(f.fileName),
                        type = f.type,
                        payload_id = f.payloadId,
                        size = f.sizeBytes,
                        mime_type = f.mimeType,
                        id = (index + 1).toLong(),
                        parent_folder = SafeFileNaming.sanitizeRelativeParentFolder(f.parentFolder),
                    )
                },
                text_metadata = texts.mapIndexed { index, t ->
                    TextMetadata(
                        text_title = t.title.take(80),
                        type = t.type,
                        payload_id = t.payloadId,
                        size = t.utf8Bytes.size.toLong(),
                        id = (files.size + index + 1).toLong(),
                    )
                },
            )
            writeSharingFrame(
                channel = channel,
                controlPayloadId = nextPayloadId(),
                sharingV1 = SharingV1Frame(
                    type = SharingV1Frame.FrameType.INTRODUCTION,
                    introduction = intro,
                )
            )
            onAwaitingReceiverAcceptance()

            // 6. Await receiver's SharingConnectionResponseFrame (BWU frames may arrive while waiting or right after!)
            var responseFrame = readNextSharingFrame(channel, bwuHandler)
            while (responseFrame.type == SharingV1Frame.FrameType.CERTIFICATE_INFO ||
                responseFrame.type == SharingV1Frame.FrameType.PROGRESS_UPDATE
            ) {
                responseFrame = readNextSharingFrame(channel, bwuHandler)
            }
            if (cancelled.get()) {
                sendCancelAndDisconnect(channel)
                return SessionOutcome(SessionOutcomeStatus.CANCELLED, 0L, totalBytes, pinCode, qrVerified)
            }
            if (responseFrame.type == SharingV1Frame.FrameType.CANCEL) {
                return SessionOutcome(SessionOutcomeStatus.CANCELLED, 0L, totalBytes, pinCode, qrVerified)
            }
            when (responseFrame.connection_response?.status) {
                SharingConnectionResponseFrame.Status.ACCEPT -> Unit
                SharingConnectionResponseFrame.Status.REJECT ->
                    return SessionOutcome(SessionOutcomeStatus.REJECTED, 0L, totalBytes, pinCode, qrVerified)
                SharingConnectionResponseFrame.Status.TIMED_OUT ->
                    return SessionOutcome(SessionOutcomeStatus.TIMED_OUT, 0L, totalBytes, pinCode, qrVerified)
                SharingConnectionResponseFrame.Status.NOT_ENOUGH_SPACE ->
                    return SessionOutcome(SessionOutcomeStatus.NOT_ENOUGH_SPACE, 0L, totalBytes, pinCode, qrVerified)
                SharingConnectionResponseFrame.Status.UNSUPPORTED_ATTACHMENT_TYPE ->
                    return SessionOutcome(
                        SessionOutcomeStatus.UNSUPPORTED_ATTACHMENT_TYPE,
                        0L,
                        totalBytes,
                        pinCode,
                        qrVerified
                    )
                else ->
                    return SessionOutcome(SessionOutcomeStatus.FAILED, 0L, totalBytes, pinCode, qrVerified)
            }

            // 7. Stream all text and file payloads (checking if receiver sends an initial BWU right after ACCEPT)
            var transferred = 0L
            onProgress(0L, totalBytes)

            for (text in texts) {
                if (cancelled.get()) {
                    sendCancelAndDisconnect(channel)
                    return SessionOutcome(SessionOutcomeStatus.CANCELLED, transferred, totalBytes, pinCode, qrVerified)
                }
                transferred = streamInputPayload(
                    channel = channel,
                    payloadId = text.payloadId,
                    payloadType = PayloadHeader.PayloadType.BYTES,
                    totalSize = text.utf8Bytes.size.toLong(),
                    fileName = null,
                    parentFolder = null,
                    input = ByteArrayInputStream(text.utf8Bytes),
                    startingTransferred = transferred,
                    grandTotal = totalBytes,
                    cancelled = cancelled,
                    onProgress = onProgress,
                )
            }

            for (file in files) {
                if (cancelled.get()) {
                    sendCancelAndDisconnect(channel)
                    return SessionOutcome(SessionOutcomeStatus.CANCELLED, transferred, totalBytes, pinCode, qrVerified)
                }
                file.openStream().use { input ->
                    transferred = streamInputPayload(
                        channel = channel,
                        payloadId = file.payloadId,
                        payloadType = PayloadHeader.PayloadType.FILE,
                        totalSize = file.sizeBytes,
                        fileName = SafeFileNaming.sanitizeFileName(file.fileName),
                        parentFolder = SafeFileNaming.sanitizeRelativeParentFolder(file.parentFolder),
                        input = input,
                        startingTransferred = transferred,
                        grandTotal = totalBytes,
                        cancelled = cancelled,
                        onProgress = onProgress,
                    )
                }
            }

            // Clean DISCONNECTION frame
            runCatching {
                channel.writeOfflineFrame(
                    OfflineFrame(
                        version = OfflineFrame.Version.V1,
                        v1 = V1Frame(
                            type = V1Frame.FrameType.DISCONNECTION,
                            disconnection = DisconnectionFrame(request_safe_to_disconnect = true),
                        )
                    )
                )
            }

            return SessionOutcome(
                status = SessionOutcomeStatus.COMPLETE,
                transferredBytes = transferred,
                totalBytes = totalBytes,
                pinCode = pinCode,
                qrVerified = qrVerified,
                finalMedium = channel.currentMediumName,
            )
        } catch (e: Exception) {
            return if (cancelled.get()) {
                SessionOutcome(SessionOutcomeStatus.CANCELLED, 0L, totalBytes, pinCode, qrVerified)
            } else {
                SessionOutcome(
                    status = SessionOutcomeStatus.FAILED,
                    transferredBytes = 0L,
                    totalBytes = totalBytes,
                    pinCode = pinCode,
                    qrVerified = qrVerified,
                    finalMedium = channel.currentMediumName,
                    errorMessage = e.message,
                )
            }
        } finally {
            channel.close()
        }
    }

    fun runReceiver(
        initialPhysicalChannel: PhysicalEndpointChannel,
        sinkFactory: IncomingPayloadSinkFactory,
        qrReceiverKey: QrReceiverKeyContext? = null,
        bwuProvider: BandwidthUpgradeMediumProvider? = null,
        preferBandwidthUpgrade: Boolean = true,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        confirmIncomingOffer: (IncomingIntroductionOffer) -> Boolean,
        onMediumUpgraded: (mediumName: String) -> Unit = {},
        onProgress: (transferred: Long, total: Long) -> Unit = { _, _ -> },
    ): SessionOutcome {
        val channel = SwappableEncryptedChannel(initialPhysicalChannel)
        val openFileSinks = LinkedHashMap<Long, IncomingFileSink>()
        val committedSinks = HashSet<Long>()
        var pinCode: String? = null
        var qrVerified = false
        var totalBytes = 0L
        var transferred = 0L

        try {
            // 1. Read plaintext CONNECTION_REQUEST
            val connReqFrame = channel.readNextOfflineFrame()
            val connReq = connReqFrame.v1?.connection_request
                ?: throw IOException("Expected CONNECTION_REQUEST frame")
            val peerEndpointId = connReq.endpoint_id ?: ""
            val peerInfo = connReq.endpoint_info?.toByteArray()?.let { EndpointInfo.decode(it) }
            val peerName = peerInfo?.deviceName?.takeIf { it.isNotBlank() }
                ?: connReq.endpoint_name?.takeIf { it.isNotBlank() }
                ?: "Nearby device"
            val peerDeviceType = peerInfo?.deviceType ?: 0
            val peerMediums = connReq.mediums

            // 2. UKEY2 Server 3-message handshake
            val ukeyServer = Ukey2ServerSession()
            val clientInitBytes = channel.currentPhysicalChannel().readRawPacket()
            val serverInitBytes = ukeyServer.processClientInitAndCreateServerInit(clientInitBytes)
            channel.currentPhysicalChannel().writeRawPacket(serverInitBytes)
            val clientFinishBytes = channel.currentPhysicalChannel().readRawPacket()
            val handshake = ukeyServer.processClientFinish(clientFinishBytes)
            pinCode = handshake.pinCode

            // 3. Plaintext CONNECTION_RESPONSE exchange, then switch to D2D SecureMessage encryption
            val peerConnResp = channel.readNextOfflineFrame()
            if (peerConnResp.v1?.connection_response?.response == ConnectionResponseFrame.ResponseStatus.REJECT) {
                return SessionOutcome(SessionOutcomeStatus.REJECTED, 0L, 0L, pinCode = pinCode)
            }
            channel.writeOfflineFrame(
                OfflineFrame(
                    version = OfflineFrame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.CONNECTION_RESPONSE,
                        connection_response = ConnectionResponseFrame(
                            status = 0,
                            response = ConnectionResponseFrame.ResponseStatus.ACCEPT,
                            os_info = OsInfo(type = OsInfo.OsType.ANDROID),
                        )
                    )
                )
            )

            channel.enableEncryption(handshake.secureContext)

            // 4. PairedKeyEncryptionFrame + PairedKeyResultFrame
            val peerPaired = readNextSharingFrame(channel)
            if (peerPaired.type == SharingV1Frame.FrameType.CANCEL) {
                return SessionOutcome(SessionOutcomeStatus.CANCELLED, 0L, 0L, pinCode = pinCode)
            }
            val qrSig = peerPaired.paired_key_encryption?.qr_code_handshake_data?.toByteArray()
            qrVerified = qrReceiverKey != null &&
                    qrReceiverKey.verifyAuthStringSignatureP1363(handshake.authString, qrSig)

            val randomSig = ByteArray(72).also { random.nextBytes(it) }
            val randomHash = ByteArray(6).also { random.nextBytes(it) }
            writeSharingFrame(
                channel = channel,
                controlPayloadId = nextPayloadId(),
                sharingV1 = SharingV1Frame(
                    type = SharingV1Frame.FrameType.PAIRED_KEY_ENCRYPTION,
                    paired_key_encryption = PairedKeyEncryptionFrame(
                        signed_data = randomSig.toByteString(),
                        secret_id_hash = randomHash.toByteString(),
                    )
                )
            )

            val peerKeyRes = readNextSharingFrame(channel)
            if (peerKeyRes.type == SharingV1Frame.FrameType.CANCEL) {
                return SessionOutcome(SessionOutcomeStatus.CANCELLED, 0L, 0L, pinCode = pinCode)
            }

            writeSharingFrame(
                channel = channel,
                controlPayloadId = nextPayloadId(),
                sharingV1 = SharingV1Frame(
                    type = SharingV1Frame.FrameType.PAIRED_KEY_RESULT,
                    paired_key_result = PairedKeyResultFrame(
                        status = if (qrVerified) PairedKeyResultFrame.Status.SUCCESS else PairedKeyResultFrame.Status.UNABLE,
                        os_type = SharingOsType.ANDROID,
                    )
                )
            )

            // 5. Read IntroductionFrame
            var introFrame = readNextSharingFrame(channel)
            while (introFrame.type == SharingV1Frame.FrameType.CERTIFICATE_INFO) {
                introFrame = readNextSharingFrame(channel)
            }
            if (introFrame.type == SharingV1Frame.FrameType.CANCEL) {
                return SessionOutcome(SessionOutcomeStatus.CANCELLED, 0L, 0L, pinCode, qrVerified)
            }
            val intro = introFrame.introduction
                ?: throw IOException("Expected INTRODUCTION frame, got ${introFrame.type}")

            val filesById = LinkedHashMap<Long, FileMetadata>()
            for (f in intro.file_metadata) {
                val pid = f.payload_id ?: continue
                filesById[pid] = f
                totalBytes += (f.size ?: 0L).coerceAtLeast(0L)
            }
            val textsById = LinkedHashMap<Long, TextMetadata>()
            for (t in intro.text_metadata) {
                val pid = t.payload_id ?: continue
                textsById[pid] = t
                totalBytes += (t.size ?: 0L).coerceAtLeast(0L)
            }

            if (filesById.isEmpty() && textsById.isEmpty()) {
                writeSharingResponse(channel, SharingConnectionResponseFrame.Status.UNSUPPORTED_ATTACHMENT_TYPE)
                return SessionOutcome(
                    SessionOutcomeStatus.UNSUPPORTED_ATTACHMENT_TYPE,
                    0L,
                    0L,
                    pinCode,
                    qrVerified
                )
            }

            // 6. Confirm with user (or auto-accept when QR key signature verified!)
            val accepted = if (qrVerified) {
                true
            } else {
                confirmIncomingOffer(
                    IncomingIntroductionOffer(
                        peerEndpointId = peerEndpointId,
                        peerDeviceName = peerName,
                        peerDeviceType = peerDeviceType,
                        pinCode = pinCode,
                        qrVerified = false,
                        files = intro.file_metadata,
                        texts = intro.text_metadata,
                        totalBytes = totalBytes,
                    )
                )
            }

            if (!accepted || cancelled.get()) {
                writeSharingResponse(channel, SharingConnectionResponseFrame.Status.REJECT)
                return SessionOutcome(SessionOutcomeStatus.REJECTED, 0L, totalBytes, pinCode, qrVerified)
            }

            // 7. If connected over Bluetooth RFCOMM and transfer warrants high speed, upgrade BEFORE sending ACCEPT
            // so the sender switches cleanly inside readNextSharingFrame(bwuHandler) before streaming file chunks.
            if (preferBandwidthUpgrade &&
                bwuProvider != null &&
                channel.currentMediumName == "BLUETOOTH" &&
                peerMediums.isNotEmpty() &&
                totalBytes >= QuickShareConstants.BWU_MIN_TOTAL_BYTES
            ) {
                val upgraded = BandwidthUpgradeCoordinator.hostAndSwitchAsReceiver(
                    localChannel = channel,
                    expectedPeerEndpointId = peerEndpointId,
                    preferredMediums = peerMediums,
                    provider = bwuProvider,
                )
                if (upgraded != null) {
                    onMediumUpgraded(upgraded)
                }
            }

            writeSharingResponse(channel, SharingConnectionResponseFrame.Status.ACCEPT)
            onProgress(0L, totalBytes)

            // 8. Receive all file and text payloads
            val expectedIds = HashSet<Long>().apply {
                addAll(filesById.keys)
                addAll(textsById.keys)
            }
            val completedIds = HashSet<Long>()
            val textBuffers = HashMap<Long, ByteArrayOutputStream>()
            val fileBytesReceived = HashMap<Long, Long>()

            while (completedIds.size < expectedIds.size) {
                if (cancelled.get()) {
                    sendCancelAndDisconnect(channel)
                    abortUncommitted(openFileSinks, committedSinks)
                    return SessionOutcome(SessionOutcomeStatus.CANCELLED, transferred, totalBytes, pinCode, qrVerified)
                }

                val offline = channel.readNextOfflineFrame()
                val v1 = offline.v1 ?: continue
                when (v1.type) {
                    V1Frame.FrameType.DISCONNECTION -> {
                        if (completedIds.size < expectedIds.size) {
                            throw IOException("Peer disconnected before completing all payloads")
                        }
                    }
                    V1Frame.FrameType.PAYLOAD_TRANSFER -> {
                        val pt = v1.payload_transfer ?: continue
                        val pid = pt.payload_header?.id ?: continue

                        if (pt.packet_type == PacketType.CONTROL) {
                            val ev = pt.control_message?.event
                            if (ev == ControlMessage.EventType.PAYLOAD_CANCELED ||
                                ev == ControlMessage.EventType.PAYLOAD_ERROR
                            ) {
                                abortUncommitted(openFileSinks, committedSinks)
                                return SessionOutcome(
                                    SessionOutcomeStatus.CANCELLED,
                                    transferred,
                                    totalBytes,
                                    pinCode,
                                    qrVerified
                                )
                            }
                            continue
                        }

                        if (pt.packet_type != PacketType.DATA) continue
                        val chunk = pt.payload_chunk ?: continue
                        val bodyBytes = chunk.body?.toByteArray() ?: ByteArray(0)
                        val isLast = ((chunk.flags ?: 0) and PayloadChunk.Flags.LAST_CHUNK.value) != 0

                        if (!expectedIds.contains(pid)) {
                            // Could be an encrypted SharingFrame control message (e.g. CANCEL)
                            if (pt.payload_header?.type == PayloadHeader.PayloadType.BYTES && bodyBytes.isNotEmpty()) {
                                val maybeControl = runCatching { SharingFrame.ADAPTER.decode(bodyBytes).v1 }.getOrNull()
                                if (maybeControl?.type == SharingV1Frame.FrameType.CANCEL) {
                                    abortUncommitted(openFileSinks, committedSinks)
                                    return SessionOutcome(
                                        SessionOutcomeStatus.CANCELLED,
                                        transferred,
                                        totalBytes,
                                        pinCode,
                                        qrVerified
                                    )
                                }
                            }
                            continue
                        }

                        val fileMeta = filesById[pid]
                        if (fileMeta != null) {
                            val sink = openFileSinks.getOrPut(pid) { sinkFactory.createFileSink(fileMeta) }
                            if (bodyBytes.isNotEmpty()) {
                                sink.outputStream.write(bodyBytes)
                                transferred += bodyBytes.size
                                fileBytesReceived[pid] = (fileBytesReceived[pid] ?: 0L) + bodyBytes.size
                                onProgress(transferred, totalBytes)
                            }
                            val expectedFileSize = fileMeta.size ?: -1L
                            val gotSoFar = fileBytesReceived[pid] ?: 0L
                            if (isLast || (expectedFileSize == 0L)) {
                                if (expectedFileSize > 0L && gotSoFar != expectedFileSize) {
                                    throw IOException("Truncated file payload $pid: got $gotSoFar of $expectedFileSize")
                                }
                                sink.outputStream.flush()
                                sink.commit()
                                committedSinks.add(pid)
                                completedIds.add(pid)
                            }
                        } else {
                            val textMeta = textsById[pid] ?: continue
                            val buf = textBuffers.getOrPut(pid) { ByteArrayOutputStream() }
                            if (bodyBytes.isNotEmpty()) {
                                buf.write(bodyBytes)
                                transferred += bodyBytes.size
                                onProgress(transferred, totalBytes)
                            }
                            if (isLast) {
                                sinkFactory.onTextReceived(textMeta, String(buf.toByteArray(), Charsets.UTF_8))
                                completedIds.add(pid)
                            }
                        }
                    }
                    else -> Unit
                }
            }

            return SessionOutcome(
                status = SessionOutcomeStatus.COMPLETE,
                transferredBytes = transferred,
                totalBytes = totalBytes,
                pinCode = pinCode,
                qrVerified = qrVerified,
                finalMedium = channel.currentMediumName,
            )
        } catch (e: Exception) {
            abortUncommitted(openFileSinks, committedSinks)
            return if (cancelled.get()) {
                SessionOutcome(SessionOutcomeStatus.CANCELLED, transferred, totalBytes, pinCode, qrVerified)
            } else {
                SessionOutcome(
                    status = SessionOutcomeStatus.FAILED,
                    transferredBytes = transferred,
                    totalBytes = totalBytes,
                    pinCode = pinCode,
                    qrVerified = qrVerified,
                    finalMedium = channel.currentMediumName,
                    errorMessage = e.message,
                )
            }
        } finally {
            for ((_, sink) in openFileSinks) {
                runCatching { sink.close() }
            }
            channel.close()
        }
    }

    private fun abortUncommitted(
        openFileSinks: Map<Long, IncomingFileSink>,
        committedSinks: Set<Long>,
    ) {
        for ((pid, sink) in openFileSinks) {
            if (!committedSinks.contains(pid)) {
                runCatching { sink.abort() }
            }
        }
    }

    private fun streamInputPayload(
        channel: SwappableEncryptedChannel,
        payloadId: Long,
        payloadType: PayloadHeader.PayloadType,
        totalSize: Long,
        fileName: String?,
        parentFolder: String?,
        input: InputStream,
        startingTransferred: Long,
        grandTotal: Long,
        cancelled: AtomicBoolean,
        onProgress: (Long, Long) -> Unit,
    ): Long {
        val header = PayloadHeader(
            id = payloadId,
            type = payloadType,
            total_size = totalSize,
            file_name = fileName,
            parent_folder = parentFolder,
        )
        val buffer = ByteArray(QuickShareConstants.DEFAULT_FILE_CHUNK_SIZE)
        var offset = 0L
        var transferred = startingTransferred

        while (true) {
            if (cancelled.get()) {
                channel.writeOfflineFrame(
                    OfflineFrame(
                        version = OfflineFrame.Version.V1,
                        v1 = V1Frame(
                            type = V1Frame.FrameType.PAYLOAD_TRANSFER,
                            payload_transfer = PayloadTransferFrame(
                                packet_type = PacketType.CONTROL,
                                payload_header = header,
                                control_message = ControlMessage(
                                    event = ControlMessage.EventType.PAYLOAD_CANCELED,
                                    offset = offset,
                                )
                            )
                        )
                    )
                )
                return transferred
            }

            val read = input.read(buffer)
            if (read <= 0) break
            val chunkBytes = if (read == buffer.size) buffer else buffer.copyOf(read)
            channel.writeOfflineFrame(
                OfflineFrame(
                    version = OfflineFrame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.PAYLOAD_TRANSFER,
                        payload_transfer = PayloadTransferFrame(
                            packet_type = PacketType.DATA,
                            payload_header = header,
                            payload_chunk = PayloadChunk(
                                flags = 0,
                                offset = offset,
                                body = chunkBytes.toByteString(),
                            )
                        )
                    )
                )
            )
            offset += read
            transferred += read
            onProgress(transferred, grandTotal)
        }

        // Terminal LAST_CHUNK marker frame
        channel.writeOfflineFrame(
            OfflineFrame(
                version = OfflineFrame.Version.V1,
                v1 = V1Frame(
                    type = V1Frame.FrameType.PAYLOAD_TRANSFER,
                    payload_transfer = PayloadTransferFrame(
                        packet_type = PacketType.DATA,
                        payload_header = header,
                        payload_chunk = PayloadChunk(
                            flags = PayloadChunk.Flags.LAST_CHUNK.value,
                            offset = offset,
                            body = ByteArray(0).toByteString(),
                        )
                    )
                )
            )
        )
        return transferred
    }

    private fun writeSharingResponse(
        channel: SwappableEncryptedChannel,
        status: SharingConnectionResponseFrame.Status,
    ) {
        writeSharingFrame(
            channel = channel,
            controlPayloadId = nextPayloadId(),
            sharingV1 = SharingV1Frame(
                type = SharingV1Frame.FrameType.RESPONSE,
                connection_response = SharingConnectionResponseFrame(status = status),
            )
        )
    }

    private fun sendCancelAndDisconnect(channel: SwappableEncryptedChannel) {
        runCatching {
            writeSharingFrame(
                channel = channel,
                controlPayloadId = nextPayloadId(),
                sharingV1 = SharingV1Frame(type = SharingV1Frame.FrameType.CANCEL),
            )
            channel.writeOfflineFrame(
                OfflineFrame(
                    version = OfflineFrame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.DISCONNECTION,
                        disconnection = DisconnectionFrame(request_safe_to_disconnect = true),
                    )
                )
            )
        }
    }

    private fun writeSharingFrame(
        channel: SwappableEncryptedChannel,
        controlPayloadId: Long,
        sharingV1: SharingV1Frame,
    ) {
        val bytes = SharingFrame.ADAPTER.encode(
            SharingFrame(
                version = SharingFrame.Version.V1,
                v1 = sharingV1,
            )
        )
        val header = PayloadHeader(
            id = controlPayloadId,
            type = PayloadHeader.PayloadType.BYTES,
            total_size = bytes.size.toLong(),
        )
        // Single DATA chunk + LAST_CHUNK marker (matches official Nearby Connections BYTES payload wire framing)
        channel.writeOfflineFrame(
            OfflineFrame(
                version = OfflineFrame.Version.V1,
                v1 = V1Frame(
                    type = V1Frame.FrameType.PAYLOAD_TRANSFER,
                    payload_transfer = PayloadTransferFrame(
                        packet_type = PacketType.DATA,
                        payload_header = header,
                        payload_chunk = PayloadChunk(
                            flags = 0,
                            offset = 0L,
                            body = bytes.toByteString(),
                        )
                    )
                )
            )
        )
        channel.writeOfflineFrame(
            OfflineFrame(
                version = OfflineFrame.Version.V1,
                v1 = V1Frame(
                    type = V1Frame.FrameType.PAYLOAD_TRANSFER,
                    payload_transfer = PayloadTransferFrame(
                        packet_type = PacketType.DATA,
                        payload_header = header,
                        payload_chunk = PayloadChunk(
                            flags = PayloadChunk.Flags.LAST_CHUNK.value,
                            offset = bytes.size.toLong(),
                            body = ByteArray(0).toByteString(),
                        )
                    )
                )
            )
        )
    }

    private fun readNextSharingFrame(
        channel: SwappableEncryptedChannel,
        onBandwidthUpgradeFrame: ((OfflineFrame) -> Unit)? = null,
    ): SharingV1Frame {
        val buffers = HashMap<Long, ByteArrayOutputStream>()
        while (true) {
            val offline = channel.readNextOfflineFrame(onBandwidthUpgradeFrame)
            val v1 = offline.v1 ?: continue
            if (v1.type == V1Frame.FrameType.DISCONNECTION) {
                throw IOException("Peer sent DISCONNECTION while awaiting SharingFrame")
            }
            if (v1.type != V1Frame.FrameType.PAYLOAD_TRANSFER) continue
            val pt = v1.payload_transfer ?: continue
            if (pt.packet_type != PacketType.DATA) continue
            val header = pt.payload_header ?: continue
            if (header.type != PayloadHeader.PayloadType.BYTES) continue
            val pid = header.id ?: continue
            val chunk = pt.payload_chunk ?: continue
            val buf = buffers.getOrPut(pid) { ByteArrayOutputStream() }
            val body = chunk.body?.toByteArray()
            if (body != null && body.isNotEmpty()) {
                buf.write(body)
            }
            val isLast = ((chunk.flags ?: 0) and PayloadChunk.Flags.LAST_CHUNK.value) != 0
            val total = header.total_size ?: -1L
            if (isLast || (total > 0L && buf.size().toLong() >= total && (chunk.flags == null))) {
                val assembled = buf.toByteArray()
                buffers.remove(pid)
                if (assembled.isEmpty()) continue
                val sharing = SharingFrame.ADAPTER.decode(assembled)
                val sv1 = sharing.v1
                if (sv1 != null) return sv1
            }
        }
    }

    private fun nextPayloadId(): Long {
        var id = random.nextLong()
        if (id == Long.MIN_VALUE) id = 1L
        return kotlin.math.abs(id).coerceAtLeast(1L)
    }
}
