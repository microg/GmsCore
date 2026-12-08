/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable

import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.wearable.CapabilityApi
import com.google.android.gms.wearable.ConnectionConfiguration
import com.google.android.gms.wearable.internal.NodeParcelable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.microg.gms.wearable.WearableMediaBridgeService.MediaCommand
import org.microg.wearable.BluetoothConnectionThread
import java.nio.charset.StandardCharsets

class WearableProtocolHelpersTest {

    @Test
    fun sqlLikePatternEscapesMetacharactersAndPreservesWildcards() {
        assertEquals("%", NodeDatabaseHelper.toSqlLikePattern(null, false))
        assertEquals("/path/literal", NodeDatabaseHelper.toSqlLikePattern("/path/literal", false))
        assertEquals("/path/literal%", NodeDatabaseHelper.toSqlLikePattern("/path/literal", true))
        assertEquals("/dir/%", NodeDatabaseHelper.toSqlLikePattern("/dir/", false))
        assertEquals("/a\\%b\\_c\\\\d", NodeDatabaseHelper.toSqlLikePattern("/a%b_c\\d", false))
        assertEquals("/sensor/%/data", NodeDatabaseHelper.toSqlLikePattern("/sensor/*/data", false))
        assertEquals("/sensor/%/data%", NodeDatabaseHelper.toSqlLikePattern("/sensor/*/data", true))
    }

    @Test
    fun capabilityExtractionAndNodeFilterValidation() {
        val prefix = "/capabilities/com.example.app/ABCDEF/"
        assertEquals(
            "voice_transcription",
            CapabilityManager.extractCapabilityNameFromPath("${prefix}voice_transcription", prefix)
        )
        assertEquals(
            "my capability+1",
            CapabilityManager.extractCapabilityNameFromPath("${prefix}my%20capability+1/extra", prefix)
        )
        assertNull(CapabilityManager.extractCapabilityNameFromPath("/other/path", prefix))
        assertNull(CapabilityManager.extractCapabilityNameFromPath(prefix, prefix))
        assertNull(CapabilityManager.extractCapabilityNameFromPath(null, prefix))

        assertTrue(CapabilityManager.isValidNodeFilter(CapabilityApi.FILTER_ALL))
        assertTrue(CapabilityManager.isValidNodeFilter(CapabilityApi.FILTER_REACHABLE))
        assertFalse(CapabilityManager.isValidNodeFilter(-1))
        assertFalse(CapabilityManager.isValidNodeFilter(2))
    }

    @Test
    fun bluetoothAddressRedactionAndToString() {
        assertEquals("XX:XX:XX:XX:5E:6F", ConnectionConfiguration.redactAddress("1A:2B:3C:4D:5E:6F"))
        assertEquals("{invalid address}", ConnectionConfiguration.redactAddress(null))
        assertEquals("{invalid address}", ConnectionConfiguration.redactAddress("short"))

        val config = ConnectionConfiguration("watch", "AA:BB:CC:DD:EE:FF", 1, 1, true)
        val rendered = config.toString()
        assertFalse("Full MAC address must not appear in toString", rendered.contains("AA:BB:CC:DD"))
        assertTrue(rendered.contains("XX:XX:XX:XX:EE:FF"))
    }

    @Test
    fun bluetoothBackoffDoublesUpToMaximum() {
        assertEquals(BluetoothConnectionThread.INITIAL_BACKOFF_MS, BluetoothConnectionThread.computeNextBackoffMs(0L))
        assertEquals(6_000L, BluetoothConnectionThread.computeNextBackoffMs(3_000L))
        assertEquals(12_000L, BluetoothConnectionThread.computeNextBackoffMs(6_000L))
        assertEquals(24_000L, BluetoothConnectionThread.computeNextBackoffMs(12_000L))
        assertEquals(BluetoothConnectionThread.MAX_BACKOFF_MS, BluetoothConnectionThread.computeNextBackoffMs(24_000L))
        assertEquals(BluetoothConnectionThread.MAX_BACKOFF_MS, BluetoothConnectionThread.computeNextBackoffMs(30_000L))
    }

    @Test
    fun channelTokenDistinguishesPeerIdAndOperatorSide() {
        val local = ChannelManager.buildToken("watch-1", 42L, true)
        val remote = ChannelManager.buildToken("watch-1", 42L, false)
        val otherPeer = ChannelManager.buildToken("watch-2", 42L, true)

        assertNotEquals(local, remote)
        assertNotEquals(local, otherPeer)
        assertTrue(local.contains("watch-1"))
        assertTrue(local.contains("42"))
    }

