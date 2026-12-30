/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build.VERSION.SDK_INT
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.nearby.sharing.ShareTarget
import com.google.android.gms.nearby.sharing.SharingClient
import com.google.android.gms.nearby.sharing.SharingStatusCodes
import com.google.android.gms.nearby.sharing.TransferMetadata
import com.google.android.gms.nearby.sharing.Visibility
import com.google.android.gms.nearby.sharing.internal.IShareTargetDiscoveredCallback
import com.google.android.gms.nearby.sharing.internal.ITransferUpdateCallback
import org.microg.gms.nearby.core.R
import org.microg.gms.nearby.sharing.protocol.EndpointInfo
import org.microg.gms.nearby.sharing.protocol.PhysicalEndpointChannel
import org.microg.gms.nearby.sharing.protocol.QrPairingCodec
import org.microg.gms.nearby.sharing.protocol.QrReceiverKeyContext
import org.microg.gms.nearby.sharing.protocol.QrSenderKeyContext
import org.microg.gms.nearby.sharing.protocol.QuickShareConstants
import org.microg.gms.nearby.sharing.protocol.QuickShareSession
import org.microg.gms.nearby.sharing.protocol.SessionOutcomeStatus
import org.microg.gms.nearby.sharing.transport.BleDiscoveryTransport
import org.microg.gms.nearby.sharing.transport.BluetoothRfcommTransport
import org.microg.gms.nearby.sharing.transport.CompositeBandwidthUpgradeManager
import org.microg.gms.nearby.sharing.transport.DiscoveredQuickShareTarget
import org.microg.gms.nearby.sharing.transport.LanMdnsTransport
import org.microg.gms.nearby.sharing.transport.WifiAwareUpgradeTransport
import org.microg.gms.nearby.sharing.transport.WifiDirectUpgradeTransport
import org.microg.gms.nearby.sharing.ui.QuickShareReceiveActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class NearbySharingController private constructor(
    private val appContext: Context,
) {
    val preferences = QuickSharePreferences(appContext)

    private val lanTransport = LanMdnsTransport(appContext)
    private val bleTransport = BleDiscoveryTransport(appContext)
    private val rfcommTransport = BluetoothRfcommTransport(appContext)
    private val wifiDirectTransport = WifiDirectUpgradeTransport(appContext)
    private val wifiAwareTransport = WifiAwareUpgradeTransport(appContext)
    private val bwuManager = CompositeBandwidthUpgradeManager(
        lanTransport = lanTransport,
        wifiDirectTransport = wifiDirectTransport,
        wifiAwareTransport = wifiAwareTransport,
        preferWifiAware = { preferences.preferWifiAware },
    )

    private val ioExecutor: ExecutorService = Executors.newCachedThreadPool()
    private val targetIdGenerator = AtomicLong(1000L)

    private data class SendSurfaceRegistration(
        val transferCallback: ITransferUpdateCallback,
        val discoveryCallback: IShareTargetDiscoveredCallback,
        val state: Int,
    )

    private data class ReceiveSurfaceRegistration(
        val transferCallback: ITransferUpdateCallback,
        val state: Int,
    )

    private class PendingIncomingConfirmation(
        val targetId: Long,
        val latch: CountDownLatch = CountDownLatch(1),
        @Volatile var accepted: Boolean = false,
    )

    private val surfaceLock = Any()
    private val sendSurfaces = LinkedHashMap<IBinder, SendSurfaceRegistration>()
    private val receiveSurfaces = LinkedHashMap<IBinder, ReceiveSurfaceRegistration>()

    private val discoveryLock = Any()
    private val discoveredByEndpoint = LinkedHashMap<String, DiscoveredQuickShareTarget>()
    private val completedTargetsById = LinkedHashMap<Long, ShareTarget>()
    private val cancelTokensByTargetId = LinkedHashMap<Long, AtomicBoolean>()
    private val pendingConfirmations = LinkedHashMap<Long, PendingIncomingConfirmation>()

    @Volatile
    private var localEndpointId: String = QuickShareConstants.generateEndpointId()

    @Volatile
    private var localDeviceToken: ByteArray = EndpointInfo.randomDeviceToken()

    @Volatile
    private var activeQrSenderKey: QrSenderKeyContext? = null

    @Volatile
    private var activeQrReceiverKey: QrReceiverKeyContext? = null

    @Volatile
    private var advertisingActive = false

    @Volatile
    private var scanningActive = false

    fun registerSendSurface(
        transferCallback: ITransferUpdateCallback,
        discoveryCallback: IShareTargetDiscoveredCallback,
        state: Int,
    ) {
        val binder = transferCallback.asBinder()
        val deathRecipient = IBinder.DeathRecipient { unregisterSendSurface(transferCallback) }
        runCatching { binder.linkToDeath(deathRecipient, 0) }
        synchronized(surfaceLock) {
            sendSurfaces[binder] = SendSurfaceRegistration(transferCallback, discoveryCallback, state)
        }
        val snapshot = synchronized(discoveryLock) { discoveredByEndpoint.values.toList() }
        for (item in snapshot) {
            runCatching { discoveryCallback.onShareTargetDiscovered(item.toShareTarget()) }
        }
        refreshRadioState()
    }

    fun unregisterSendSurface(transferCallback: ITransferUpdateCallback) {
        synchronized(surfaceLock) {
            sendSurfaces.remove(transferCallback.asBinder())
        }
        refreshRadioState()
    }

    fun registerReceiveSurface(transferCallback: ITransferUpdateCallback, state: Int) {
        val binder = transferCallback.asBinder()
        val deathRecipient = IBinder.DeathRecipient { unregisterReceiveSurface(transferCallback) }
        runCatching { binder.linkToDeath(deathRecipient, 0) }
        synchronized(surfaceLock) {
            receiveSurfaces[binder] = ReceiveSurfaceRegistration(transferCallback, state)
        }
        refreshRadioState()
    }

    fun unregisterReceiveSurface(transferCallback: ITransferUpdateCallback) {
        synchronized(surfaceLock) {
            receiveSurfaces.remove(transferCallback.asBinder())
        }
        refreshRadioState()
    }

    fun generateOrGetReceiverQrUrl(): String {
        val senderCtx = QrPairingCodec.generateSenderKeyContext()
        // When the local device displays a QR code to receive, the peer scanning it acts as QR verifier or signer:
        // In official Quick Share, the receiver generates/displays a QR keypair or scans sender's QR URL.
        // Supporting both: `getQrCodeUrl()` generates a fresh keypair whose public key URL is shown as QR
        // AND registers its public-key context so incoming QR-signed handshakes verify automatically, while
        // also keeping `activeQrSenderKey` if the local user instead shares outward after scanning!
        activeQrSenderKey = senderCtx
        activeQrReceiverKey = QrPairingCodec.parseQrUrl(senderCtx.qrUrl)
        refreshRadioState(forceRestartAdvertising = true)
        return senderCtx.qrUrl
    }

    fun applyScannedQrUrl(qrCodeUrl: String): Boolean {
        val parsed = QrPairingCodec.parseQrUrl(qrCodeUrl) ?: return false
        activeQrReceiverKey = parsed
        refreshRadioState(forceRestartAdvertising = true)
        return true
    }

    fun refreshRadioState(forceRestartAdvertising: Boolean = false) {
        val hasForegroundSender = synchronized(surfaceLock) {
            sendSurfaces.values.any { it.state == SharingClient.SEND_SURFACE_FOREGROUND }
        }
        val hasForegroundReceiver = synchronized(surfaceLock) {
            receiveSurfaces.values.any { it.state == SharingClient.RECEIVE_SURFACE_FOREGROUND }
        }

        val shouldAdvertise = (preferences.enabled &&
                (preferences.visibility != Visibility.VISIBILITY_HIDDEN || activeQrReceiverKey != null)) ||
                hasForegroundReceiver ||
                activeQrReceiverKey != null

        if (shouldAdvertise) {
            if (!advertisingActive || forceRestartAdvertising) {
                startReceiverAdvertising()
            }
        } else if (advertisingActive) {
            stopReceiverAdvertising()
        }

        if (hasForegroundSender && !scanningActive) {
            startSenderDiscovery()
        } else if (!hasForegroundSender && scanningActive) {
            stopSenderDiscovery()
        }
    }

    private fun buildLocalEndpointInfo(): EndpointInfo {
        val vis = preferences.visibility
        val hasForegroundReceiver = synchronized(surfaceLock) {
            receiveSurfaces.values.any { it.state == SharingClient.RECEIVE_SURFACE_FOREGROUND }
        }
        val isVisible = vis == Visibility.VISIBILITY_EVERYONE ||
                vis == Visibility.VISIBILITY_ALL_CONTACTS ||
                vis == Visibility.VISIBILITY_YOUR_DEVICES ||
                hasForegroundReceiver

        val tlvs = LinkedHashMap<Int, ByteArray>()
        activeQrReceiverKey?.let { qrCtx ->
            tlvs[QuickShareConstants.TLV_TYPE_QR_DATA] = qrCtx.buildTlvPayload(
                deviceName = preferences.deviceName,
                isVisible = isVisible,
            )
        }

        return EndpointInfo(
            version = 0,
            isVisible = isVisible,
            deviceType = preferences.localDeviceType(),
            deviceToken = localDeviceToken,
            deviceName = preferences.deviceName,
            tlvs = tlvs,
        )
    }

    private fun startReceiverAdvertising() {
        stopReceiverAdvertising()
        localEndpointId = QuickShareConstants.generateEndpointId()
        localDeviceToken = EndpointInfo.randomDeviceToken()
        val info = buildLocalEndpointInfo()

        val lanStarted = lanTransport.startAdvertising(localEndpointId, info) { channel ->
            handleIncomingConnection(channel)
        }
        val btStarted = rfcommTransport.startServer(
            endpointId = localEndpointId,
            endpointInfo = info,
            mutateAdapterNameForClassicDiscovery = false,
        ) { channel ->
            handleIncomingConnection(channel)
        }
        val bleStarted = bleTransport.startNearbyAdvertising(localEndpointId, info)
        advertisingActive = lanStarted || btStarted || bleStarted
        Log.d(TAG, "Quick Share advertising active=$advertisingActive (lan=$lanStarted, bt=$btStarted, ble=$bleStarted)")
    }

    private fun stopReceiverAdvertising() {
        advertisingActive = false
        lanTransport.stopAdvertising()
        rfcommTransport.stopServer()
        bleTransport.stopNearbyAdvertising()
    }

    private fun startSenderDiscovery() {
        stopSenderDiscovery()
        synchronized(discoveryLock) {
            discoveredByEndpoint.clear()
        }
        scanningActive = true
        if (preferences.fastInitEnabled) {
            bleTransport.startFastInitAdvertising()
        }
        lanTransport.startDiscovery(
            localEndpointId = localEndpointId,
            onFound = { found ->
                upsertDiscoveredEndpoint(
                    endpointId = found.endpointId,
                    endpointInfo = found.endpointInfo,
                    lanHost = found.host,
                    lanPort = found.port,
                    btMac = null,
                )
            },
            onLost = { lostId ->
                removeDiscoveredEndpoint(lostId)
            }
        )
        bleTransport.startScanning(
            localEndpointId = localEndpointId,
            onNearbyEndpointFound = { ble ->
                upsertDiscoveredEndpoint(
                    endpointId = ble.advertisement.endpointId,
                    endpointInfo = ble.advertisement.endpointInfo,
                    lanHost = null,
                    lanPort = 0,
                    btMac = ble.advertiserAddress,
                )
            },
        )
        rfcommTransport.startClassicDiscovery(localEndpointId) { bt ->
            upsertDiscoveredEndpoint(
                endpointId = bt.advertisement.endpointId,
                endpointInfo = bt.advertisement.endpointInfo,
                lanHost = null,
                lanPort = 0,
                btMac = bt.macAddress,
            )
        }
    }

    private fun stopSenderDiscovery() {
        scanningActive = false
        bleTransport.stopFastInitAdvertising()
        bleTransport.stopScanning()
        rfcommTransport.stopClassicDiscovery()
        lanTransport.stopDiscovery()
    }

    private fun upsertDiscoveredEndpoint(
        endpointId: String,
        endpointInfo: EndpointInfo?,
        lanHost: java.net.InetAddress?,
        lanPort: Int,
        btMac: String?,
    ) {
        val qrSender = activeQrSenderKey
        val tlvQr = endpointInfo?.tlvs?.get(QuickShareConstants.TLV_TYPE_QR_DATA)
        val qrDecryptedName = if (qrSender != null && tlvQr != null) {
            qrSender.decryptHiddenEndpointName(tlvQr)
        } else {
            null
        }
        val qrMatched = qrSender != null && tlvQr != null && qrSender.matchesReceiverTlv(tlvQr)

        val resolvedName = endpointInfo?.deviceName?.takeIf { it.isNotBlank() }
            ?: qrDecryptedName?.takeIf { it.isNotBlank() }

        var isNew = false
        val updated: DiscoveredQuickShareTarget
        synchronized(discoveryLock) {
            val existing = discoveredByEndpoint[endpointId]
            if (existing == null) {
                // Skip hidden non-QR endpoints whose name cannot be resolved
                if (resolvedName == null && !qrMatched && endpointInfo != null && !endpointInfo.isVisible) {
                    return
                }
                isNew = true
                updated = DiscoveredQuickShareTarget(
                    id = targetIdGenerator.incrementAndGet(),
                    endpointId = endpointId,
                    deviceName = resolvedName ?: "Nearby device ($endpointId)",
                    deviceType = endpointInfo?.deviceType ?: ShareTarget.DEVICE_TYPE_PHONE,
                    endpointInfo = endpointInfo,
                    lanHost = lanHost,
                    lanPort = lanPort,
                    bluetoothAddress = btMac,
                    qrMatched = qrMatched,
                )
            } else {
                updated = existing.copy(
                    deviceName = resolvedName ?: existing.deviceName,
                    deviceType = endpointInfo?.deviceType ?: existing.deviceType,
                    endpointInfo = endpointInfo ?: existing.endpointInfo,
                    lanHost = lanHost ?: existing.lanHost,
                    lanPort = if (lanPort > 0) lanPort else existing.lanPort,
                    bluetoothAddress = btMac ?: existing.bluetoothAddress,
                    qrMatched = existing.qrMatched || qrMatched,
                    lastSeenRealtimeMs = System.currentTimeMillis(),
                )
            }
            discoveredByEndpoint[endpointId] = updated
        }

        val shareTarget = updated.toShareTarget()
        val callbacks = synchronized(surfaceLock) { sendSurfaces.values.map { it.discoveryCallback } }
        for (cb in callbacks) {
            runCatching {
                if (isNew) cb.onShareTargetDiscovered(shareTarget) else cb.onShareTargetUpdated(shareTarget)
            }
        }
    }

    private fun removeDiscoveredEndpoint(endpointId: String) {
        val removed = synchronized(discoveryLock) {
            val cur = discoveredByEndpoint[endpointId] ?: return
            if (!cur.bluetoothAddress.isNullOrBlank()) {
                val cleared = cur.copy(lanHost = null, lanPort = 0)
                discoveredByEndpoint[endpointId] = cleared
                null
            } else {
                discoveredByEndpoint.remove(endpointId)
            }
        } ?: return

        val shareTarget = removed.toShareTarget()
        val callbacks = synchronized(surfaceLock) { sendSurfaces.values.map { it.discoveryCallback } }
        for (cb in callbacks) {
            runCatching { cb.onShareTargetLost(shareTarget) }
        }
    }

    fun sendToTarget(target: ShareTarget, shareIntent: Intent): Int {
        val discovered = synchronized(discoveryLock) {
            discoveredByEndpoint[target.endpointId]
                ?: discoveredByEndpoint.values.firstOrNull { it.id == target.id }
        } ?: return SharingStatusCodes.SHARING_TARGET_NOT_FOUND

        val parsed = ShareIntentParser.parse(appContext, shareIntent)
        if (parsed.isEmpty) return SharingStatusCodes.SHARING_TRANSFER_FAILED

        val cancelFlag = AtomicBoolean(false)
        synchronized(discoveryLock) {
            cancelTokensByTargetId[discovered.id] = cancelFlag
        }

        val uiTarget = ShareTarget(
            discovered.id,
            discovered.endpointId,
            discovered.deviceName,
            discovered.deviceType,
            false,
            discovered.qrMatched,
            discovered.qrMatched,
            parsed.summaryLabel(),
            parsed.totalBytes,
            emptyList(),
            parsed.texts.firstOrNull()?.text,
        )

        notifySendTransfer(
            uiTarget,
            TransferMetadata(
                TransferMetadata.STATUS_CONNECTING,
                0f,
                null,
                0L,
                parsed.totalBytes,
                false,
                null,
            )
        )

        ioExecutor.execute {
            var currentMedium: String? = null
            try {
                val channel = openOutgoingChannel(discovered)
                currentMedium = channel.mediumName
                val localInfo = EndpointInfo(
                    version = 0,
                    isVisible = true,
                    deviceType = preferences.localDeviceType(),
                    deviceToken = localDeviceToken,
                    deviceName = preferences.deviceName,
                )

                var pinToken: String? = null
                val outcome = QuickShareSession.runSender(
                    initialPhysicalChannel = channel,
                    localEndpointId = localEndpointId,
                    localEndpointInfo = localInfo,
                    files = parsed.files,
                    texts = parsed.texts,
                    qrSenderKey = activeQrSenderKey,
                    bwuProvider = bwuManager,
                    cancelled = cancelFlag,
                    onPinReady = { pin, _ ->
                        pinToken = pin
                    },
                    onAwaitingReceiverAcceptance = {
                        notifySendTransfer(
                            uiTarget,
                            TransferMetadata(
                                TransferMetadata.STATUS_AWAITING_REMOTE_ACCEPTANCE,
                                0f,
                                pinToken,
                                0L,
                                parsed.totalBytes,
                                false,
                                currentMedium,
                            )
                        )
                    },
                    onMediumUpgraded = { upgraded ->
                        currentMedium = upgraded
                    },
                    onProgress = { transferred, total ->
                        val pct = if (total > 0L) (transferred.toFloat() / total.toFloat()) * 100f else 0f
                        notifySendTransfer(
                            uiTarget,
                            TransferMetadata(
                                TransferMetadata.STATUS_IN_PROGRESS,
                                pct.coerceIn(0f, 100f),
                                pinToken,
                                transferred,
                                total,
                                false,
                                currentMedium,
                            )
                        )
                    }
                )

                val mappedStatus = mapOutcomeToTransferStatus(outcome.status)
                notifySendTransfer(
                    uiTarget,
                    TransferMetadata(
                        mappedStatus,
                        if (mappedStatus == TransferMetadata.STATUS_COMPLETE) 100f else 0f,
                        outcome.pinCode,
                        outcome.transferredBytes,
                        outcome.totalBytes,
                        true,
                        outcome.finalMedium ?: currentMedium,
                    )
                )
            } catch (e: Exception) {
                Log.w(TAG, "Outgoing Quick Share session failed", e)
                notifySendTransfer(
                    uiTarget,
                    TransferMetadata(
                        if (cancelFlag.get()) TransferMetadata.STATUS_CANCELLED else TransferMetadata.STATUS_FAILED,
                        0f,
                        null,
                        0L,
                        parsed.totalBytes,
                        true,
                        currentMedium,
                    )
                )
            } finally {
                synchronized(discoveryLock) {
                    cancelTokensByTargetId.remove(discovered.id)
                }
            }
        }
        return SharingStatusCodes.SUCCESS
    }

    private fun openOutgoingChannel(target: DiscoveredQuickShareTarget): PhysicalEndpointChannel {
        val lanHost = target.lanHost
        if (lanHost != null && target.lanPort > 0) {
            runCatching {
                return lanTransport.connect(lanHost, target.lanPort)
            }.onFailure {
                Log.w(TAG, "LAN connect to ${lanHost.hostAddress}:${target.lanPort} failed, trying Bluetooth", it)
            }
        }
        val btMac = target.bluetoothAddress
        if (!btMac.isNullOrBlank()) {
            return rfcommTransport.connect(btMac)
        }
        throw IllegalStateException("No reachable Wi-Fi LAN or Bluetooth RFCOMM address for ${target.endpointId}")
    }

    private fun handleIncomingConnection(channel: PhysicalEndpointChannel) {
        val targetId = targetIdGenerator.incrementAndGet()
        val cancelFlag = AtomicBoolean(false)
        synchronized(discoveryLock) {
            cancelTokensByTargetId[targetId] = cancelFlag
        }

        val store = ReceivedPayloadStore(appContext)
        var activeShareTarget = ShareTarget(
            targetId,
            "",
            "Nearby device",
            ShareTarget.DEVICE_TYPE_PHONE,
            true,
            false,
            false,
            null,
            0L,
            emptyList(),
            null,
        )
        var currentMedium: String? = channel.mediumName
        var currentPin: String? = null

        try {
            val outcome = QuickShareSession.runReceiver(
                initialPhysicalChannel = channel,
                sinkFactory = store,
                qrReceiverKey = activeQrReceiverKey,
                bwuProvider = bwuManager,
                preferBandwidthUpgrade = preferences.preferWifiAware,
                cancelled = cancelFlag,
                confirmIncomingOffer = { offer ->
                    currentPin = offer.pinCode
                    val summary = summarizeOffer(offer.files.size, offer.texts.size)
                    activeShareTarget = ShareTarget(
                        targetId,
                        offer.peerEndpointId,
                        offer.peerDeviceName,
                        offer.peerDeviceType,
                        true,
                        offer.qrVerified,
                        offer.qrVerified,
                        summary,
                        offer.totalBytes,
                        emptyList(),
                        null,
                    )
                    val pending = PendingIncomingConfirmation(targetId)
                    synchronized(discoveryLock) {
                        pendingConfirmations[targetId] = pending
                    }

                    notifyReceiveTransfer(
                        activeShareTarget,
                        TransferMetadata(
                            TransferMetadata.STATUS_AWAITING_LOCAL_CONFIRMATION,
                            0f,
                            offer.pinCode,
                            0L,
                            offer.totalBytes,
                            false,
                            currentMedium,
                        )
                    )
                    launchIncomingPromptUi(activeShareTarget, offer.pinCode, summary)

                    val awaited = pending.latch.await(60L, TimeUnit.SECONDS)
                    synchronized(discoveryLock) {
                        pendingConfirmations.remove(targetId)
                    }
                    awaited && pending.accepted && !cancelFlag.get()
                },
                onMediumUpgraded = { upgraded ->
                    currentMedium = upgraded
                },
                onProgress = { transferred, total ->
                    val pct = if (total > 0L) (transferred.toFloat() / total.toFloat()) * 100f else 0f
                    notifyReceiveTransfer(
                        activeShareTarget,
                        TransferMetadata(
                            TransferMetadata.STATUS_IN_PROGRESS,
                            pct.coerceIn(0f, 100f),
                            currentPin,
                            transferred,
                            total,
                            false,
                            currentMedium,
                        )
                    )
                }
            )

            val finalTarget = ShareTarget(
                activeShareTarget.id,
                activeShareTarget.endpointId,
                activeShareTarget.deviceName,
                activeShareTarget.deviceType,
                true,
                outcome.qrVerified,
                outcome.qrVerified,
                activeShareTarget.attachmentSummary,
                outcome.totalBytes,
                store.committedUris(),
                store.lastTextPayload,
            )
            if (outcome.status == SessionOutcomeStatus.COMPLETE) {
                synchronized(discoveryLock) {
                    completedTargetsById[finalTarget.id] = finalTarget
                }
                postCompletionNotification(finalTarget)
            }
            val mappedStatus = mapOutcomeToTransferStatus(outcome.status)
            notifyReceiveTransfer(
                finalTarget,
                TransferMetadata(
                    mappedStatus,
                    if (mappedStatus == TransferMetadata.STATUS_COMPLETE) 100f else 0f,
                    outcome.pinCode ?: currentPin,
                    outcome.transferredBytes,
                    outcome.totalBytes,
                    true,
                    outcome.finalMedium ?: currentMedium,
                )
            )
        } finally {
            synchronized(discoveryLock) {
                cancelTokensByTargetId.remove(targetId)
                pendingConfirmations.remove(targetId)
            }
        }
    }

    fun acceptIncoming(targetId: Long): Int {
        val pending = synchronized(discoveryLock) { pendingConfirmations[targetId] }
            ?: return SharingStatusCodes.SHARING_TARGET_NOT_FOUND
        pending.accepted = true
        pending.latch.countDown()
        return SharingStatusCodes.SUCCESS
    }

    fun rejectIncoming(targetId: Long): Int {
        val pending = synchronized(discoveryLock) { pendingConfirmations[targetId] }
            ?: return SharingStatusCodes.SHARING_TARGET_NOT_FOUND
        pending.accepted = false
        pending.latch.countDown()
        return SharingStatusCodes.SUCCESS
    }

    fun cancelTransfer(targetId: Long): Int {
        synchronized(discoveryLock) {
            cancelTokensByTargetId[targetId]?.set(true)
            pendingConfirmations[targetId]?.let {
                it.accepted = false
                it.latch.countDown()
            }
        }
        return SharingStatusCodes.SUCCESS
    }

    fun openCompletedTarget(target: ShareTarget): Int {
        val resolved = synchronized(discoveryLock) { completedTargetsById[target.id] } ?: target
        val ok = ReceivedPayloadStore.openReceivedTarget(
            appContext,
            resolved.receivedUris,
            resolved.textPayload,
        )
        return if (ok) SharingStatusCodes.SUCCESS else SharingStatusCodes.SHARING_TRANSFER_FAILED
    }

    private fun summarizeOffer(fileCount: Int, textCount: Int): String {
        return when {
            fileCount == 1 && textCount == 0 -> "1 file"
            fileCount > 1 -> "$fileCount files"
            textCount > 0 -> "Shared text"
            else -> "Incoming share"
        }
    }

    private fun launchIncomingPromptUi(target: ShareTarget, pinCode: String, summary: String) {
        ensureNotificationChannel()
        val uiIntent = Intent(appContext, QuickShareReceiveActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(QuickShareReceiveActivity.EXTRA_SHARE_TARGET, target)
            putExtra(QuickShareReceiveActivity.EXTRA_PIN_CODE, pinCode)
            putExtra(QuickShareReceiveActivity.EXTRA_SUMMARY, summary)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val contentPi = PendingIntent.getActivity(appContext, target.id.toInt(), uiIntent, piFlags)

        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val notif = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_quick_share)
            .setContentTitle(appContext.getString(R.string.quick_share_receive_incoming_title, target.deviceName))
            .setContentText("$summary • " + appContext.getString(R.string.quick_share_receive_pin_label, pinCode))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(contentPi)
            .setFullScreenIntent(contentPi, true)
            .build()
        runCatching { nm?.notify(target.id.toInt(), notif) }
        runCatching { appContext.startActivity(uiIntent) }
    }

    private fun postCompletionNotification(target: ShareTarget) {
        ensureNotificationChannel()
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val firstUri = target.receivedUris.firstOrNull()
        val openIntent = if (firstUri != null) {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(firstUri, appContext.contentResolver.getType(firstUri) ?: "*/*")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val pi = PendingIntent.getActivity(appContext, (target.id + 50_000L).toInt(), openIntent, piFlags)

        val subtitle = target.textPayload?.take(80)
            ?: target.attachmentSummary
            ?: target.deviceName
        val notif = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_quick_share)
            .setContentTitle(appContext.getString(R.string.quick_share_receive_complete))
            .setContentText(subtitle)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(target.id.toInt(), notif) }
    }

    fun ensureNotificationChannel() {
        if (SDK_INT >= 26) {
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val ch = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                appContext.getString(R.string.quick_share_receive_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun notifySendTransfer(target: ShareTarget, metadata: TransferMetadata) {
        val callbacks = synchronized(surfaceLock) { sendSurfaces.values.map { it.transferCallback } }
        for (cb in callbacks) {
            runCatching { cb.onTransferUpdate(target, metadata) }
        }
    }

    private fun notifyReceiveTransfer(target: ShareTarget, metadata: TransferMetadata) {
        val callbacks = synchronized(surfaceLock) { receiveSurfaces.values.map { it.transferCallback } }
        for (cb in callbacks) {
            runCatching { cb.onTransferUpdate(target, metadata) }
        }
    }

    private fun mapOutcomeToTransferStatus(status: SessionOutcomeStatus): Int = when (status) {
        SessionOutcomeStatus.COMPLETE -> TransferMetadata.STATUS_COMPLETE
        SessionOutcomeStatus.REJECTED -> TransferMetadata.STATUS_REJECTED
        SessionOutcomeStatus.CANCELLED -> TransferMetadata.STATUS_CANCELLED
        SessionOutcomeStatus.TIMED_OUT -> TransferMetadata.STATUS_TIMED_OUT
        SessionOutcomeStatus.NOT_ENOUGH_SPACE -> TransferMetadata.STATUS_NOT_ENOUGH_SPACE
        SessionOutcomeStatus.UNSUPPORTED_ATTACHMENT_TYPE -> TransferMetadata.STATUS_UNSUPPORTED_ATTACHMENT_TYPE
        SessionOutcomeStatus.FAILED -> TransferMetadata.STATUS_FAILED
    }

    companion object {
        private const val TAG = "NearbySharingCtrl"
        const val NOTIFICATION_CHANNEL_ID = "microg_quick_share_transfers"

        @Volatile
        private var instance: NearbySharingController? = null

        fun getInstance(context: Context): NearbySharingController {
            return instance ?: synchronized(this) {
                instance ?: NearbySharingController(context.applicationContext).also { instance = it }
            }
        }
    }
}
