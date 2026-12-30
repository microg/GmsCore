/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import org.microg.gms.nearby.sharing.proto.BandwidthUpgradeNegotiationFrame
import org.microg.gms.nearby.sharing.proto.BandwidthUpgradeNegotiationFrame.ClientIntroduction
import org.microg.gms.nearby.sharing.proto.BandwidthUpgradeNegotiationFrame.ClientIntroductionAck
import org.microg.gms.nearby.sharing.proto.BandwidthUpgradeNegotiationFrame.EventType
import org.microg.gms.nearby.sharing.proto.BandwidthUpgradeNegotiationFrame.UpgradePathInfo
import org.microg.gms.nearby.sharing.proto.OfflineFrame
import org.microg.gms.nearby.sharing.proto.UpgradeMedium
import org.microg.gms.nearby.sharing.proto.V1Frame
import java.io.Closeable
import java.io.IOException

data class HostedUpgradeMedium(
    val upgradePathInfo: UpgradePathInfo,
    val acceptIncomingClient: (timeoutMillis: Int) -> PhysicalEndpointChannel,
    val cleanup: Closeable,
)

interface BandwidthUpgradeMediumProvider {
    fun supportedUpgradeMediums(): List<UpgradeMedium>

    fun hostUpgradeForPeer(preferredMediums: List<UpgradeMedium>): HostedUpgradeMedium?

    fun connectToUpgradePath(pathInfo: UpgradePathInfo, timeoutMillis: Int = 12_000): PhysicalEndpointChannel
}

/**
 * Implements Google Nearby Connections `BwuManager` protocol:
 * 1. Receiver hosts upgraded medium (Wi-Fi Aware / Wi-Fi LAN / Wi-Fi Direct) and sends encrypted
 *    `UPGRADE_PATH_AVAILABLE(supports_client_introduction_ack = true)` on the current channel.
 * 2. Sender connects to the upgraded socket, sends **plaintext** `CLIENT_INTRODUCTION(endpoint_id)`
 *    on the new socket, and awaits **plaintext** `CLIENT_INTRODUCTION_ACK` on the new socket.
 * 3. Both sides exchange **encrypted** `LAST_WRITE_TO_PRIOR_CHANNEL` and
 *    `SAFE_TO_CLOSE_PRIOR_CHANNEL` on the prior channel before closing it and switching the active
 *    [SwappableEncryptedChannel] to the new socket while keeping the exact same [D2DSecureContext].
 */
object BandwidthUpgradeCoordinator {

    fun hostAndSwitchAsReceiver(
        localChannel: SwappableEncryptedChannel,
        expectedPeerEndpointId: String,
        preferredMediums: List<UpgradeMedium>,
        provider: BandwidthUpgradeMediumProvider,
        timeoutMillis: Int = 15_000,
    ): String? {
        val hosted = provider.hostUpgradeForPeer(preferredMediums) ?: return null
        var newChannel: PhysicalEndpointChannel? = null
        try {
            val oldChannel = localChannel.currentPhysicalChannel()
            val pathFrame = wrapBwuFrame(
                BandwidthUpgradeNegotiationFrame(
                    event_type = EventType.UPGRADE_PATH_AVAILABLE,
                    upgrade_path_info = hosted.upgradePathInfo.copy(
                        supports_client_introduction_ack = true,
                        supports_disabling_encryption = false,
                    )
                )
            )
            localChannel.writeEncryptedFrameOn(oldChannel, pathFrame)

            newChannel = hosted.acceptIncomingClient(timeoutMillis)
            val intro = newChannel.readPlainOfflineFrame()
            val introBwu = intro.v1?.bandwidth_upgrade_negotiation
            if (intro.v1?.type != V1Frame.FrameType.BANDWIDTH_UPGRADE_NEGOTIATION ||
                introBwu?.event_type != EventType.CLIENT_INTRODUCTION
            ) {
                throw IOException("Expected plaintext CLIENT_INTRODUCTION on upgraded socket")
            }
            val remoteId = introBwu.client_introduction?.endpoint_id
            if (!remoteId.isNullOrEmpty() && expectedPeerEndpointId.isNotEmpty() && remoteId != expectedPeerEndpointId) {
                throw IOException("BWU CLIENT_INTRODUCTION endpoint mismatch: $remoteId != $expectedPeerEndpointId")
            }

            newChannel.writePlainOfflineFrame(
                wrapBwuFrame(
                    BandwidthUpgradeNegotiationFrame(
                        event_type = EventType.CLIENT_INTRODUCTION_ACK,
                        client_introduction_ack = ClientIntroductionAck(),
                    )
                )
            )

            drainAndClosePriorChannel(localChannel, oldChannel)
            localChannel.swapPhysicalChannel(newChannel)
            runCatching { oldChannel.close() }
            return newChannel.mediumName
        } catch (_: Exception) {
            runCatching { newChannel?.close() }
            runCatching { hosted.cleanup.close() }
            return null
        }
    }

