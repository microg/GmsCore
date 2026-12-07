/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.connection

import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.api.internal.IStatusCallback
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.internal.IConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.internal.IEndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.internal.INearbyConnectionsService
import com.google.android.gms.nearby.connection.internal.IPayloadCallback
import com.google.android.gms.nearby.connection.internal.ParcelablePayload
import okio.ByteString.Companion.toByteString
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.nearby.proto.connections.ConnectionRequestFrame
import org.microg.gms.nearby.proto.connections.ConnectionResponseFrame
import org.microg.gms.nearby.proto.connections.DisconnectionFrame
import org.microg.gms.nearby.proto.connections.KeepAliveFrame
import org.microg.gms.nearby.proto.connections.OfflineFrame
import org.microg.gms.nearby.proto.connections.OsInfo
import org.microg.gms.nearby.proto.connections.PayloadTransferFrame
import org.microg.gms.nearby.proto.connections.V1Frame
import org.microg.gms.nearby.sharing.protocol.FramedSocket
import org.microg.gms.nearby.sharing.protocol.QuickShareConstants
import org.microg.gms.nearby.sharing.protocol.QuickShareServiceName
import org.microg.gms.nearby.sharing.protocol.SafeFileNaming
import org.microg.gms.nearby.sharing.protocol.Ukey2Crypto
import org.microg.gms.nearby.sharing.transport.NsdSharingTransport
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Nearby Connections service backed by mDNS discovery, TCP sockets, and UKEY2/D2D encryption.
 */
class NearbyConnectionsService : BaseService(LOG_TAG, GmsService.NEARBY_CONNECTIONS) {

    override fun handleServiceRequest(
        callback: IGmsCallbacks,
        request: GetServiceRequest,
        service: GmsService
    ) {
        try {
            val pkg = request.packageName ?: "unknown"
            callback.onPostInitComplete(CommonStatusCodes.SUCCESS, ClientSessionBinder(pkg), null)
        } catch (_: RemoteException) {
        }
    }

    private data class DiscoveredPeer(
        val endpointId: String,
        val serviceId: String,
        val endpointName: String,
        val endpointInfo: ByteArray,
        val host: InetAddress,
        val port: Int
    )

    private class PeerConnection(
        val endpointId: String,
        val socket: Socket,
        val channel: Ukey2Crypto.D2DSecureChannel,
        val lifecycleCallback: IConnectionLifecycleCallback,
        @Volatile var payloadCallback: IPayloadCallback? = null,
        val connected: AtomicBoolean = AtomicBoolean(false),
        val closed: AtomicBoolean = AtomicBoolean(false)
    ) {
        private val acceptLatch = CountDownLatch(1)
        private val acceptDecision = AtomicReference<Pair<Boolean, IPayloadCallback?>?>()

        fun completeLocalAccept(accepted: Boolean, callback: IPayloadCallback?) {
            if (acceptDecision.compareAndSet(null, accepted to callback)) {
                acceptLatch.countDown()
            }
        }

        fun awaitLocalAccept(timeoutSeconds: Long): Pair<Boolean, IPayloadCallback?> {
            return if (acceptLatch.await(timeoutSeconds, TimeUnit.SECONDS)) {
                acceptDecision.get() ?: (false to null)
            } else {
                false to null
            }
        }

        fun sendEncrypted(frame: OfflineFrame) {
            val encoded = frame.encode()
            synchronized(channel) {
                FramedSocket.writeFrame(socket.getOutputStream(), channel.encryptFrame(encoded))
            }
        }
    }

