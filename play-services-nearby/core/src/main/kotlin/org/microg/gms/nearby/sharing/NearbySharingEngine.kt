/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.RemoteException
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.nearby.sharing.DeviceType
import com.google.android.gms.nearby.sharing.DiscoveryOptions
import com.google.android.gms.nearby.sharing.FileAttachment
import com.google.android.gms.nearby.sharing.ShareTarget
import com.google.android.gms.nearby.sharing.SharingClient
import com.google.android.gms.nearby.sharing.TextAttachment
import com.google.android.gms.nearby.sharing.TransferMetadata
import com.google.android.gms.nearby.sharing.Visibility
import com.google.android.gms.nearby.sharing.WifiCredentialsAttachment
import com.google.android.gms.nearby.sharing.internal.IShareTargetDiscoveredCallback
import com.google.android.gms.nearby.sharing.internal.ITransferUpdateCallback
import org.microg.gms.nearby.core.R
import org.microg.gms.nearby.proto.sharing.ConnectionResponseFrame
import org.microg.gms.nearby.proto.sharing.FileMetadata
import org.microg.gms.nearby.proto.sharing.TextMetadata
import org.microg.gms.nearby.proto.sharing.WifiCredentialsMetadata
import org.microg.gms.nearby.sharing.protocol.FastInitBeacon
import org.microg.gms.nearby.sharing.protocol.IncomingFileMeta
import org.microg.gms.nearby.sharing.protocol.IncomingIntroduction
import org.microg.gms.nearby.sharing.protocol.OutgoingAttachment
import org.microg.gms.nearby.sharing.protocol.QuickShareConstants
import org.microg.gms.nearby.sharing.protocol.QuickShareEndpointInfo
import org.microg.gms.nearby.sharing.protocol.QuickShareProtocolSession
import org.microg.gms.nearby.sharing.protocol.QuickShareQrCodec
import org.microg.gms.nearby.sharing.protocol.QuickShareServiceName
import org.microg.gms.nearby.sharing.protocol.QuickShareVisibility
import org.microg.gms.nearby.sharing.protocol.ReceivedTextContent
import org.microg.gms.nearby.sharing.protocol.ReceivedWifiContent
import org.microg.gms.nearby.sharing.transport.BleFastInitManager
import org.microg.gms.nearby.sharing.transport.NsdSharingTransport
import org.microg.gms.nearby.sharing.ui.QuickShareReceiveActivity
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Coordinates Quick Share discovery, incoming accept server, FastInit BLE beacons,
 * UKEY2/D2D encrypted sessions, user acceptance prompts, and storage saving.
 */
class NearbySharingEngine private constructor(context: Context) {

    data class DiscoveredTargetRecord(
        val targetId: Long,
        val endpointId: String,
        val host: InetAddress,
        val port: Int,
        val shareTarget: ShareTarget
    )

    private class PendingIncomingDecision(
        val target: ShareTarget,
        val introduction: IncomingIntroduction,
        val cancelled: AtomicBoolean = AtomicBoolean(false)
    ) {
        private val latch = CountDownLatch(1)
        private val decision = AtomicReference<ConnectionResponseFrame.Status?>()

        fun complete(status: ConnectionResponseFrame.Status) {
            if (decision.compareAndSet(null, status)) {
                latch.countDown()
            }
        }

        fun await(timeoutSeconds: Long): ConnectionResponseFrame.Status {
            return if (latch.await(timeoutSeconds, TimeUnit.SECONDS)) {
                decision.get() ?: ConnectionResponseFrame.Status.TIMED_OUT
            } else {
                ConnectionResponseFrame.Status.TIMED_OUT
            }
        }
    }

    private class RegisteredSendSurface(
        val transferCallback: ITransferUpdateCallback,
        val discoveryCallback: IShareTargetDiscoveredCallback,
        val state: Int
    )

    private class RegisteredReceiveSurface(
        val transferCallback: ITransferUpdateCallback,
        val state: Int
    )