    fun handleUpgradePathAvailableAsSender(
        localChannel: SwappableEncryptedChannel,
        localEndpointId: String,
        bwuFrame: BandwidthUpgradeNegotiationFrame,
        provider: BandwidthUpgradeMediumProvider,
        timeoutMillis: Int = 12_000,
    ): String? {
        if (bwuFrame.event_type != EventType.UPGRADE_PATH_AVAILABLE) return null
        val pathInfo = bwuFrame.upgrade_path_info ?: return null
        val oldChannel = localChannel.currentPhysicalChannel()
        var newChannel: PhysicalEndpointChannel? = null
        try {
            newChannel = provider.connectToUpgradePath(pathInfo, timeoutMillis)
            newChannel.writePlainOfflineFrame(
                wrapBwuFrame(
                    BandwidthUpgradeNegotiationFrame(
                        event_type = EventType.CLIENT_INTRODUCTION,
                        client_introduction = ClientIntroduction(
                            endpoint_id = localEndpointId,
                            supports_disabling_encryption = false,
                        )
                    )
                )
            )

            if (pathInfo.supports_client_introduction_ack == true) {
                val ack = newChannel.readPlainOfflineFrame()
                val ackBwu = ack.v1?.bandwidth_upgrade_negotiation
                if (ack.v1?.type != V1Frame.FrameType.BANDWIDTH_UPGRADE_NEGOTIATION ||
                    ackBwu?.event_type != EventType.CLIENT_INTRODUCTION_ACK
                ) {
                    throw IOException("Expected plaintext CLIENT_INTRODUCTION_ACK on upgraded socket")
                }
            }

            drainAndClosePriorChannel(localChannel, oldChannel)
            localChannel.swapPhysicalChannel(newChannel)
            runCatching { oldChannel.close() }
            return newChannel.mediumName
        } catch (_: Exception) {
            runCatching { newChannel?.close() }
            runCatching {
                localChannel.writeEncryptedFrameOn(
                    oldChannel,
                    wrapBwuFrame(BandwidthUpgradeNegotiationFrame(event_type = EventType.UPGRADE_FAILURE))
                )
            }
            return null
        }
    }

    private fun drainAndClosePriorChannel(
        localChannel: SwappableEncryptedChannel,
        oldChannel: PhysicalEndpointChannel,
    ) {
        localChannel.writeEncryptedFrameOn(
            oldChannel,
            wrapBwuFrame(BandwidthUpgradeNegotiationFrame(event_type = EventType.LAST_WRITE_TO_PRIOR_CHANNEL))
        )

        var gotLastWrite = false
        var gotSafeToClose = false
        var sentSafeToClose = false

        while (!(gotLastWrite && gotSafeToClose)) {
            val frame = localChannel.readEncryptedFrameFrom(oldChannel)
            val v1 = frame.v1
            if (v1?.type == V1Frame.FrameType.BANDWIDTH_UPGRADE_NEGOTIATION) {
                when (v1.bandwidth_upgrade_negotiation?.event_type) {
                    EventType.LAST_WRITE_TO_PRIOR_CHANNEL -> {
                        gotLastWrite = true
                        if (!sentSafeToClose) {
                            localChannel.writeEncryptedFrameOn(
                                oldChannel,
                                wrapBwuFrame(
                                    BandwidthUpgradeNegotiationFrame(
                                        event_type = EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL
                                    )
                                )
                            )
                            sentSafeToClose = true
                        }
                    }
                    EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL -> {
                        gotSafeToClose = true
                    }
                    EventType.UPGRADE_FAILURE -> {
                        throw IOException("Peer reported UPGRADE_FAILURE during prior-channel drain")
                    }
                    else -> Unit
                }
            }
        }
        if (!sentSafeToClose) {
            localChannel.writeEncryptedFrameOn(
                oldChannel,
                wrapBwuFrame(BandwidthUpgradeNegotiationFrame(event_type = EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL))
            )
        }
    }

    fun wrapBwuFrame(bwu: BandwidthUpgradeNegotiationFrame): OfflineFrame = OfflineFrame(
        version = OfflineFrame.Version.V1,
        v1 = V1Frame(
            type = V1Frame.FrameType.BANDWIDTH_UPGRADE_NEGOTIATION,
            bandwidth_upgrade_negotiation = bwu,
        )
    )
}