    @Test
    fun mediaCommandParserSupportsDirectPathsAndCommandPayloads() {
        assertEquals(MediaCommand.PLAY, WearableMediaBridgeService.parseMediaCommand("/media_control/play", null))
        assertEquals(MediaCommand.PAUSE, WearableMediaBridgeService.parseMediaCommand("/media_control/pause", null))
        assertEquals(MediaCommand.TOGGLE, WearableMediaBridgeService.parseMediaCommand("/media_control/toggle", null))
        assertEquals(MediaCommand.TOGGLE, WearableMediaBridgeService.parseMediaCommand("/media_control/play_pause", null))
        assertEquals(MediaCommand.NEXT, WearableMediaBridgeService.parseMediaCommand("/media_control/next", null))
        assertEquals(MediaCommand.PREVIOUS, WearableMediaBridgeService.parseMediaCommand("/media_control/previous", null))
        assertEquals(MediaCommand.PREVIOUS, WearableMediaBridgeService.parseMediaCommand("/media_control/prev", null))
        assertEquals(MediaCommand.VOLUME_UP, WearableMediaBridgeService.parseMediaCommand("/media_control/volume_up", null))
        assertEquals(MediaCommand.VOLUME_DOWN, WearableMediaBridgeService.parseMediaCommand("/media_control/volume_down", null))

        assertEquals(
            MediaCommand.NEXT,
            WearableMediaBridgeService.parseMediaCommand(
                WearableMediaBridgeService.PATH_MEDIA_COMMAND,
                "  NEXT \n".toByteArray(StandardCharsets.UTF_8)
            )
        )
        assertNull(WearableMediaBridgeService.parseMediaCommand("/media_control/unknown", null))
        assertNull(WearableMediaBridgeService.parseMediaCommand("/app/custom_message", null))
        assertNull(WearableMediaBridgeService.parseMediaCommand(null, null))
    }

    @Test
    fun mediaStateJsonEscapesSpecialCharacters() {
        val json = WearableMediaBridgeService.formatMediaStateJson(
            title = "Track \"A\" \\ Live\nRemix",
            artist = "Artist\t1",
            album = null,
            playing = true,
            packageName = "org.example.music"
        )
        assertEquals(
            "{\"playing\":true,\"title\":\"Track \\\"A\\\" \\\\ Live\\nRemix\",\"artist\":\"Artist\\t1\",\"package\":\"org.example.music\"}",
            json
        )
    }

    @Test
    fun consentStoreHelpersNormalizeResolveAndConvertToResponse() {
        assertEquals(WearableConsentStore.GLOBAL_NODE_KEY, WearableConsentStore.normalizeNodeKey(null))
        assertEquals(WearableConsentStore.GLOBAL_NODE_KEY, WearableConsentStore.normalizeNodeKey("   "))
        assertEquals("watch-node-1", WearableConsentStore.normalizeNodeKey(" watch-node-1 "))

        val global = WearableConsentRecord(
            nodeId = WearableConsentStore.GLOBAL_NODE_KEY,
            hasTosConsent = true,
            hasLoggingConsent = false,
            hasCloudSyncConsent = false,
            hasLocationConsent = true,
            lastUpdatedMs = 1000L
        )
        val perNode = WearableConsentRecord(
            nodeId = "watch-1",
            hasTosConsent = true,
            hasLoggingConsent = true,
            hasCloudSyncConsent = false,
            hasLocationConsent = false,
            lastUpdatedMs = 2000L
        )

        assertEquals(perNode, WearableConsentStore.resolveConsent(perNode, global, "watch-1"))
        assertEquals(global, WearableConsentStore.resolveConsent(null, global, "watch-2"))
        val fallback = WearableConsentStore.resolveConsent(null, null, "watch-3")
        assertFalse(fallback.hasTosConsent)
        assertEquals("watch-3", fallback.nodeId)

        val globalResp = global.toConsentResponse()
        assertEquals(CommonStatusCodes.SUCCESS, globalResp.statusCode)
        assertTrue(globalResp.hasTosConsent)
        assertTrue(globalResp.hasLocationConsent)
        assertNull(globalResp.nodeId)

        val nodeResp = perNode.toConsentResponse()
        assertEquals("watch-1", nodeResp.nodeId)
        assertTrue(nodeResp.hasLoggingConsent)
        assertFalse(nodeResp.hasLocationConsent)
    }

    @Test
    fun nodeParcelableToStringIncludesDistinctIdAndDisplayName() {
        val node = NodeParcelable("node-id-99", "Galaxy Watch", 1, true)
        val rendered = node.toString()
        assertTrue(rendered.contains("node-id-99"))
        assertTrue(rendered.contains("Galaxy Watch"))
        assertEquals(node, NodeParcelable("node-id-99", "Galaxy Watch", 1, true))
        assertEquals(node.hashCode(), NodeParcelable("node-id-99", "Galaxy Watch", 1, true).hashCode())
    }
}
