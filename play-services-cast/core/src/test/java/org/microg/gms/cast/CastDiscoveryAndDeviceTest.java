/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastMediaControlIntent;

import org.junit.Test;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CastDiscoveryAndDeviceTest {

    private static Map<String, byte[]> attrs(String... keyValues) {
        Map<String, byte[]> map = new HashMap<String, byte[]>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return map;
    }

    @Test
    public void parseCastDeviceFromFullTxtAttributes() throws Exception {
        InetAddress host = InetAddress.getByName("192.168.1.42");
        int caps = CastDevice.CAPABILITY_VIDEO_OUT
                | CastDevice.CAPABILITY_AUDIO_OUT
                | CastDevice.CAPABILITY_MULTIZONE_GROUP;

        CastDevice device = CastMediaRouteProvider.parseCastDeviceFromAttributes(
                "Chromecast-1234",
                host,
                8009,
                attrs(
                        "id", "abc123def456",
                        "fn", "Living Room TV",
                        "md", "Chromecast Ultra",
                        "ve", "05",
                        "ic", "/setup/icon.png",
                        "st", "1",
                        "ca", String.valueOf(caps)
                )
        );

        assertNotNull(device);
        assertEquals("abc123def456", device.getDeviceId());
        assertEquals("192.168.1.42", device.getAddress());
        assertEquals(8009, device.getServicePort());
        assertEquals("Living Room TV", device.getFriendlyName());
        assertEquals("Chromecast Ultra", device.getModelName());
        assertEquals("05", device.getDeviceVersion());
        assertEquals(1, device.getStatus());
        assertEquals(caps, device.getCapabilities());
        assertTrue(device.hasCapability(CastDevice.CAPABILITY_VIDEO_OUT));
        assertTrue(device.hasCapability(CastDevice.CAPABILITY_AUDIO_OUT));
        assertTrue(device.hasCapability(CastDevice.CAPABILITY_MULTIZONE_GROUP));
        assertFalse(device.hasCapability(CastDevice.CAPABILITY_VIDEO_IN));
        assertTrue(device.hasCapabilities(new int[]{CastDevice.CAPABILITY_VIDEO_OUT, CastDevice.CAPABILITY_AUDIO_OUT}));
        assertFalse(device.hasCapabilities(null));
        assertTrue(device.isOnLocalNetwork());
    }

    @Test
    public void parseCastDeviceWithOptionalFieldsMissingAndMalformedNumbers() throws Exception {
        InetAddress host = InetAddress.getByName("10.0.0.15");

        CastDevice device = CastMediaRouteProvider.parseCastDeviceFromAttributes(
                "Kitchen-Speaker",
                host,
                0,
                attrs(
                        "id", "speaker-99",
                        "st", "not-a-number",
                        "ca", "bad-cap"
                )
        );

        assertNotNull(device);
        assertEquals("speaker-99", device.getDeviceId());
        assertEquals("Kitchen-Speaker", device.getFriendlyName());
        assertEquals("Chromecast", device.getModelName());
        assertEquals("", device.getDeviceVersion());
        assertEquals(CastDeviceControllerImpl.DEFAULT_CAST_PORT, device.getServicePort());
        assertEquals(0, device.getStatus());
        assertTrue(device.hasCapability(CastDevice.CAPABILITY_VIDEO_OUT));
        assertTrue(device.hasCapability(CastDevice.CAPABILITY_AUDIO_OUT));
    }

    @Test
    public void parseCastDeviceAudioOnlySpeakerCapabilities() throws Exception {
        InetAddress host = InetAddress.getByName("192.168.0.77");

        CastDevice device = CastMediaRouteProvider.parseCastDeviceFromAttributes(
                "Nest-Mini",
                host,
                8009,
                attrs(
                        "id", "audio-01",
                        "fn", "Bedroom Speaker",
                        "md", "Google Nest Mini",
                        "ca", String.valueOf(CastDevice.CAPABILITY_AUDIO_OUT)
                )
        );

        assertNotNull(device);
        assertFalse(device.hasCapability(CastDevice.CAPABILITY_VIDEO_OUT));
        assertTrue(device.hasCapability(CastDevice.CAPABILITY_AUDIO_OUT));
    }

    @Test
    public void parseCastDeviceRejectsMissingIdOrHostOrAttributes() throws Exception {
        InetAddress host = InetAddress.getByName("192.168.1.10");

        assertNull(CastMediaRouteProvider.parseCastDeviceFromAttributes("svc", null, 8009, attrs("id", "x")));
        assertNull(CastMediaRouteProvider.parseCastDeviceFromAttributes("svc", host, 8009, null));
        assertNull(CastMediaRouteProvider.parseCastDeviceFromAttributes("svc", host, 8009, attrs("fn", "No ID")));
        assertNull(CastMediaRouteProvider.parseCastDeviceFromAttributes("svc", host, 8009, attrs("id", "")));
    }

    @Test
    public void castDeviceLocalNetworkNearbyAndIdentityChecks() throws Exception {
        InetAddress host = InetAddress.getByName("192.168.1.50");
        CastDevice localA = new CastDevice("dev-1", "svc", host, 8009, "05", "TV", "Chromecast", "", 0, CastDevice.CAPABILITY_VIDEO_OUT);
        CastDevice localB = new CastDevice("dev-1", "svc", host, 8009, "05", "TV", "Chromecast", "", 0, CastDevice.CAPABILITY_VIDEO_OUT);
        CastDevice localC = new CastDevice("dev-2", "svc", host, 8009, "05", "TV 2", "Chromecast", "", 0, CastDevice.CAPABILITY_VIDEO_OUT);
        CastDevice nearby = new CastDevice("__cast_nearby___guest123", "svc", host, 8009, "05", "Guest", "Chromecast", "", 0, CastDevice.CAPABILITY_VIDEO_OUT);

        assertTrue(localA.isOnLocalNetwork());
        assertTrue(localA.isSameDevice(localB));
        assertFalse(localA.isSameDevice(localC));
        assertFalse(localA.isSameDevice(null));
        assertFalse(localA.hasIcons());
        assertNull(localA.getIcon(100, 100));

        assertFalse(nearby.isOnLocalNetwork());
        assertEquals("guest123", nearby.getDeviceId());
    }

    @Test
    public void castMediaControlIntentCategoryFormattingAndMatching() {
        String appCategory = CastMediaControlIntent.categoryForCast("CC1AD845");
        assertEquals("com.google.android.gms.cast.CATEGORY_CAST/CC1AD845", appCategory);
        assertTrue(CastMediaControlIntent.isCategoryForCast(appCategory));

        String appWithNamespaces = CastMediaControlIntent.categoryForCast(
                "CC1AD845",
                Arrays.asList("urn:x-cast:com.example.a", "urn:x-cast:com.example.b")
        );
        assertEquals(
                "com.google.android.gms.cast.CATEGORY_CAST/CC1AD845/urn:x-cast:com.example.a,urn:x-cast:com.example.b",
                appWithNamespaces
        );
        assertTrue(CastMediaControlIntent.isCategoryForCast(appWithNamespaces));

        String nsOnly = CastMediaControlIntent.categoryForCast(Collections.singletonList("urn:x-cast:com.example.only"));
        assertEquals("com.google.android.gms.cast.CATEGORY_CAST//urn:x-cast:com.example.only", nsOnly);
        assertTrue(CastMediaControlIntent.isCategoryForCast(nsOnly));

        assertTrue(CastMediaControlIntent.isCategoryForCast(CastMediaControlIntent.CATEGORY_CAST));
        assertTrue(CastMediaControlIntent.isCategoryForCast(CastMediaControlIntent.categoryForRemotePlayback("CC1AD845")));
        assertFalse(CastMediaControlIntent.isCategoryForCast(null));
        assertFalse(CastMediaControlIntent.isCategoryForCast("android.media.intent.category.LIVE_AUDIO"));
    }
}
