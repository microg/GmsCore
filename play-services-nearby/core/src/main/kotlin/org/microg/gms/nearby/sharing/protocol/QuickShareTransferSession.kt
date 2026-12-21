/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import okio.ByteString.Companion.toByteString
import org.microg.gms.nearby.proto.connections.ConnectionRequestFrame
import org.microg.gms.nearby.proto.connections.ConnectionResponseFrame as NcConnectionResponseFrame
import org.microg.gms.nearby.proto.connections.DisconnectionFrame
import org.microg.gms.nearby.proto.connections.KeepAliveFrame
import org.microg.gms.nearby.proto.connections.OfflineFrame
import org.microg.gms.nearby.proto.connections.OsInfo
import org.microg.gms.nearby.proto.connections.PayloadTransferFrame
import org.microg.gms.nearby.proto.connections.V1Frame as NcV1Frame
import org.microg.gms.nearby.proto.sharing.ConnectionResponseFrame
import org.microg.gms.nearby.proto.sharing.FileMetadata
import org.microg.gms.nearby.proto.sharing.Frame
import org.microg.gms.nearby.proto.sharing.IntroductionFrame
import org.microg.gms.nearby.proto.sharing.OSType
import org.microg.gms.nearby.proto.sharing.PairedKeyEncryptionFrame
import org.microg.gms.nearby.proto.sharing.PairedKeyResultFrame
import org.microg.gms.nearby.proto.sharing.TextMetadata
import org.microg.gms.nearby.proto.sharing.V1Frame
import org.microg.gms.nearby.proto.sharing.WifiCredentials
import org.microg.gms.nearby.proto.sharing.WifiCredentialsMetadata
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.PrivateKey
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

sealed class OutgoingAttachment {
    abstract val payloadId: Long
    abstract val size: Long

    data class FileAttachment(
        override val payloadId: Long,
        val fileName: String,
        val mimeType: String = "application/octet-stream",
        override val size: Long,
        val parentFolder: String? = null,
        val fileType: FileMetadata.Type = classifyFileType(mimeType),
        val openStream: () -> InputStream
    ) : OutgoingAttachment()

    data class TextAttachment(
        override val payloadId: Long,
        val textTitle: String,
        val textBody: String,
        val textType: TextMetadata.Type = TextMetadata.Type.TEXT
    ) : OutgoingAttachment() {
        val bodyBytes: ByteArray = textBody.toByteArray(Charsets.UTF_8)
        override val size: Long = bodyBytes.size.toLong()
    }

    data class WifiAttachment(
        override val payloadId: Long,
        val ssid: String,
        val securityType: WifiCredentialsMetadata.SecurityType,
        val password: String = "",
        val hiddenSsid: Boolean = false
    ) : OutgoingAttachment() {
        val credentialBytes: ByteArray = WifiCredentials(
            password = password,
            hidden_ssid = hiddenSsid
        ).encode()
        override val size: Long = credentialBytes.size.toLong()
    }

    companion object {
        fun classifyFileType(mimeType: String): FileMetadata.Type = when {
            mimeType.startsWith("image/") -> FileMetadata.Type.IMAGE
            mimeType.startsWith("video/") -> FileMetadata.Type.VIDEO
            mimeType.startsWith("audio/") -> FileMetadata.Type.AUDIO
            mimeType == "application/vnd.android.package-archive" -> FileMetadata.Type.ANDROID_APP
            mimeType == "text/x-vcard" || mimeType == "text/vcard" -> FileMetadata.Type.CONTACT_CARD
            else -> FileMetadata.Type.DOCUMENT
        }
    }
}

data class IncomingFileMeta(
    val payloadId: Long,
    val fileName: String,
    val mimeType: String,
    val size: Long,
    val parentFolder: String?
)

data class IncomingTextMeta(
    val payloadId: Long,
    val title: String,
    val size: Long,
    val textType: TextMetadata.Type
)

data class IncomingWifiMeta(
    val payloadId: Long,
    val ssid: String,
    val securityType: WifiCredentialsMetadata.SecurityType
)

data class IncomingIntroduction(
    val peerEndpointId: String,
    val peerName: String,
    val peerDeviceType: PeerDeviceType,
    val pinCode: String,
    val qrVerified: Boolean,
    val files: List<IncomingFileMeta>,
    val texts: List<IncomingTextMeta>,
    val wifiCredentials: List<IncomingWifiMeta>
) {
    val totalBytes: Long
        get() = files.sumOf { it.size } + texts.sumOf { it.size }
}

data class ReceivedTextContent(
    val title: String,
    val text: String,
    val type: TextMetadata.Type
)

data class ReceivedWifiContent(
    val ssid: String,
    val securityType: WifiCredentialsMetadata.SecurityType,
    val password: String,
    val hiddenSsid: Boolean
)

/**
 * Clean-room bidirectional Quick Share transfer protocol runner over any reliable byte stream.
 * Works identically in JVM unit tests and over Android TCP/Wi-Fi Direct/RFCOMM sockets.
 */
object QuickShareProtocolSession {

    interface SenderCallbacks {
        fun onPinGenerated(pinCode: String) {}
        fun onWaitingForPeerAcceptance() {}
        fun onProgress(bytesTransferred: Long, totalBytes: Long) {}
    }