    private val appContext = context.applicationContext
    val preferences = QuickSharePreferences(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()
    private val random = SecureRandom()
    private val nextTargetId = AtomicLong(1000L)

    private val nsdTransport = NsdSharingTransport(appContext, QuickShareConstants.MDNS_SERVICE_TYPE)
    private val fastInitManager = BleFastInitManager(appContext)

    private val sendSurfaces = CopyOnWriteArrayList<RegisteredSendSurface>()
    private val receiveSurfaces = CopyOnWriteArrayList<RegisteredReceiveSurface>()
    private val discoveredByEndpoint = ConcurrentHashMap<String, DiscoveredTargetRecord>()
    private val discoveredById = ConcurrentHashMap<Long, DiscoveredTargetRecord>()
    private val pendingIncoming = ConcurrentHashMap<Long, PendingIncomingDecision>()
    private val activeOutgoingCancellations = ConcurrentHashMap<Long, AtomicBoolean>()

    @Volatile
    private var receiveServerSocket: ServerSocket? = null
    @Volatile
    private var acceptThread: Thread? = null
    @Volatile
    private var qrPrivateKey: PrivateKey? = null
    @Volatile
    private var qrPublicKeyBytes: ByteArray? = null
    @Volatile
    private var qrUrl: String? = null
    @Volatile
    private var scannedPeerQrKeyBytes: ByteArray? = null
    @Volatile
    private var scannedPeerQrPrivateKey: PrivateKey? = null

    private val receiveActive = AtomicBoolean(false)
    private val discoveryActive = AtomicBoolean(false)

    @Synchronized
    fun getOrCreateReceiveQrUrl(): String {
        qrUrl?.let { return it }
        val pair = QuickShareQrCodec.generateQrKeyPair(random)
        val pubBytes = QuickShareQrCodec.encodePublicKeyBytes(pair.public as ECPublicKey)
        val url = QuickShareQrCodec.encodeQrUrl(pair.public as ECPublicKey)
        qrPrivateKey = pair.private
        qrPublicKeyBytes = pubBytes
        qrUrl = url
        return url
    }

    fun setScannedPeerQrUrl(urlOrKey: String?): Boolean {
        val parsed = urlOrKey?.let(QuickShareQrCodec::parseQrUrlKeyBytes)
        scannedPeerQrKeyBytes = parsed
        refreshDiscoveredTargetsForQr()
        return parsed != null
    }

    fun registerSendSurface(
        transferCallback: ITransferUpdateCallback,
        discoveryCallback: IShareTargetDiscoveredCallback,
        state: Int,
        options: DiscoveryOptions?
    ) {
        unregisterSendSurface(transferCallback)
        val surface = RegisteredSendSurface(transferCallback, discoveryCallback, state)
        sendSurfaces.add(surface)

        for (record in discoveredById.values) {
            runCatching { discoveryCallback.onShareTargetDiscovered(record.shareTarget) }
        }
        if (discoveryActive.compareAndSet(false, true)) {
            startSendDiscovery()
        }
        val mode = options?.discoveryMode ?: DiscoveryOptions.DiscoveryMode.NORMAL
        if (preferences.isFastInitEnabled || mode == DiscoveryOptions.DiscoveryMode.FAST_INIT) {
            fastInitManager.startAdvertising(FastInitBeacon.Type.NOTIFY)
        }
    }

    fun unregisterSendSurface(transferCallback: ITransferUpdateCallback) {
        val binder = transferCallback.asBinder()
        sendSurfaces.removeAll { it.transferCallback.asBinder() == binder }
        if (sendSurfaces.isEmpty() && discoveryActive.compareAndSet(true, false)) {
            nsdTransport.stopDiscovery()
            fastInitManager.stopAdvertising()
            discoveredByEndpoint.clear()
            discoveredById.clear()
        }
    }

    fun registerReceiveSurface(transferCallback: ITransferUpdateCallback, state: Int) {
        unregisterReceiveSurface(transferCallback)
        receiveSurfaces.add(RegisteredReceiveSurface(transferCallback, state))
        ensureReceivingStarted()
    }

    fun unregisterReceiveSurface(transferCallback: ITransferUpdateCallback) {
        val binder = transferCallback.asBinder()
        receiveSurfaces.removeAll { it.transferCallback.asBinder() == binder }
        syncReceiveStateWithSettings()
    }

    fun syncReceiveStateWithSettings() {
        val shouldReceive = receiveSurfaces.isNotEmpty() ||
            (preferences.isEnabled && preferences.visibility != Visibility.VISIBILITY_NO_ONE)
        if (shouldReceive) {
            ensureReceivingStarted()
        } else {
            stopReceiving()
        }
    }

    @Synchronized
    fun ensureReceivingStarted() {
        if (receiveActive.get()) return
        val server = try {
            ServerSocket(0)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to open Quick Share ServerSocket", t)
            return
        }
        receiveServerSocket = server
        receiveActive.set(true)

        getOrCreateReceiveQrUrl()
        val endpointId = QuickShareServiceName.generateEndpointId(random)
        val info = buildLocalEndpointInfo()
        nsdTransport.startAdvertising(endpointId, server.localPort, info.toBase64Url())

        if (preferences.isFastInitEnabled) {
            fastInitManager.startScanning(object : BleFastInitManager.FastInitListener {
                override fun onFastInitDetected(type: FastInitBeacon.Type, rssi: Int) {
                    if (type == FastInitBeacon.Type.NOTIFY && receiveSurfaces.none { it.state == SharingClient.ACTIVITY_RECEIVE }) {
                        showFastInitNotification()
                    }
                }
            })
        }

        acceptThread = Thread({
            while (receiveActive.get() && !server.isClosed) {
                val clientSocket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                ioExecutor.execute { handleIncomingConnection(clientSocket) }
            }
        }, "QuickShareAccept").apply { start() }
    }

    @Synchronized
    fun stopReceiving() {
        if (!receiveActive.compareAndSet(true, false)) return
        nsdTransport.stopAdvertising()
        fastInitManager.stopScanning()
        runCatching { receiveServerSocket?.close() }
        receiveServerSocket = null
        acceptThread = null
        for (pending in pendingIncoming.values) {
            pending.cancelled.set(true)
            pending.complete(ConnectionResponseFrame.Status.REJECT)
        }
        pendingIncoming.clear()
    }

    fun sendPayload(
        target: ShareTarget,
        files: List<FileAttachment>,
        texts: List<TextAttachment>,
        wifiCredentials: List<WifiCredentialsAttachment>
    ) {
        val record = discoveredById[target.id]
            ?: throw IllegalArgumentException("Unknown or expired ShareTarget ${target.id}")
        val outgoing = buildOutgoingAttachments(files, texts, wifiCredentials)
        if (outgoing.isEmpty()) {
            throw IllegalArgumentException("At least one valid attachment is required")
        }

        val cancelFlag = AtomicBoolean(false)
        activeOutgoingCancellations[target.id] = cancelFlag

        ioExecutor.execute {
            notifySendUpdate(target, TransferMetadata.Builder(TransferMetadata.Status.CONNECTING).build())
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(record.host, record.port), SOCKET_CONNECT_TIMEOUT_MS)
                    socket.soTimeout = SOCKET_IO_TIMEOUT_MS
                    val endpointId = QuickShareServiceName.generateEndpointId(random)
                    QuickShareProtocolSession.send(
                        input = socket.getInputStream(),
                        output = socket.getOutputStream(),
                        localEndpointId = endpointId,
                        localEndpointInfo = buildLocalEndpointInfo(),
                        attachments = outgoing,
                        qrPrivateKey = scannedPeerQrPrivateKey,
                        callbacks = object : QuickShareProtocolSession.SenderCallbacks {
                            override fun onPinGenerated(pinCode: String) {
                                notifySendUpdate(
                                    target,
                                    TransferMetadata.Builder(TransferMetadata.Status.CONNECTING)
                                        .setToken(pinCode)
                                        .build()
                                )
                            }

                            override fun onWaitingForPeerAcceptance() {
                                notifySendUpdate(
                                    target,
                                    TransferMetadata.Builder(TransferMetadata.Status.AWAITING_REMOTE_ACCEPTANCE)
                                        .build()
                                )
                            }

                            override fun onProgress(bytesTransferred: Long, totalBytes: Long) {
                                val pct = if (totalBytes > 0L) {
                                    (bytesTransferred.toFloat() / totalBytes.toFloat()) * 100f
                                } else {
                                    100f
                                }
                                notifySendUpdate(
                                    target,
                                    TransferMetadata.Builder(TransferMetadata.Status.IN_PROGRESS)
                                        .setProgress(pct.coerceIn(0f, 100f))
                                        .build()
                                )
                            }
                        },
                        random = random,
                        cancelled = cancelFlag
                    )
                }
                notifySendUpdate(
                    target,
                    TransferMetadata.Builder(TransferMetadata.Status.COMPLETE)
                        .setProgress(100f)
                        .build()
                )
            } catch (e: QuickShareProtocolSession.TransferRejectedException) {
                val status = when (e.status) {
                    ConnectionResponseFrame.Status.REJECT -> TransferMetadata.Status.REJECTED
                    ConnectionResponseFrame.Status.NOT_ENOUGH_SPACE -> TransferMetadata.Status.NOT_ENOUGH_SPACE
                    ConnectionResponseFrame.Status.TIMED_OUT -> TransferMetadata.Status.TIMED_OUT
                    ConnectionResponseFrame.Status.UNSUPPORTED_ATTACHMENT_TYPE -> TransferMetadata.Status.UNSUPPORTED_ATTACHMENT_TYPE
                    else -> TransferMetadata.Status.FAILED
                }
                notifySendUpdate(target, TransferMetadata.Builder(status).build())
            } catch (t: Throwable) {
                Log.w(TAG, "Quick Share send failed to ${record.endpointId}", t)
                val status = if (cancelFlag.get()) TransferMetadata.Status.CANCELLED else TransferMetadata.Status.FAILED
                notifySendUpdate(target, TransferMetadata.Builder(status).build())
            } finally {
                activeOutgoingCancellations.remove(target.id)
            }
        }
    }

    fun accept(target: ShareTarget) {
        pendingIncoming[target.id]?.complete(ConnectionResponseFrame.Status.ACCEPT)
        cancelNotification(NOTIFICATION_INCOMING_BASE + target.id.toInt())
    }

    fun reject(target: ShareTarget) {
        pendingIncoming[target.id]?.complete(ConnectionResponseFrame.Status.REJECT)
        cancelNotification(NOTIFICATION_INCOMING_BASE + target.id.toInt())
    }

    fun cancel(target: ShareTarget) {
        activeOutgoingCancellations[target.id]?.set(true)
        pendingIncoming[target.id]?.let {
            it.cancelled.set(true)
            it.complete(ConnectionResponseFrame.Status.REJECT)
        }
        cancelNotification(NOTIFICATION_INCOMING_BASE + target.id.toInt())
    }

    private fun startSendDiscovery() {
        nsdTransport.startDiscovery(object : NsdSharingTransport.DiscoveryListener {
            override fun onServiceResolved(service: NsdSharingTransport.DiscoveredService) {
                val info = service.endpointInfo ?: return
                val target = toShareTarget(service.endpointId, info) ?: return
                val existing = discoveredByEndpoint[service.endpointId]
                val finalTarget = if (existing != null) {
                    ShareTarget.Builder(existing.targetId)
                        .setDeviceName(target.deviceName)
                        .setDeviceType(target.deviceType)
                        .setIsKnown(target.isKnown)
                        .setVendorId(target.vendorId)
                        .build()
                } else {
                    target
                }
                val record = DiscoveredTargetRecord(
                    targetId = finalTarget.id,
                    endpointId = service.endpointId,
                    host = service.host,
                    port = service.port,
                    shareTarget = finalTarget
                )
                discoveredByEndpoint[service.endpointId] = record
                discoveredById[record.targetId] = record

                for (surface in sendSurfaces) {
                    runCatching {
                        if (existing != null) {
                            surface.discoveryCallback.onShareTargetUpdated(finalTarget)
                        } else {
                            surface.discoveryCallback.onShareTargetDiscovered(finalTarget)
                        }
                    }
                }
            }

            override fun onServiceLost(serviceName: String, endpointId: String?) {
                val id = endpointId ?: return
                val removed = discoveredByEndpoint.remove(id) ?: return
                discoveredById.remove(removed.targetId)
                for (surface in sendSurfaces) {
                    runCatching { surface.discoveryCallback.onShareTargetLost(removed.shareTarget) }
                }
            }
        })
    }

    private fun refreshDiscoveredTargetsForQr() {
        val qrBytes = scannedPeerQrKeyBytes ?: return
        for ((epId, rec) in discoveredByEndpoint) {
            // If an endpoint was previously skipped as hidden without QR, full re-resolve picks it up on next browse update
            if (rec.shareTarget.isKnown) continue
            discoveredByEndpoint[epId] = rec
        }
    }

    private fun toShareTarget(endpointId: String, info: QuickShareEndpointInfo): ShareTarget? {
        val qrKey = scannedPeerQrKeyBytes
        val resolvedName = if (info.isVisible) {
            info.deviceName
        } else {
            qrKey?.let { QuickShareQrCodec.matchQrAdvertisement(info, it) }
        }
        if (resolvedName.isNullOrBlank()) return null

        val isKnownQr = qrKey != null && QuickShareQrCodec.matchQrAdvertisement(info, qrKey) != null
        return ShareTarget.Builder(nextTargetId.getAndIncrement())
            .setDeviceName(resolvedName)
            .setDeviceType(toPublicDeviceType(info.deviceType.code))
            .setIsIncoming(false)
            .setIsKnown(isKnownQr)
            .setVendorId(info.vendorId)
            .build()
    }

    private fun handleIncomingConnection(socket: Socket) {
        var target: ShareTarget? = null
        var pending: PendingIncomingDecision? = null
        try {
            socket.soTimeout = SOCKET_IO_TIMEOUT_MS
            val targetId = nextTargetId.getAndIncrement()
            val completedTexts = ArrayList<ReceivedTextContent>()
            val completedWifis = ArrayList<ReceivedWifiContent>()

            QuickShareProtocolSession.receive(
                input = socket.getInputStream(),
                output = socket.getOutputStream(),
                qrPublicKeyBytes = qrPublicKeyBytes,
                callbacks = object : QuickShareProtocolSession.ReceiverCallbacks<StorageSaveHelper.IncomingSink> {
                    override fun onIntroduction(introduction: IncomingIntroduction): ConnectionResponseFrame.Status {
                        val summary = formatIntroductionSummary(introduction)
                        val extras = Bundle().apply {
                            putString(EXTRA_ATTACHMENT_SUMMARY, summary)
                            putLong(EXTRA_TOTAL_BYTES, introduction.totalBytes)
                            putString(EXTRA_PIN_CODE, introduction.pinCode)
                            putBoolean(EXTRA_QR_VERIFIED, introduction.qrVerified)
                        }
                        val t = ShareTarget.Builder(targetId)
                            .setDeviceName(introduction.peerName)
                            .setDeviceType(toPublicDeviceType(introduction.peerDeviceType.code))
                            .setIsIncoming(true)
                            .setIsKnown(introduction.qrVerified)
                            .setExtras(extras)
                            .build()
                        target = t
                        val decisionHolder = PendingIncomingDecision(t, introduction)
                        pending = decisionHolder
                        pendingIncoming[t.id] = decisionHolder

                        notifyReceiveUpdate(
                            t,
                            TransferMetadata.Builder(TransferMetadata.Status.AWAITING_LOCAL_CONFIRMATION)
                                .setToken(introduction.pinCode)
                                .build()
                        )
                        if (receiveSurfaces.none { it.state == SharingClient.ACTIVITY_RECEIVE }) {
                            showIncomingPromptNotification(t, introduction, summary)
                        }

                        return try {
                            decisionHolder.await(ACCEPT_TIMEOUT_SECONDS)
                        } catch (_: Exception) {
                            ConnectionResponseFrame.Status.TIMED_OUT
                        }
                    }

                    override fun openFileSink(fileMeta: IncomingFileMeta): Pair<StorageSaveHelper.IncomingSink, OutputStream> {
                        return StorageSaveHelper.openIncomingFile(
                            appContext,
                            fileMeta.fileName,
                            fileMeta.mimeType,
                            preferences.useSystemDownloads
                        )
                    }

                    override fun onFileCompleted(
                        handle: StorageSaveHelper.IncomingSink,
                        fileMeta: IncomingFileMeta
                    ) {
                        StorageSaveHelper.commitIncomingFile(appContext, handle)
                    }

                    override fun onFileAborted(handle: StorageSaveHelper.IncomingSink) {
                        StorageSaveHelper.abortIncomingFile(appContext, handle)
                    }

                    override fun onTextReceived(text: ReceivedTextContent) {
                        completedTexts += text
                    }

                    override fun onWifiReceived(wifi: ReceivedWifiContent) {
                        completedWifis += wifi
                    }

                    override fun onProgress(bytesReceived: Long, totalBytes: Long) {
                        val t = target ?: return
                        val pct = if (totalBytes > 0L) {
                            (bytesReceived.toFloat() / totalBytes.toFloat()) * 100f
                        } else {
                            100f
                        }
                        notifyReceiveUpdate(
                            t,
                            TransferMetadata.Builder(TransferMetadata.Status.IN_PROGRESS)
                                .setProgress(pct.coerceIn(0f, 100f))
                                .build()
                        )
                    }
                },
                random = random,
                cancelled = pending?.cancelled ?: AtomicBoolean(false)
            )

            val doneTarget = target
            if (doneTarget != null) {
                val resultBundle = Bundle(doneTarget.extras).apply {
                    if (completedTexts.isNotEmpty()) {
                        putString(EXTRA_RECEIVED_TEXT, completedTexts.first().text)
                    }
                    if (completedWifis.isNotEmpty()) {
                        putString(EXTRA_RECEIVED_WIFI_SSID, completedWifis.first().ssid)
                        putString(EXTRA_RECEIVED_WIFI_PASSWORD, completedWifis.first().password)
                    }
                }
                val enriched = ShareTarget.Builder(doneTarget.id)
                    .setDeviceName(doneTarget.deviceName)
                    .setDeviceType(doneTarget.deviceType)
                    .setIsIncoming(true)
                    .setIsKnown(doneTarget.isKnown)
                    .setExtras(resultBundle)
                    .build()
                notifyReceiveUpdate(
                    enriched,
                    TransferMetadata.Builder(TransferMetadata.Status.COMPLETE)
                        .setProgress(100f)
                        .build()
                )
                showCompletedNotification(enriched, completedTexts.firstOrNull(), completedWifis.firstOrNull())
            }
        } catch (e: QuickShareProtocolSession.TransferRejectedException) {
            target?.let {
                val status = when (e.status) {
                    ConnectionResponseFrame.Status.REJECT -> TransferMetadata.Status.REJECTED
                    ConnectionResponseFrame.Status.TIMED_OUT -> TransferMetadata.Status.TIMED_OUT
                    ConnectionResponseFrame.Status.NOT_ENOUGH_SPACE -> TransferMetadata.Status.NOT_ENOUGH_SPACE
                    else -> TransferMetadata.Status.FAILED
                }
                notifyReceiveUpdate(it, TransferMetadata.Builder(status).build())
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Incoming Quick Share session failed", t)
            target?.let {
                val status = if (pending?.cancelled?.get() == true) {
                    TransferMetadata.Status.CANCELLED
                } else {
                    TransferMetadata.Status.FAILED
                }
                notifyReceiveUpdate(it, TransferMetadata.Builder(status).build())
            }
        } finally {
            target?.let { pendingIncoming.remove(it.id) }
            runCatching { socket.close() }
        }
    }

    private fun buildOutgoingAttachments(
        files: List<FileAttachment>,
        texts: List<TextAttachment>,
        wifiCredentials: List<WifiCredentialsAttachment>
    ): List<OutgoingAttachment> {
        val result = ArrayList<OutgoingAttachment>(files.size + texts.size + wifiCredentials.size)
        for (file in files) {
            val uri = file.uri
            var size = file.size
            var name = file.fileName
            var mime = file.mimeType
            if (size <= 0L || name.isBlank()) {
                appContext.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0 && name.isBlank()) {
                            name = cursor.getString(nameIdx) ?: "shared_file"
                        }
                        if (sizeIdx >= 0 && size <= 0L) {
                            size = cursor.getLong(sizeIdx)
                        }
                    }
                }
                if (mime == "application/octet-stream") {
                    mime = appContext.contentResolver.getType(uri) ?: mime
                }
            }
            val safeSize = if (size > 0L) size else measureStreamLength(uri)
            result += OutgoingAttachment.FileAttachment(
                payloadId = if (file.id != 0L) file.id else (random.nextLong() ushr 1).coerceAtLeast(1L),
                fileName = name.ifBlank { "shared_file" },
                mimeType = mime.ifBlank { "application/octet-stream" },
                size = safeSize,
                parentFolder = file.parentFolder
            ) {
                appContext.contentResolver.openInputStream(uri)
                    ?: throw IOException("Cannot open input stream for $uri")
            }
        }
        for (text in texts) {
            val type = when (text.type) {
                TextAttachment.Type.URL -> TextMetadata.Type.URL
                TextAttachment.Type.ADDRESS -> TextMetadata.Type.ADDRESS
                TextAttachment.Type.PHONE_NUMBER -> TextMetadata.Type.PHONE_NUMBER
                else -> TextMetadata.Type.TEXT
            }
            result += OutgoingAttachment.TextAttachment(
                payloadId = if (text.id != 0L) text.id else (random.nextLong() ushr 1).coerceAtLeast(1L),
                textTitle = text.textTitle ?: "Text",
                textBody = text.textBody,
                textType = type
            )
        }
        for (wifi in wifiCredentials) {
            val sec = when (wifi.securityType) {
                WifiCredentialsAttachment.SecurityType.OPEN -> WifiCredentialsMetadata.SecurityType.OPEN
                WifiCredentialsAttachment.SecurityType.WPA_PSK -> WifiCredentialsMetadata.SecurityType.WPA_PSK
                WifiCredentialsAttachment.SecurityType.WEP -> WifiCredentialsMetadata.SecurityType.WEP
                WifiCredentialsAttachment.SecurityType.SAE -> WifiCredentialsMetadata.SecurityType.SAE
                else -> WifiCredentialsMetadata.SecurityType.WPA_PSK
            }
            result += OutgoingAttachment.WifiAttachment(
                payloadId = if (wifi.id != 0L) wifi.id else (random.nextLong() ushr 1).coerceAtLeast(1L),
                ssid = wifi.ssid,
                securityType = sec,
                password = wifi.password,
                hiddenSsid = wifi.isHidden
            )
        }
        return result
    }

    private fun measureStreamLength(uri: android.net.Uri): Long {
        return appContext.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
            }
            total
        } ?: 0L
    }

    private fun buildLocalEndpointInfo(): QuickShareEndpointInfo {
        val visible = preferences.visibility == Visibility.VISIBILITY_EVERYONE
        val qrKey = qrPublicKeyBytes
        val name = preferences.deviceName
        val qrData = when {
            visible && qrKey != null -> QuickShareQrCodec.deriveAdvertisingToken(qrKey)
            !visible && qrKey != null -> QuickShareQrCodec.encryptHiddenDeviceName(name, qrKey, random)
            else -> null
        }
        val salt = ByteArray(16).apply { random.nextBytes(this) }
        return QuickShareEndpointInfo(
            isVisible = visible,
            deviceType = preferences.localDeviceType(),
            saltAndKey = salt,
            deviceName = if (visible) name else null,
            qrCodeData = qrData
        )
    }

    private fun notifySendUpdate(target: ShareTarget, meta: TransferMetadata) {
        for (surface in sendSurfaces) {
            try {
                surface.transferCallback.onTransferUpdate(target, meta)
            } catch (_: RemoteException) {
                sendSurfaces.remove(surface)
            }
        }
    }

    private fun notifyReceiveUpdate(target: ShareTarget, meta: TransferMetadata) {
        for (surface in receiveSurfaces) {
            try {
                surface.transferCallback.onTransferUpdate(target, meta)
            } catch (_: RemoteException) {
                receiveSurfaces.remove(surface)
            }
        }
    }

    private fun formatIntroductionSummary(intro: IncomingIntroduction): String {
        val parts = ArrayList<String>()
        if (intro.files.size == 1) {
            parts += intro.files.first().fileName
        } else if (intro.files.isNotEmpty()) {
            parts += "${intro.files.size} files"
        }
        if (intro.texts.isNotEmpty()) {
            parts += if (intro.texts.size == 1) "text snippet" else "${intro.texts.size} texts"
        }
        if (intro.wifiCredentials.isNotEmpty()) {
            parts += "Wi-Fi (${intro.wifiCredentials.first().ssid})"
        }
        val sizeStr = if (intro.totalBytes > 0) {
            " (${Formatter.formatShortFileSize(appContext, intro.totalBytes)})"
        } else {
            ""
        }
        return parts.joinToString(", ") + sizeStr
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                appContext.getString(R.string.quick_share_title),
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun showIncomingPromptNotification(
        target: ShareTarget,
        intro: IncomingIntroduction,
        summary: String
    ) {
        ensureNotificationChannel()
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val intent = Intent(appContext, QuickShareReceiveActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(QuickShareReceiveActivity.EXTRA_TARGET_ID, target.id)
            putExtra(QuickShareReceiveActivity.EXTRA_PEER_NAME, intro.peerName)
            putExtra(QuickShareReceiveActivity.EXTRA_PIN_CODE, intro.pinCode)
            putExtra(QuickShareReceiveActivity.EXTRA_SUMMARY, summary)
        }
        val pi = PendingIntent.getActivity(
            appContext,
            NOTIFICATION_INCOMING_BASE + target.id.toInt(),
            intent,
            pendingIntentFlags()
        )
        val notif = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_quick_share)
            .setContentTitle(appContext.getString(R.string.quick_share_incoming_title, intro.peerName))
            .setContentText("$summary • PIN ${intro.pinCode}")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(NOTIFICATION_INCOMING_BASE + target.id.toInt(), notif) }
    }

    private fun showCompletedNotification(
        target: ShareTarget,
        text: ReceivedTextContent?,
        wifi: ReceivedWifiContent?
    ) {
        ensureNotificationChannel()
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val detail = when {
            text != null -> text.text
            wifi != null -> appContext.getString(R.string.quick_share_wifi_received, wifi.ssid)
            else -> appContext.getString(R.string.quick_share_saved_to_downloads)
        }
        val notif = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_quick_share)
            .setContentTitle(appContext.getString(R.string.quick_share_transfer_complete_from, target.deviceName))
            .setContentText(detail)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIFICATION_COMPLETE_BASE + target.id.toInt(), notif) }
    }

    private fun showFastInitNotification() {
        ensureNotificationChannel()
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val intent = Intent(appContext, QuickShareReceiveActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(appContext, NOTIFICATION_FAST_INIT, intent, pendingIntentFlags())
        val notif = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_quick_share)
            .setContentTitle(appContext.getString(R.string.quick_share_nearby_device_sharing))
            .setContentText(appContext.getString(R.string.quick_share_tap_to_receive))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(NOTIFICATION_FAST_INIT, notif) }
    }

    private fun cancelNotification(id: Int) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(id) }
    }

    private fun pendingIntentFlags(): Int {
        val base = PendingIntent.FLAG_UPDATE_CURRENT
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) base or PendingIntent.FLAG_IMMUTABLE else base
    }

    companion object {
        private const val TAG = "NearbySharingEngine"
        private const val NOTIFICATION_CHANNEL_ID = "quick_share"
        private const val NOTIFICATION_INCOMING_BASE = 72000
        private const val NOTIFICATION_COMPLETE_BASE = 73000
        private const val NOTIFICATION_FAST_INIT = 71001
        private const val SOCKET_CONNECT_TIMEOUT_MS = 10_000
        private const val SOCKET_IO_TIMEOUT_MS = 30_000
        private const val ACCEPT_TIMEOUT_SECONDS = 60L

        const val EXTRA_ATTACHMENT_SUMMARY = "attachment_summary"
        const val EXTRA_TOTAL_BYTES = "total_bytes"
        const val EXTRA_PIN_CODE = "pin_code"
        const val EXTRA_QR_VERIFIED = "qr_verified"
        const val EXTRA_RECEIVED_TEXT = "received_text"
        const val EXTRA_RECEIVED_WIFI_SSID = "received_wifi_ssid"
        const val EXTRA_RECEIVED_WIFI_PASSWORD = "received_wifi_password"

        @Volatile
        private var instance: NearbySharingEngine? = null

        fun getInstance(context: Context): NearbySharingEngine {
            return instance ?: synchronized(this) {
                instance ?: NearbySharingEngine(context).also { instance = it }
            }
        }

        private fun toPublicDeviceType(protoCode: Int): Int = when (protoCode) {
            1 -> DeviceType.PHONE
            2 -> DeviceType.TABLET
            3 -> DeviceType.LAPTOP
            else -> DeviceType.UNKNOWN
        }
    }
}