    private inner class ClientSessionBinder(private val clientPackage: String) : INearbyConnectionsService.Stub() {
        private val random = SecureRandom()
        private val executor = Executors.newCachedThreadPool()
        private val discoveredPeers = ConcurrentHashMap<String, DiscoveredPeer>()
        private val connections = ConcurrentHashMap<String, PeerConnection>()
        private val cancelledPayloads = ConcurrentHashMap<Long, AtomicBoolean>()

        private var advertiseNsd: NsdSharingTransport? = null
        private var advertiseServer: ServerSocket? = null
        private var advertiseEndpointId: String? = null
        private var advertiseEndpointInfo: ByteArray = ByteArray(0)
        private var advertiseLifecycleCallback: IConnectionLifecycleCallback? = null

        private var discoveryNsd: NsdSharingTransport? = null

        override fun startAdvertising(
            endpointInfo: ByteArray?,
            serviceId: String?,
            options: AdvertisingOptions?,
            callback: IConnectionLifecycleCallback?,
            statusCallback: IStatusCallback?
        ) {
            if (serviceId.isNullOrBlank() || callback == null) {
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_ERROR))
                return
            }
            if (advertiseServer != null) {
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING))
                return
            }
            val server = try {
                ServerSocket(0)
            } catch (t: Throwable) {
                Log.w(LOG_TAG, "Failed to open advertising ServerSocket for $clientPackage", t)
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_ERROR))
                return
            }
            val epId = QuickShareServiceName.generateEndpointId(random)
            val infoBytes = endpointInfo ?: ByteArray(0)
            advertiseServer = server
            advertiseEndpointId = epId
            advertiseEndpointInfo = infoBytes
            advertiseLifecycleCallback = callback

            val b64 = android.util.Base64.encodeToString(
                infoBytes,
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
            )
            val nsd = NsdSharingTransport(this@NearbyConnectionsService, NsdSharingTransport.serviceTypeForServiceId(serviceId))
            advertiseNsd = nsd
            nsd.startAdvertising(epId, server.localPort, b64)

            executor.execute {
                while (!server.isClosed && advertiseServer === server) {
                    val sock = try {
                        server.accept()
                    } catch (_: IOException) {
                        break
                    }
                    executor.execute { handleIncomingPeer(sock, callback) }
                }
            }
            complete(statusCallback, Status.SUCCESS)
        }

        override fun stopAdvertising() {
            advertiseNsd?.close()
            advertiseNsd = null
            runCatching { advertiseServer?.close() }
            advertiseServer = null
            advertiseLifecycleCallback = null
        }

        override fun startDiscovery(
            serviceId: String?,
            options: DiscoveryOptions?,
            callback: IEndpointDiscoveryCallback?,
            statusCallback: IStatusCallback?
        ) {
            if (serviceId.isNullOrBlank() || callback == null) {
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_ERROR))
                return
            }
            if (discoveryNsd != null) {
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING))
                return
            }
            val nsd = NsdSharingTransport(this@NearbyConnectionsService, NsdSharingTransport.serviceTypeForServiceId(serviceId))
            discoveryNsd = nsd
            val started = nsd.startDiscovery(object : NsdSharingTransport.DiscoveryListener {
                override fun onServiceResolved(service: NsdSharingTransport.DiscoveredService) {
                    val raw = decodeRawInfo(service.rawEndpointInfo)
                    val epName = service.endpointInfo?.deviceName
                        ?: String(raw, StandardCharsets.UTF_8)
                    val peer = DiscoveredPeer(
                        endpointId = service.endpointId,
                        serviceId = serviceId,
                        endpointName = epName,
                        endpointInfo = raw,
                        host = service.host,
                        port = service.port
                    )
                    discoveredPeers[service.endpointId] = peer
                    runCatching {
                        callback.onEndpointFound(peer.endpointId, peer.serviceId, peer.endpointName, peer.endpointInfo)
                    }
                }

                override fun onServiceLost(serviceName: String, endpointId: String?) {
                    val id = endpointId ?: return
                    if (discoveredPeers.remove(id) != null) {
                        runCatching { callback.onEndpointLost(id) }
                    }
                }
            })
            complete(
                statusCallback,
                if (started) Status.SUCCESS else Status(ConnectionsStatusCodes.STATUS_ERROR)
            )
        }

        override fun stopDiscovery() {
            discoveryNsd?.close()
            discoveryNsd = null
            discoveredPeers.clear()
        }

        override fun requestConnection(
            endpointInfo: ByteArray?,
            endpointId: String?,
            callback: IConnectionLifecycleCallback?,
            statusCallback: IStatusCallback?
        ) {
            val peer = endpointId?.let { discoveredPeers[it] }
            if (peer == null || callback == null) {
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_ENDPOINT_UNKNOWN))
                return
            }
            if (connections.containsKey(peer.endpointId)) {
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT))
                return
            }
            complete(statusCallback, Status.SUCCESS)
            val localInfo = endpointInfo ?: ByteArray(0)
            executor.execute {
                handleOutgoingPeer(peer, localInfo, callback)
            }
        }

        override fun acceptConnection(
            endpointId: String?,
            callback: IPayloadCallback?,
            statusCallback: IStatusCallback?
        ) {
            val conn = endpointId?.let { connections[it] }
            if (conn == null || callback == null) {
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_ENDPOINT_UNKNOWN))
                return
            }
            conn.payloadCallback = callback
            conn.completeLocalAccept(true, callback)
            complete(statusCallback, Status.SUCCESS)
        }

        override fun rejectConnection(endpointId: String?, statusCallback: IStatusCallback?) {
            val conn = endpointId?.let { connections[it] }
            if (conn == null) {
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_ENDPOINT_UNKNOWN))
                return
            }
            conn.completeLocalAccept(false, null)
            complete(statusCallback, Status.SUCCESS)
        }

        override fun sendPayload(
            endpointIds: MutableList<String>?,
            payload: ParcelablePayload?,
            statusCallback: IStatusCallback?
        ) {
            if (endpointIds.isNullOrEmpty() || payload == null) {
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_ERROR))
                return
            }
            val targets = endpointIds.mapNotNull { connections[it] }.filter { it.connected.get() }
            if (targets.isEmpty()) {
                complete(statusCallback, Status(ConnectionsStatusCodes.STATUS_NOT_CONNECTED_TO_ENDPOINT))
                return
            }

            // Duplicate FD before returning to caller so caller can safely close its handle.
            val dupPfd = try {
                payload.filePfd?.dup()
            } catch (_: IOException) {
                null
            }
            val cancelFlag = AtomicBoolean(false)
            cancelledPayloads[payload.id] = cancelFlag
            complete(statusCallback, Status.SUCCESS)

            executor.execute {
                try {
                    val bytesCopy = payload.bytes?.clone()
                    for (conn in targets) {
                        sendPayloadToPeer(conn, payload, bytesCopy, dupPfd, cancelFlag)
                    }
                } finally {
                    cancelledPayloads.remove(payload.id)
                    runCatching { dupPfd?.close() }
                }
            }
        }

        override fun cancelPayload(payloadId: Long, statusCallback: IStatusCallback?) {
            cancelledPayloads[payloadId]?.set(true)
            complete(statusCallback, Status.SUCCESS)
        }

        override fun disconnectFromEndpoint(endpointId: String?) {
            val conn = endpointId?.let { connections.remove(it) } ?: return
            closePeerConnection(conn, notifyDisconnected = false)
        }

        override fun stopAllEndpoints() {
            stopAdvertising()
            stopDiscovery()
            val all = connections.values.toList()
            connections.clear()
            for (conn in all) {
                closePeerConnection(conn, notifyDisconnected = false)
            }
        }

        private fun handleIncomingPeer(socket: Socket, callback: IConnectionLifecycleCallback) {
            var conn: PeerConnection? = null
            try {
                socket.soTimeout = 30_000
                val input = socket.getInputStream()
                val output = socket.getOutputStream()

                val reqRaw = FramedSocket.readFrame(input) ?: return
                val reqFrame = OfflineFrame.ADAPTER.decode(reqRaw)
                val req = reqFrame.v1?.connection_request ?: return
                val remoteEpId = req.endpoint_id?.ifEmpty { QuickShareServiceName.generateEndpointId(random) }
                    ?: QuickShareServiceName.generateEndpointId(random)
                val remoteInfo = req.endpoint_info?.toByteArray() ?: ByteArray(0)
                val remoteName = req.endpoint_name?.ifEmpty { String(remoteInfo, StandardCharsets.UTF_8) }
                    ?: String(remoteInfo, StandardCharsets.UTF_8)

                val ukey2 = Ukey2Crypto.HandshakeSession.forResponder(random)
                val clientInit = FramedSocket.readFrame(input) ?: return
                ukey2.processClientInit(clientInit)
                FramedSocket.writeFrame(output, ukey2.createServerInit())
                val clientFinish = FramedSocket.readFrame(input) ?: return
                ukey2.processClientFinished(clientFinish)
                val channel = ukey2.finishToSecureChannel()

                val peerConn = PeerConnection(remoteEpId, socket, channel, callback)
                conn = peerConn
                connections[remoteEpId] = peerConn

                runCatching {
                    callback.onConnectionInitiated(
                        remoteEpId,
                        remoteName,
                        channel.pinCode,
                        channel.pinCode,
                        channel.authString,
                        true,
                        false,
                        remoteInfo
                    )
                }

                // Wait for both local decision and remote ConnectionResponse
                val remoteRespFuture = executor.submit(Callable {
                    val raw = FramedSocket.readFrame(input) ?: return@Callable false
                    val resp = OfflineFrame.ADAPTER.decode(raw).v1?.connection_response
                    resp?.response == ConnectionResponseFrame.ResponseStatus.ACCEPT || resp?.status == 0
                })

                val (localAccepted, _) = try {
                    peerConn.awaitLocalAccept(60)
                } catch (_: Exception) {
                    false to null
                }

                val localRespFrame = OfflineFrame(
                    version = OfflineFrame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.CONNECTION_RESPONSE,
                        connection_response = ConnectionResponseFrame(
                            status = if (localAccepted) 0 else ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED,
                            response = if (localAccepted) {
                                ConnectionResponseFrame.ResponseStatus.ACCEPT
                            } else {
                                ConnectionResponseFrame.ResponseStatus.REJECT
                            },
                            os_info = OsInfo(type = OsInfo.OsType.ANDROID)
                        )
                    )
                )
                FramedSocket.writeFrame(output, localRespFrame.encode())

                val remoteAccepted = try {
                    remoteRespFuture.get(60, TimeUnit.SECONDS)
                } catch (_: Exception) {
                    false
                }

                if (localAccepted && remoteAccepted) {
                    peerConn.connected.set(true)
                    runCatching { callback.onConnectionResult(remoteEpId, Status.SUCCESS) }
                    readEncryptedLoop(peerConn)
                } else {
                    runCatching {
                        callback.onConnectionResult(remoteEpId, Status(ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED))
                    }
                    connections.remove(remoteEpId)
                    closePeerConnection(peerConn, notifyDisconnected = false)
                }
            } catch (t: Throwable) {
                Log.d(LOG_TAG, "Incoming Nearby Connections peer closed: ${t.message}")
                conn?.let {
                    connections.remove(it.endpointId)
                    closePeerConnection(it, notifyDisconnected = it.connected.get())
                }
            }
        }

        private fun handleOutgoingPeer(
            peer: DiscoveredPeer,
            localInfo: ByteArray,
            callback: IConnectionLifecycleCallback
        ) {
            var conn: PeerConnection? = null
            try {
                val socket = Socket()
                socket.connect(InetSocketAddress(peer.host, peer.port), 10_000)
                socket.soTimeout = 30_000
                val input = socket.getInputStream()
                val output = socket.getOutputStream()

                val localEpId = advertiseEndpointId ?: QuickShareServiceName.generateEndpointId(random)
                val reqFrame = OfflineFrame(
                    version = OfflineFrame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.CONNECTION_REQUEST,
                        connection_request = ConnectionRequestFrame(
                            endpoint_id = localEpId,
                            endpoint_name = String(localInfo, StandardCharsets.UTF_8),
                            nonce = random.nextInt(),
                            mediums = listOf(ConnectionRequestFrame.Medium.WIFI_LAN),
                            endpoint_info = localInfo.toByteString()
                        )
                    )
                )
                FramedSocket.writeFrame(output, reqFrame.encode())

                val ukey2 = Ukey2Crypto.HandshakeSession.forInitiator(random)
                FramedSocket.writeFrame(output, ukey2.createClientInit())
                val serverInit = FramedSocket.readFrame(input) ?: throw IOException("Closed on ServerInit")
                ukey2.processServerInit(serverInit)
                FramedSocket.writeFrame(output, ukey2.createClientFinished())
                val channel = ukey2.finishToSecureChannel()

                val peerConn = PeerConnection(peer.endpointId, socket, channel, callback)
                conn = peerConn
                connections[peer.endpointId] = peerConn

                runCatching {
                    callback.onConnectionInitiated(
                        peer.endpointId,
                        peer.endpointName,
                        channel.pinCode,
                        channel.pinCode,
                        channel.authString,
                        false,
                        false,
                        peer.endpointInfo
                    )
                }

                val remoteRespFuture = executor.submit(Callable {
                    val raw = FramedSocket.readFrame(input) ?: return@Callable false
                    val resp = OfflineFrame.ADAPTER.decode(raw).v1?.connection_response
                    resp?.response == ConnectionResponseFrame.ResponseStatus.ACCEPT || resp?.status == 0
                })

                val (localAccepted, _) = try {
                    peerConn.awaitLocalAccept(60)
                } catch (_: Exception) {
                    false to null
                }

                val localRespFrame = OfflineFrame(
                    version = OfflineFrame.Version.V1,
                    v1 = V1Frame(
                        type = V1Frame.FrameType.CONNECTION_RESPONSE,
                        connection_response = ConnectionResponseFrame(
                            status = if (localAccepted) 0 else ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED,
                            response = if (localAccepted) {
                                ConnectionResponseFrame.ResponseStatus.ACCEPT
                            } else {
                                ConnectionResponseFrame.ResponseStatus.REJECT
                            },
                            os_info = OsInfo(type = OsInfo.OsType.ANDROID)
                        )
                    )
                )
                FramedSocket.writeFrame(output, localRespFrame.encode())

                val remoteAccepted = try {
                    remoteRespFuture.get(60, TimeUnit.SECONDS)
                } catch (_: Exception) {
                    false
                }

                if (localAccepted && remoteAccepted) {
                    peerConn.connected.set(true)
                    runCatching { callback.onConnectionResult(peer.endpointId, Status.SUCCESS) }
                    readEncryptedLoop(peerConn)
                } else {
                    runCatching {
                        callback.onConnectionResult(peer.endpointId, Status(ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED))
                    }
                    connections.remove(peer.endpointId)
                    closePeerConnection(peerConn, notifyDisconnected = false)
                }
            } catch (t: Throwable) {
                Log.d(LOG_TAG, "Outgoing Nearby Connections peer failed: ${t.message}")
                if (conn == null) {
                    runCatching {
                        callback.onConnectionResult(peer.endpointId, Status(ConnectionsStatusCodes.STATUS_ENDPOINT_IO_ERROR))
                    }
                } else {
                    connections.remove(conn.endpointId)
                    closePeerConnection(conn, notifyDisconnected = conn.connected.get())
                }
            }
        }

        private fun readEncryptedLoop(conn: PeerConnection) {
            val input = conn.socket.getInputStream()
            val bytesBuffers = HashMap<Long, ByteArrayOutputStream>()
            val fileOutputs = HashMap<Long, Pair<File, FileOutputStream>>()
            val streamOutputs = HashMap<Long, OutputStream>()
            try {
                while (!conn.closed.get()) {
                    val raw = FramedSocket.readFrame(input) ?: break
                    val plain = conn.channel.decryptFrame(raw)
                    val frame = OfflineFrame.ADAPTER.decode(plain)
                    val v1 = frame.v1 ?: continue
                    when (v1.type) {
                        V1Frame.FrameType.DISCONNECTION -> break
                        V1Frame.FrameType.KEEP_ALIVE -> {
                            if (v1.keep_alive?.ack != true) {
                                val ack = OfflineFrame(
                                    version = OfflineFrame.Version.V1,
                                    v1 = V1Frame(
                                        type = V1Frame.FrameType.KEEP_ALIVE,
                                        keep_alive = KeepAliveFrame(ack = true, seq_num = v1.keep_alive?.seq_num ?: 0)
                                    )
                                )
                                runCatching { conn.sendEncrypted(ack) }
                            }
                        }
                        V1Frame.FrameType.PAYLOAD_TRANSFER -> {
                            handleIncomingPayloadFrame(conn, v1.payload_transfer ?: continue, bytesBuffers, fileOutputs, streamOutputs)
                        }
                        else -> {}
                    }
                }
            } finally {
                for ((_, pair) in fileOutputs) {
                    runCatching { pair.second.close() }
                }
                for ((_, out) in streamOutputs) {
                    runCatching { out.close() }
                }
                connections.remove(conn.endpointId)
                closePeerConnection(conn, notifyDisconnected = true)
            }
        }

        private fun handleIncomingPayloadFrame(
            conn: PeerConnection,
            pt: PayloadTransferFrame,
            bytesBuffers: HashMap<Long, ByteArrayOutputStream>,
            fileOutputs: HashMap<Long, Pair<File, FileOutputStream>>,
            streamOutputs: HashMap<Long, OutputStream>
        ) {
            val header = pt.payload_header ?: return
            val id = header.id ?: return
            val cb = conn.payloadCallback ?: return
            val total = header.total_size ?: -1L

            if (pt.packet_type == PayloadTransferFrame.PacketType.CONTROL) {
                val event = pt.control_message?.event
                if (event == PayloadTransferFrame.ControlMessage.EventType.PAYLOAD_CANCELED) {
                    bytesBuffers.remove(id)
                    fileOutputs.remove(id)?.let { (f, out) ->
                        runCatching { out.close() }
                        runCatching { f.delete() }
                    }
                    streamOutputs.remove(id)?.let { runCatching { it.close() } }
                    emitTransferUpdate(cb, conn.endpointId, id, PayloadTransferUpdate.Status.CANCELED, total, pt.control_message?.offset ?: 0L)
                }
                return
            }

            val chunk = pt.payload_chunk ?: return
            val body = chunk.body?.toByteArray() ?: ByteArray(0)
            val isLast = ((chunk.flags ?: 0) and PayloadTransferFrame.PayloadChunk.Flags.LAST_CHUNK.value) != 0
            val offset = (chunk.offset ?: 0L) + body.size

            when (header.type) {
                PayloadTransferFrame.PayloadHeader.PayloadType.BYTES -> {
                    val buf = bytesBuffers.getOrPut(id) { ByteArrayOutputStream() }
                    if (body.isNotEmpty()) buf.write(body)
                    if (isLast) {
                        bytesBuffers.remove(id)
                        val data = buf.toByteArray()
                        runCatching {
                            cb.onPayloadReceived(
                                conn.endpointId,
                                ParcelablePayload(id, Payload.Type.BYTES, data, null, null, data.size.toLong(), 0L, false)
                            )
                        }
                        emitTransferUpdate(cb, conn.endpointId, id, PayloadTransferUpdate.Status.SUCCESS, data.size.toLong(), data.size.toLong())
                    }
                }
                PayloadTransferFrame.PayloadHeader.PayloadType.FILE -> {
                    val pair = fileOutputs.getOrPut(id) {
                        val dir = File(cacheDir, "nearby_connections").apply { mkdirs() }
                        val targetFile = SafeFileNaming.resolveUniqueFile(dir, header.file_name ?: "payload_$id")
                        val out = FileOutputStream(targetFile)
                        // Notify app with read-only PFD once file is created
                        runCatching {
                            val pfd = ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
                            cb.onPayloadReceived(
                                conn.endpointId,
                                ParcelablePayload(id, Payload.Type.FILE, null, pfd, targetFile.name, total, 0L, false)
                            )
                            pfd.close()
                        }
                        targetFile to out
                    }
                    if (body.isNotEmpty()) pair.second.write(body)
                    if (isLast) {
                        fileOutputs.remove(id)
                        runCatching { pair.second.flush(); pair.second.close() }
                        emitTransferUpdate(cb, conn.endpointId, id, PayloadTransferUpdate.Status.SUCCESS, total, offset)
                    } else {
                        emitTransferUpdate(cb, conn.endpointId, id, PayloadTransferUpdate.Status.IN_PROGRESS, total, offset)
                    }
                }
                PayloadTransferFrame.PayloadHeader.PayloadType.STREAM -> {
                    val streamOut = streamOutputs.getOrPut(id) {
                        val pipe = ParcelFileDescriptor.createPipe()
                        val readEnd = pipe[0]
                        val writeEnd = pipe[1]
                        runCatching {
                            cb.onPayloadReceived(
                                conn.endpointId,
                                ParcelablePayload(id, Payload.Type.STREAM, null, readEnd, null, -1L, 0L, false)
                            )
                        }
                        runCatching { readEnd.close() }
                        ParcelFileDescriptor.AutoCloseOutputStream(writeEnd)
                    }
                    if (body.isNotEmpty()) {
                        streamOut.write(body)
                        streamOut.flush()
                    }
                    if (isLast) {
                        streamOutputs.remove(id)
                        runCatching { streamOut.close() }
                        emitTransferUpdate(cb, conn.endpointId, id, PayloadTransferUpdate.Status.SUCCESS, -1L, offset)
                    } else {
                        emitTransferUpdate(cb, conn.endpointId, id, PayloadTransferUpdate.Status.IN_PROGRESS, -1L, offset)
                    }
                }
                else -> {}
            }
        }

        private fun sendPayloadToPeer(
            conn: PeerConnection,
            payload: ParcelablePayload,
            bytesCopy: ByteArray?,
            dupPfd: ParcelFileDescriptor?,
            cancelFlag: AtomicBoolean
        ) {
            val cb = conn.payloadCallback
            val wireType = when (payload.type) {
                Payload.Type.BYTES -> PayloadTransferFrame.PayloadHeader.PayloadType.BYTES
                Payload.Type.FILE -> PayloadTransferFrame.PayloadHeader.PayloadType.FILE
                Payload.Type.STREAM -> PayloadTransferFrame.PayloadHeader.PayloadType.STREAM
                else -> return
            }
            val header = PayloadTransferFrame.PayloadHeader(
                id = payload.id,
                type = wireType,
                total_size = payload.fileSize,
                file_name = payload.fileName
            )
            try {
                if (payload.type == Payload.Type.BYTES) {
                    val data = bytesCopy ?: ByteArray(0)
                    val frame = OfflineFrame(
                        version = OfflineFrame.Version.V1,
                        v1 = V1Frame(
                            type = V1Frame.FrameType.PAYLOAD_TRANSFER,
                            payload_transfer = PayloadTransferFrame(
                                packet_type = PayloadTransferFrame.PacketType.DATA,
                                payload_header = header,
                                payload_chunk = PayloadTransferFrame.PayloadChunk(
                                    flags = PayloadTransferFrame.PayloadChunk.Flags.LAST_CHUNK.value,
                                    offset = 0L,
                                    body = data.toByteString()
                                )
                            )
                        )
                    )
                    conn.sendEncrypted(frame)
                    if (cb != null) {
                        emitTransferUpdate(cb, conn.endpointId, payload.id, PayloadTransferUpdate.Status.SUCCESS, data.size.toLong(), data.size.toLong())
                    }
                    return
                }

                val pfd = dupPfd?.dup() ?: return
                val input: InputStream = ParcelFileDescriptor.AutoCloseInputStream(pfd)
                input.use { stream ->
                    if (payload.offset > 0) stream.skip(payload.offset)
                    val buf = ByteArray(QuickShareConstants.CHUNK_SIZE)
                    var offset = payload.offset
                    while (true) {
                        if (cancelFlag.get()) {
                            val cancelFrame = OfflineFrame(
                                version = OfflineFrame.Version.V1,
                                v1 = V1Frame(
                                    type = V1Frame.FrameType.PAYLOAD_TRANSFER,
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
                            runCatching { conn.sendEncrypted(cancelFrame) }
                            if (cb != null) {
                                emitTransferUpdate(cb, conn.endpointId, payload.id, PayloadTransferUpdate.Status.CANCELED, payload.fileSize, offset)
                            }
                            return
                        }
                        val n = stream.read(buf)
                        if (n == -1) break
                        if (n == 0) continue
                        val slice = if (n == buf.size) buf else buf.copyOf(n)
                        val chunkFrame = OfflineFrame(
                            version = OfflineFrame.Version.V1,
                            v1 = V1Frame(
                                type = V1Frame.FrameType.PAYLOAD_TRANSFER,
                                payload_transfer = PayloadTransferFrame(
                                    packet_type = PayloadTransferFrame.PacketType.DATA,
                                    payload_header = header,
                                    payload_chunk = PayloadTransferFrame.PayloadChunk(
                                        flags = 0,
                                        offset = offset,
                                        body = slice.toByteString()
                                    )
                                )
                            )
                        )
                        conn.sendEncrypted(chunkFrame)
                        offset += n
                        if (cb != null) {
                            emitTransferUpdate(cb, conn.endpointId, payload.id, PayloadTransferUpdate.Status.IN_PROGRESS, payload.fileSize, offset)
                        }
                    }
                    val lastFrame = OfflineFrame(
                        version = OfflineFrame.Version.V1,
                        v1 = V1Frame(
                            type = V1Frame.FrameType.PAYLOAD_TRANSFER,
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
                    conn.sendEncrypted(lastFrame)
                    if (cb != null) {
                        emitTransferUpdate(cb, conn.endpointId, payload.id, PayloadTransferUpdate.Status.SUCCESS, payload.fileSize, offset)
                    }
                }
            } catch (t: Throwable) {
                Log.w(LOG_TAG, "sendPayload failed for ${payload.id}", t)
                if (cb != null) {
                    emitTransferUpdate(cb, conn.endpointId, payload.id, PayloadTransferUpdate.Status.FAILURE, payload.fileSize, 0L)
                }
            }
        }

        private fun emitTransferUpdate(
            cb: IPayloadCallback,
            endpointId: String,
            payloadId: Long,
            status: Int,
            totalBytes: Long,
            bytesTransferred: Long
        ) {
            runCatching {
                cb.onPayloadTransferUpdate(
                    endpointId,
                    PayloadTransferUpdate.Builder()
                        .setPayloadId(payloadId)
                        .setStatus(status)
                        .setTotalBytes(totalBytes)
                        .setBytesTransferred(bytesTransferred)
                        .build()
                )
            }
        }

        private fun closePeerConnection(conn: PeerConnection, notifyDisconnected: Boolean) {
            if (!conn.closed.compareAndSet(false, true)) return
            runCatching {
                if (conn.connected.get()) {
                    conn.sendEncrypted(
                        OfflineFrame(
                            version = OfflineFrame.Version.V1,
                            v1 = V1Frame(
                                type = V1Frame.FrameType.DISCONNECTION,
                                disconnection = DisconnectionFrame(request_safe_to_disconnect = true)
                            )
                        )
                    )
                }
            }
            runCatching { conn.socket.close() }
            if (notifyDisconnected) {
                runCatching { conn.lifecycleCallback.onDisconnected(conn.endpointId) }
            }
        }

        private fun decodeRawInfo(txtBytes: ByteArray): ByteArray {
            if (txtBytes.isEmpty()) return txtBytes
            return try {
                val str = String(txtBytes, StandardCharsets.UTF_8)
                android.util.Base64.decode(str, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)
            } catch (_: IllegalArgumentException) {
                txtBytes
            }
        }

        private fun complete(cb: IStatusCallback?, status: Status) {
            try {
                cb?.onResult(status)
            } catch (_: RemoteException) {
            }
        }
    }

    companion object {
        private const val LOG_TAG = "NearbyConnService"
    }
}