    interface ReceiverCallbacks<TFileHandle> {
        /**
         * Called once the encrypted introduction arrives. Return [ConnectionResponseFrame.Status.ACCEPT]
         * to begin receiving payload chunks, or REJECT / NOT_ENOUGH_SPACE / TIMED_OUT to decline.
         */
        fun onIntroduction(introduction: IncomingIntroduction): ConnectionResponseFrame.Status
        fun openFileSink(fileMeta: IncomingFileMeta): Pair<TFileHandle, OutputStream>
        fun onFileAborted(handle: TFileHandle) {}
        fun onFileCompleted(handle: TFileHandle, fileMeta: IncomingFileMeta) {}
        fun onTextReceived(text: ReceivedTextContent) {}
        fun onWifiReceived(wifi: ReceivedWifiContent) {}
        fun onProgress(bytesReceived: Long, totalBytes: Long) {}
    }

    class TransferRejectedException(val status: ConnectionResponseFrame.Status) :
        IOException("Peer declined transfer with status $status")

    fun send(
        input: InputStream,
        output: OutputStream,
        localEndpointId: String,
        localEndpointInfo: QuickShareEndpointInfo,
        attachments: List<OutgoingAttachment>,
        qrPrivateKey: PrivateKey? = null,
        callbacks: SenderCallbacks = object : SenderCallbacks {},
        random: SecureRandom = SecureRandom(),
        cancelled: AtomicBoolean = AtomicBoolean(false)
    ) {
        require(attachments.isNotEmpty()) { "At least one attachment is required" }

        // 1. Nearby Connections ConnectionRequest + UKEY2 handshake (unencrypted phase)
        val connReq = OfflineFrame(
            version = OfflineFrame.Version.V1,
            v1 = NcV1Frame(
                type = NcV1Frame.FrameType.CONNECTION_REQUEST,
                connection_request = ConnectionRequestFrame(
                    endpoint_id = localEndpointId,
                    endpoint_name = localEndpointInfo.deviceName ?: "",
                    nonce = random.nextInt(),
                    mediums = listOf(
                        ConnectionRequestFrame.Medium.WIFI_LAN,
                        ConnectionRequestFrame.Medium.WIFI_DIRECT,
                        ConnectionRequestFrame.Medium.BLUETOOTH
                    ),
                    endpoint_info = localEndpointInfo.encode().toByteString(),
                    keep_alive_interval_millis = QuickShareConstants.KEEP_ALIVE_INTERVAL_MS.toInt(),
                    keep_alive_timeout_millis = 30_000
                )
            )
        )
        FramedSocket.writeFrame(output, connReq.encode())

        val ukey2 = Ukey2Crypto.HandshakeSession.forInitiator(random)
        FramedSocket.writeFrame(output, ukey2.createClientInit())

        val serverInitBytes = FramedSocket.readFrame(input)
            ?: throw IOException("Connection closed during UKEY2 ServerInit")
        ukey2.processServerInit(serverInitBytes)
        FramedSocket.writeFrame(output, ukey2.createClientFinished())

        val channel = ukey2.finishToSecureChannel()
        callbacks.onPinGenerated(channel.pinCode)

        // Final plaintext Nearby Connections ConnectionResponse
        val ncResp = OfflineFrame(
            version = OfflineFrame.Version.V1,
            v1 = NcV1Frame(
                type = NcV1Frame.FrameType.CONNECTION_RESPONSE,
                connection_response = NcConnectionResponseFrame(
                    status = 0,
                    response = NcConnectionResponseFrame.ResponseStatus.ACCEPT,
                    os_info = OsInfo(type = OsInfo.OsType.ANDROID)
                )
            )
        )
        FramedSocket.writeFrame(output, ncResp.encode())

        val peerConnResp = readOfflineFrame(input, null)
        if (peerConnResp.v1?.type != NcV1Frame.FrameType.CONNECTION_RESPONSE ||
            peerConnResp.v1.connection_response?.response != NcConnectionResponseFrame.ResponseStatus.ACCEPT
        ) {
            throw IOException("Peer rejected Nearby Connections handshake")
        }

        // 2. All subsequent frames use D2D AES-256-CBC + HMAC-SHA256 SecureMessage framing
        val keepAliveStop = AtomicBoolean(false)
        val keepAliveThread = startKeepAliveSender(output, channel, keepAliveStop, cancelled)
        try {
            // PairedKeyEncryption
            val qrSignature = qrPrivateKey?.let {
                QuickShareQrCodec.signAuthTokenP1363(channel.authString, it).toByteString()
            }
            val fakeSigned = ByteArray(72).apply { random.nextBytes(this) }
            val fakeSecretHash = ByteArray(6).apply { random.nextBytes(this) }
            sendSharingFrame(
                output, channel, random,
                Frame(
                    version = Frame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.PAIRED_KEY_ENCRYPTION,
                        paired_key_encryption = PairedKeyEncryptionFrame(
                            signed_data = fakeSigned.toByteString(),
                            secret_id_hash = fakeSecretHash.toByteString(),
                            qr_code_handshake_data = qrSignature
                        )
                    )
                )
            )
            // Read peer PairedKeyEncryption
            val peerPairedEnc = readSharingFrame(input, output, channel, V1Frame.FrameType.PAIRED_KEY_ENCRYPTION)
            if (peerPairedEnc == null) throw IOException("Cancelled before paired key exchange")

            // Exchange PairedKeyResult
            sendSharingFrame(
                output, channel, random,
                Frame(
                    version = Frame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.PAIRED_KEY_RESULT,
                        paired_key_result = PairedKeyResultFrame(
                            status = PairedKeyResultFrame.Status.UNABLE,
                            os_type = OSType.ANDROID
                        )
                    )
                )
            )
            val peerPairedRes = readSharingFrame(input, output, channel, V1Frame.FrameType.PAIRED_KEY_RESULT)
                ?: throw IOException("Cancelled during paired key result")

            // 3. IntroductionFrame
            val intro = buildIntroductionFrame(attachments)
            sendSharingFrame(output, channel, random, intro)
            callbacks.onWaitingForPeerAcceptance()

            val responseFrame = readSharingFrame(input, output, channel, V1Frame.FrameType.RESPONSE)
                ?: throw IOException("Transfer cancelled before acceptance")
            val responseStatus = responseFrame.v1?.connection_response?.status
                ?: ConnectionResponseFrame.Status.UNKNOWN
            if (responseStatus != ConnectionResponseFrame.Status.ACCEPT) {
                throw TransferRejectedException(responseStatus)
            }

            // 4. Send payloads (chunks + trailing empty LAST_CHUNK frame)
            val totalBytes = attachments.sumOf { it.size }
            var sentTotal = 0L
            for (attachment in attachments) {
                if (cancelled.get()) {
                    sendCancelFrame(output, channel, random)
                    throw IOException("Transfer cancelled by sender")
                }
                when (attachment) {
                    is OutgoingAttachment.FileAttachment -> {
                        attachment.openStream().use { stream ->
                            sentTotal = sendStreamChunks(
                                stream = stream,
                                payloadId = attachment.payloadId,
                                payloadType = PayloadTransferFrame.PayloadHeader.PayloadType.FILE,
                                totalSize = attachment.size,
                                fileName = attachment.fileName,
                                parentFolder = attachment.parentFolder,
                                priorTransferred = sentTotal,
                                grandTotal = totalBytes,
                                output = output,
                                channel = channel,
                                callbacks = callbacks,
                                cancelled = cancelled
                            )
                        }
                    }
                    is OutgoingAttachment.TextAttachment -> {
                        attachment.bodyBytes.inputStream().use { stream ->
                            sentTotal = sendStreamChunks(
                                stream = stream,
                                payloadId = attachment.payloadId,
                                payloadType = PayloadTransferFrame.PayloadHeader.PayloadType.BYTES,
                                totalSize = attachment.size,
                                fileName = null,
                                parentFolder = null,
                                priorTransferred = sentTotal,
                                grandTotal = totalBytes,
                                output = output,
                                channel = channel,
                                callbacks = callbacks,
                                cancelled = cancelled
                            )
                        }
                    }
                    is OutgoingAttachment.WifiAttachment -> {
                        attachment.credentialBytes.inputStream().use { stream ->
                            sendStreamChunks(
                                stream = stream,
                                payloadId = attachment.payloadId,
                                payloadType = PayloadTransferFrame.PayloadHeader.PayloadType.BYTES,
                                totalSize = attachment.size,
                                fileName = null,
                                parentFolder = null,
                                priorTransferred = sentTotal,
                                grandTotal = totalBytes,
                                output = output,
                                channel = channel,
                                callbacks = callbacks,
                                cancelled = cancelled
                            )
                        }
                    }
                }
            }

            val disconnect = OfflineFrame(
                version = OfflineFrame.Version.V1,
                v1 = NcV1Frame(
                    type = NcV1Frame.FrameType.DISCONNECTION,
                    disconnection = DisconnectionFrame(request_safe_to_disconnect = true)
                )
            )
            writeEncryptedFrame(output, channel, disconnect)
        } finally {
            keepAliveStop.set(true)
            keepAliveThread.interrupt()
        }
    }

    fun <TFileHandle> receive(
        input: InputStream,
        output: OutputStream,
        qrPublicKeyBytes: ByteArray? = null,
        callbacks: ReceiverCallbacks<TFileHandle>,
        random: SecureRandom = SecureRandom(),
        cancelled: AtomicBoolean = AtomicBoolean(false)
    ) {
        // 1. Read ConnectionRequest + run UKEY2 responder handshake
        val connReqFrame = readOfflineFrame(input, null)
        if (connReqFrame.v1?.type != NcV1Frame.FrameType.CONNECTION_REQUEST) {
            throw IOException("Expected CONNECTION_REQUEST, got ${connReqFrame.v1?.type}")
        }
        val req = connReqFrame.v1.connection_request
            ?: throw IOException("Missing connection_request payload")
        val endpointInfo = req.endpoint_info?.toByteArray()?.let(QuickShareEndpointInfo::decode)
        val peerName = endpointInfo?.deviceName ?: req.endpoint_name?.ifEmpty { null } ?: "Unknown Device"
        val peerType = endpointInfo?.deviceType ?: PeerDeviceType.PHONE
        val peerEndpointId = req.endpoint_id ?: ""

        val ukey2 = Ukey2Crypto.HandshakeSession.forResponder(random)
        val clientInitBytes = FramedSocket.readFrame(input)
            ?: throw IOException("Connection closed waiting for UKEY2 ClientInit")
        try {
            ukey2.processClientInit(clientInitBytes)
        } catch (alert: Ukey2Crypto.Ukey2AlertException) {
            runCatching { FramedSocket.writeFrame(output, alert.alertBytes) }
            throw alert
        }
        FramedSocket.writeFrame(output, ukey2.createServerInit())

        val clientFinishedBytes = FramedSocket.readFrame(input)
            ?: throw IOException("Connection closed waiting for UKEY2 ClientFinished")
        ukey2.processClientFinished(clientFinishedBytes)

        val channel = ukey2.finishToSecureChannel()

        // Exchange ConnectionResponse
        val serverNcResp = OfflineFrame(
            version = OfflineFrame.Version.V1,
            v1 = NcV1Frame(
                type = NcV1Frame.FrameType.CONNECTION_RESPONSE,
                connection_response = NcConnectionResponseFrame(
                    status = 0,
                    response = NcConnectionResponseFrame.ResponseStatus.ACCEPT,
                    os_info = OsInfo(type = OsInfo.OsType.ANDROID)
                )
            )
        )
        FramedSocket.writeFrame(output, serverNcResp.encode())

        val clientNcResp = readOfflineFrame(input, null)
        if (clientNcResp.v1?.type != NcV1Frame.FrameType.CONNECTION_RESPONSE ||
            clientNcResp.v1.connection_response?.response != NcConnectionResponseFrame.ResponseStatus.ACCEPT
        ) {
            throw IOException("Client rejected Nearby Connections handshake")
        }

        // 2. Encrypted PairedKeyEncryption / PairedKeyResult
        val keepAliveStop = AtomicBoolean(false)
        val keepAliveThread = startKeepAliveSender(output, channel, keepAliveStop, cancelled)
        val openFiles = LinkedHashMap<Long, ActiveFileSink<TFileHandle>>()
        val byteBuffers = LinkedHashMap<Long, ByteArrayOutputStream>()
        try {
            val fakeSigned = ByteArray(72).apply { random.nextBytes(this) }
            val fakeSecretHash = ByteArray(6).apply { random.nextBytes(this) }
            sendSharingFrame(
                output, channel, random,
                Frame(
                    version = Frame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.PAIRED_KEY_ENCRYPTION,
                        paired_key_encryption = PairedKeyEncryptionFrame(
                            signed_data = fakeSigned.toByteString(),
                            secret_id_hash = fakeSecretHash.toByteString()
                        )
                    )
                )
            )

            val peerPairedEnc = readSharingFrame(input, output, channel, V1Frame.FrameType.PAIRED_KEY_ENCRYPTION)
                ?: throw IOException("Cancelled before paired key exchange")
            val qrSig = peerPairedEnc.v1?.paired_key_encryption?.qr_code_handshake_data?.toByteArray()
            val qrVerified = qrPublicKeyBytes != null && qrSig != null &&
                QuickShareQrCodec.verifyAuthTokenP1363(channel.authString, qrPublicKeyBytes, qrSig)

            val pairedResultStatus = if (qrVerified) {
                PairedKeyResultFrame.Status.SUCCESS
            } else {
                PairedKeyResultFrame.Status.UNABLE
            }
            sendSharingFrame(
                output, channel, random,
                Frame(
                    version = Frame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.PAIRED_KEY_RESULT,
                        paired_key_result = PairedKeyResultFrame(
                            status = pairedResultStatus,
                            os_type = OSType.ANDROID
                        )
                    )
                )
            )
            readSharingFrame(input, output, channel, V1Frame.FrameType.PAIRED_KEY_RESULT)
                ?: throw IOException("Cancelled during paired key result")

            // 3. Read IntroductionFrame
            val introFrame = readSharingFrame(input, output, channel, V1Frame.FrameType.INTRODUCTION)
                ?: throw IOException("Cancelled before introduction")
            val intro = introFrame.v1?.introduction
                ?: throw IOException("Missing IntroductionFrame")

            val attachmentCount = intro.file_metadata.size + intro.text_metadata.size +
                intro.wifi_credentials_metadata.size
            if (attachmentCount <= 0 || attachmentCount > QuickShareConstants.MAX_INTRODUCTION_ATTACHMENTS) {
                sendResponseStatus(output, channel, random, ConnectionResponseFrame.Status.UNSUPPORTED_ATTACHMENT_TYPE)
                throw IOException("Unsupported attachment count: $attachmentCount")
            }

            val files = intro.file_metadata.map {
                val safeSize = it.size ?: 0L
                if (safeSize < 0) throw IOException("Negative file size")
                IncomingFileMeta(
                    payloadId = it.payload_id ?: throw IOException("Missing file payload_id"),
                    fileName = it.name ?: "received_file",
                    mimeType = it.mime_type ?: "application/octet-stream",
                    size = safeSize,
                    parentFolder = it.parent_folder
                )
            }
            val texts = intro.text_metadata.map {
                val safeSize = it.size ?: 0L
                if (safeSize < 0) throw IOException("Negative text size")
                IncomingTextMeta(
                    payloadId = it.payload_id ?: throw IOException("Missing text payload_id"),
                    title = it.text_title ?: "",
                    size = safeSize,
                    textType = it.type ?: TextMetadata.Type.TEXT
                )
            }
            val wifis = intro.wifi_credentials_metadata.map {
                IncomingWifiMeta(
                    payloadId = it.payload_id ?: throw IOException("Missing wifi payload_id"),
                    ssid = it.ssid ?: "",
                    securityType = it.security_type ?: WifiCredentialsMetadata.SecurityType.UNKNOWN_SECURITY_TYPE
                )
            }

            val parsedIntro = IncomingIntroduction(
                peerEndpointId = peerEndpointId,
                peerName = peerName,
                peerDeviceType = peerType,
                pinCode = channel.pinCode,
                qrVerified = qrVerified,
                files = files,
                texts = texts,
                wifiCredentials = wifis
            )
            if (parsedIntro.totalBytes > QuickShareConstants.MAX_TOTAL_RECEIVE_BYTES) {
                sendResponseStatus(output, channel, random, ConnectionResponseFrame.Status.NOT_ENOUGH_SPACE)
                throw TransferRejectedException(ConnectionResponseFrame.Status.NOT_ENOUGH_SPACE)
            }

            val decision = callbacks.onIntroduction(parsedIntro)
            sendResponseStatus(output, channel, random, decision)
            if (decision != ConnectionResponseFrame.Status.ACCEPT) {
                throw TransferRejectedException(decision)
            }

            // 4. Receive payload chunks until all expected payloads complete
            val fileByPayload = files.associateBy { it.payloadId }
            val textByPayload = texts.associateBy { it.payloadId }
            val wifiByPayload = wifis.associateBy { it.payloadId }
            val completedPayloads = HashSet<Long>()
            val expectedPayloads = (files.map { it.payloadId } + texts.map { it.payloadId } + wifis.map { it.payloadId }).toSet()
            val grandTotal = parsedIntro.totalBytes
            var receivedTotal = 0L

            while (completedPayloads.size < expectedPayloads.size) {
                if (cancelled.get()) {
                    sendCancelFrame(output, channel, random)
                    throw IOException("Transfer cancelled by receiver")
                }
                val offline = readEncryptedOfflineFrame(input, output, channel)
                    ?: throw IOException("Stream ended before all payloads completed")
                val v1 = offline.v1 ?: continue
                when (v1.type) {
                    NcV1Frame.FrameType.KEEP_ALIVE -> {
                        if (v1.keep_alive?.ack != true) {
                            sendKeepAliveAck(output, channel, v1.keep_alive?.seq_num ?: 0)
                        }
                    }
                    NcV1Frame.FrameType.DISCONNECTION -> {
                        throw IOException("Peer disconnected during transfer")
                    }
                    NcV1Frame.FrameType.PAYLOAD_TRANSFER -> {
                        val pt = v1.payload_transfer ?: continue
                        val header = pt.payload_header ?: continue
                        val payloadId = header.id ?: continue
                        if (payloadId !in expectedPayloads) {
                            throw IOException("Unexpected payload id: $payloadId")
                        }

                        if (pt.packet_type == PayloadTransferFrame.PacketType.CONTROL) {
                            val event = pt.control_message?.event
                            if (event == PayloadTransferFrame.ControlMessage.EventType.PAYLOAD_CANCELED ||
                                event == PayloadTransferFrame.ControlMessage.EventType.PAYLOAD_ERROR
                            ) {
                                throw IOException("Remote cancelled/errored payload $payloadId: $event")
                            }
                            continue
                        }

                        val chunk = pt.payload_chunk ?: continue
                        val body = chunk.body?.toByteArray() ?: ByteArray(0)
                        val isLast = ((chunk.flags ?: 0) and PayloadTransferFrame.PayloadChunk.Flags.LAST_CHUNK.value) != 0

                        val fileMeta = fileByPayload[payloadId]
                        if (fileMeta != null) {
                            val sink = openFiles.getOrPut(payloadId) {
                                val (handle, stream) = callbacks.openFileSink(fileMeta)
                                ActiveFileSink(fileMeta, handle, stream)
                            }
                            val chunkOffset = chunk.offset ?: sink.bytesWritten
                            if (chunkOffset != sink.bytesWritten) {
                                throw IOException("Out-of-order chunk offset $chunkOffset != ${sink.bytesWritten}")
                            }
                            if (body.isNotEmpty()) {
                                if (sink.bytesWritten + body.size > fileMeta.size) {
                                    throw IOException("File payload exceeded advertised size ${fileMeta.size}")
                                }
                                sink.stream.write(body)
                                sink.bytesWritten += body.size
                                receivedTotal += body.size
                                callbacks.onProgress(receivedTotal, grandTotal)
                            }
                            if (isLast) {
                                if (sink.bytesWritten != fileMeta.size) {
                                    throw IOException("Incomplete file ${fileMeta.fileName}: ${sink.bytesWritten}/${fileMeta.size}")
                                }
                                sink.stream.flush()
                                sink.stream.close()
                                sink.closed = true
                                openFiles.remove(payloadId)
                                completedPayloads.add(payloadId)
                                callbacks.onFileCompleted(sink.handle, fileMeta)
                            }
                        } else {
                            val buf = byteBuffers.getOrPut(payloadId) { ByteArrayOutputStream() }
                            val expectedSize = textByPayload[payloadId]?.size ?: 65536L
                            if (body.isNotEmpty()) {
                                if (buf.size() + body.size > expectedSize.coerceAtLeast(65536L)) {
                                    throw IOException("Control/byte payload exceeded max size")
                                }
                                buf.write(body)
                                if (textByPayload.containsKey(payloadId)) {
                                    receivedTotal += body.size
                                    callbacks.onProgress(receivedTotal, grandTotal)
                                }
                            }
                            if (isLast) {
                                val bytes = buf.toByteArray()
                                byteBuffers.remove(payloadId)
                                completedPayloads.add(payloadId)
                                textByPayload[payloadId]?.let { tm ->
                                    callbacks.onTextReceived(
                                        ReceivedTextContent(
                                            title = tm.title,
                                            text = String(bytes, Charsets.UTF_8),
                                            type = tm.textType
                                        )
                                    )
                                }
                                wifiByPayload[payloadId]?.let { wm ->
                                    val creds = WifiCredentials.ADAPTER.decode(bytes)
                                    callbacks.onWifiReceived(
                                        ReceivedWifiContent(
                                            ssid = wm.ssid,
                                            securityType = wm.securityType,
                                            password = creds.password ?: "",
                                            hiddenSsid = creds.hidden_ssid ?: false
                                        )
                                    )
                                }
                            }
                        }
                    }
                    else -> {}
                }
            }
        } catch (t: Throwable) {
            for (sink in openFiles.values) {
                runCatching { if (!sink.closed) sink.stream.close() }
                runCatching { callbacks.onFileAborted(sink.handle) }
            }
            openFiles.clear()
            throw t
        } finally {
            keepAliveStop.set(true)
            keepAliveThread.interrupt()
            for (sink in openFiles.values) {
                runCatching { if (!sink.closed) sink.stream.close() }
            }
            for (buf in byteBuffers.values) {
                runCatching { buf.close() }
            }
        }
    }

    private fun List<IncomingWifiMeta>.letIds(): List<Long> = map { it.payloadId }

    private fun <T> wifiIdsHelper(list: List<IncomingWifiMeta>): List<Long> = list.map { it.payloadId }

    private class ActiveFileSink<T>(
        val meta: IncomingFileMeta,
        val handle: T,
        val stream: OutputStream,
        var bytesWritten: Long = 0L,
        var closed: Boolean = false
    )

    private fun buildIntroductionFrame(attachments: List<OutgoingAttachment>): Frame {
        val fileMetas = mutableListOf<FileMetadata>()
        val textMetas = mutableListOf<TextMetadata>()
        val wifiMetas = mutableListOf<WifiCredentialsMetadata>()
        for ((index, att) in attachments.withIndex()) {
            val attachmentId = index.toLong() + 1L
            when (att) {
                is OutgoingAttachment.FileAttachment -> fileMetas.add(
                    FileMetadata(
                        name = att.fileName,
                        type = att.fileType,
                        payload_id = att.payloadId,
                        size = att.size,
                        mime_type = att.mimeType,
                        id = attachmentId,
                        parent_folder = att.parentFolder
                    )
                )
                is OutgoingAttachment.TextAttachment -> textMetas.add(
                    TextMetadata(
                        text_title = att.textTitle,
                        type = att.textType,
                        payload_id = att.payloadId,
                        size = att.size,
                        id = attachmentId
                    )
                )
                is OutgoingAttachment.WifiAttachment -> wifiMetas.add(
                    WifiCredentialsMetadata(
                        ssid = att.ssid,
                        security_type = att.securityType,
                        payload_id = att.payloadId,
                        id = attachmentId
                    )
                )
            }
        }
        return Frame(
            version = Frame.Version.V1,
            v1 = V1Frame(
                type = V1Frame.FrameType.INTRODUCTION,
                introduction = IntroductionFrame(
                    file_metadata = fileMetas,
                    text_metadata = textMetas,
                    wifi_credentials_metadata = wifiMetas,
                    use_case = IntroductionFrame.SharingUseCase.NEARBY_SHARE
                )
            )
        )
    }

    private fun sendStreamChunks(
        stream: InputStream,
        payloadId: Long,
        payloadType: PayloadTransferFrame.PayloadHeader.PayloadType,
        totalSize: Long,
        fileName: String?,
        parentFolder: String?,
        priorTransferred: Long,
        grandTotal: Long,
        output: OutputStream,
        channel: Ukey2Crypto.D2DSecureChannel,
        callbacks: SenderCallbacks,
        cancelled: AtomicBoolean
    ): Long {
        val header = PayloadTransferFrame.PayloadHeader(
            id = payloadId,
            type = payloadType,
            total_size = totalSize,
            file_name = fileName,
            parent_folder = parentFolder
        )
        val buffer = ByteArray(QuickShareConstants.CHUNK_SIZE)
        var offset = 0L
        var sentSoFar = priorTransferred
        while (true) {
            if (cancelled.get()) {
                val cancelControl = OfflineFrame(
                    version = OfflineFrame.Version.V1,
                    v1 = NcV1Frame(
                        type = NcV1Frame.FrameType.PAYLOAD_TRANSFER,
                        payload_transfer = PayloadTransferFrame(
                            packet_type = PayloadTransferFrame.PacketType.CONTROL,
                            payload_header = header,
                            control_message = PayloadTransferFrame.ControlMessage(
                                event = PayloadTransferFrame.ControlMessage.EventType.PAYLOAD_CANCELED,
                                offset = offset
                            )
                        )
                    )
                )
                runCatching { writeEncryptedFrame(output, channel, cancelControl) }
                throw IOException("Transfer cancelled during payload $payloadId")
            }
            val read = stream.read(buffer)
            if (read == -1) break
            if (read == 0) continue

            val chunkData = if (read == buffer.size) buffer else buffer.copyOf(read)
            val dataFrame = OfflineFrame(
                version = OfflineFrame.Version.V1,
                v1 = NcV1Frame(
                    type = NcV1Frame.FrameType.PAYLOAD_TRANSFER,
                    payload_transfer = PayloadTransferFrame(
                        packet_type = PayloadTransferFrame.PacketType.DATA,
                        payload_header = header,
                        payload_chunk = PayloadTransferFrame.PayloadChunk(
                            flags = 0,
                            offset = offset,
                            body = chunkData.toByteString()
                        )
                    )
                )
            )
            writeEncryptedFrame(output, channel, dataFrame)
            offset += read
            sentSoFar += read
            callbacks.onProgress(sentSoFar, grandTotal)
        }

        // Google Nearby Connections sends an explicit empty trailing frame with LAST_CHUNK = 0x1
        val lastFrame = OfflineFrame(
            version = OfflineFrame.Version.V1,
            v1 = NcV1Frame(
                type = NcV1Frame.FrameType.PAYLOAD_TRANSFER,
                payload_transfer = PayloadTransferFrame(
                    packet_type = PayloadTransferFrame.PacketType.DATA,
                    payload_header = header,
                    payload_chunk = PayloadTransferFrame.PayloadChunk(
                        flags = PayloadTransferFrame.PayloadChunk.Flags.LAST_CHUNK.value,
                        offset = offset,
                        body = ByteArray(0).toByteString()
                    )
                )
            )
        )
        writeEncryptedFrame(output, channel, lastFrame)
        return sentSoFar
    }

    private fun sendSharingFrame(
        output: OutputStream,
        channel: Ukey2Crypto.D2DSecureChannel,
        random: SecureRandom,
        sharingFrame: Frame
    ) {
        val bytes = sharingFrame.encode()
        val payloadId = (random.nextLong() ushr 1).coerceAtLeast(1L)
        val header = PayloadTransferFrame.PayloadHeader(
            id = payloadId,
            type = PayloadTransferFrame.PayloadHeader.PayloadType.BYTES,
            total_size = bytes.size.toLong()
        )
        val dataFrame = OfflineFrame(
            version = OfflineFrame.Version.V1,
            v1 = NcV1Frame(
                type = NcV1Frame.FrameType.PAYLOAD_TRANSFER,
                payload_transfer = PayloadTransferFrame(
                    packet_type = PayloadTransferFrame.PacketType.DATA,
                    payload_header = header,
                    payload_chunk = PayloadTransferFrame.PayloadChunk(
                        flags = 0,
                        offset = 0L,
                        body = bytes.toByteString()
                    )
                )
            )
        )
        writeEncryptedFrame(output, channel, dataFrame)

        val lastFrame = OfflineFrame(
            version = OfflineFrame.Version.V1,
            v1 = NcV1Frame(
                type = NcV1Frame.FrameType.PAYLOAD_TRANSFER,
                payload_transfer = PayloadTransferFrame(
                    packet_type = PayloadTransferFrame.PacketType.DATA,
                    payload_header = header,
                    payload_chunk = PayloadTransferFrame.PayloadChunk(
                        flags = PayloadTransferFrame.PayloadChunk.Flags.LAST_CHUNK.value,
                        offset = bytes.size.toLong(),
                        body = ByteArray(0).toByteString()
                    )
                )
            )
        )
        writeEncryptedFrame(output, channel, lastFrame)
    }

    private fun sendResponseStatus(
        output: OutputStream,
        channel: Ukey2Crypto.D2DSecureChannel,
        random: SecureRandom,
        status: ConnectionResponseFrame.Status
    ) {
        sendSharingFrame(
            output, channel, random,
            Frame(
                version = Frame.Version.V1,
                v1 = V1Frame(
                    type = V1Frame.FrameType.RESPONSE,
                    connection_response = ConnectionResponseFrame(status = status)
                )
            )
        )
    }

    private fun sendCancelFrame(
        output: OutputStream,
        channel: Ukey2Crypto.D2DSecureChannel,
        random: SecureRandom
    ) {
        sendSharingFrame(
            output, channel, random,
            Frame(
                version = Frame.Version.V1,
                v1 = V1Frame(type = V1Frame.FrameType.CANCEL)
            )
        )
    }

    private fun readSharingFrame(
        input: InputStream,
        output: OutputStream,
        channel: Ukey2Crypto.D2DSecureChannel,
        expectedType: V1Frame.FrameType
    ): Frame? {
        val buffers = HashMap<Long, ByteArrayOutputStream>()
        while (true) {
            val offline = readEncryptedOfflineFrame(input, output, channel) ?: return null
            val v1 = offline.v1 ?: continue
            when (v1.type) {
                NcV1Frame.FrameType.KEEP_ALIVE -> {
                    if (v1.keep_alive?.ack != true) {
                        sendKeepAliveAck(output, channel, v1.keep_alive?.seq_num ?: 0)
                    }
                }
                NcV1Frame.FrameType.DISCONNECTION -> return null
                NcV1Frame.FrameType.PAYLOAD_TRANSFER -> {
                    val pt = v1.payload_transfer ?: continue
                    if (pt.packet_type == PayloadTransferFrame.PacketType.CONTROL) {
                        val ev = pt.control_message?.event
                        if (ev == PayloadTransferFrame.ControlMessage.EventType.PAYLOAD_CANCELED ||
                            ev == PayloadTransferFrame.ControlMessage.EventType.PAYLOAD_ERROR
                        ) {
                            return null
                        }
                        continue
                    }
                    val header = pt.payload_header ?: continue
                    val id = header.id ?: continue
                    val chunk = pt.payload_chunk ?: continue
                    val buf = buffers.getOrPut(id) { ByteArrayOutputStream() }
                    val chunkBytes = chunk.body?.toByteArray() ?: ByteArray(0)
                    if (chunkBytes.isNotEmpty()) {
                        if (buf.size() + chunkBytes.size > QuickShareConstants.MAX_FRAME_LENGTH) {
                            throw IOException("Sharing control frame exceeds max length")
                        }
                        buf.write(chunkBytes)
                    }
                    val isLast = ((chunk.flags ?: 0) and PayloadTransferFrame.PayloadChunk.Flags.LAST_CHUNK.value) != 0
                    if (isLast) {
                        buffers.remove(id)
                        val frame = Frame.ADAPTER.decode(buf.toByteArray())
                        if (frame.v1?.type == V1Frame.FrameType.CANCEL) return null
                        if (frame.v1?.type == expectedType) return frame
                    }
                }
                else -> {}
            }
        }
    }

    private fun readOfflineFrame(input: InputStream, channel: Ukey2Crypto.D2DSecureChannel?): OfflineFrame {
        val raw = FramedSocket.readFrame(input) ?: throw IOException("Unexpected end of stream")
        val plain = channel?.decryptFrame(raw) ?: raw
        return OfflineFrame.ADAPTER.decode(plain)
    }

    private fun writeEncryptedFrame(
        output: OutputStream,
        channel: Ukey2Crypto.D2DSecureChannel,
        frame: OfflineFrame
    ) {
        val encoded = frame.encode()
        synchronized(channel) {
            FramedSocket.writeFrame(output, channel.encryptFrame(encoded))
        }
    }

    private fun readEncryptedOfflineFrame(
        input: InputStream,
        output: OutputStream,
        channel: Ukey2Crypto.D2DSecureChannel
    ): OfflineFrame? {
        val raw = FramedSocket.readFrame(input) ?: return null
        val plain = channel.decryptFrame(raw)
        return OfflineFrame.ADAPTER.decode(plain)
    }

    private fun sendKeepAliveAck(output: OutputStream, channel: Ukey2Crypto.D2DSecureChannel, seq: Int) {
        val ack = OfflineFrame(
            version = OfflineFrame.Version.V1,
            v1 = NcV1Frame(
                type = NcV1Frame.FrameType.KEEP_ALIVE,
                keep_alive = KeepAliveFrame(ack = true, seq_num = seq)
            )
        )
        runCatching { writeEncryptedFrame(output, channel, ack) }
    }

    private fun startKeepAliveSender(
        output: OutputStream,
        channel: Ukey2Crypto.D2DSecureChannel,
        stopFlag: AtomicBoolean,
        cancelled: AtomicBoolean
    ): Thread {
        val seq = AtomicLong(1)
        return thread(start = true, isDaemon = true, name = "QuickShareKeepAlive") {
            while (!stopFlag.get() && !cancelled.get()) {
                try {
                    Thread.sleep(QuickShareConstants.KEEP_ALIVE_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
                if (stopFlag.get() || cancelled.get()) break
                val ka = OfflineFrame(
                    version = OfflineFrame.Version.V1,
                    v1 = NcV1Frame(
                        type = NcV1Frame.FrameType.KEEP_ALIVE,
                        keep_alive = KeepAliveFrame(ack = false, seq_num = seq.getAndIncrement().toInt())
                    )
                )
                try {
                    writeEncryptedFrame(output, channel, ka)
                } catch (_: IOException) {
                    break
                }
            }
        }
    }
}
