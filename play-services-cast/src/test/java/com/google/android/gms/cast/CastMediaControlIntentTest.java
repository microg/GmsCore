/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class CastMediaControlIntentTest {

    @Test
    public void testCategoryForCastAppIdAndNamespaces() {
        String base = CastMediaControlIntent.categoryForCast("CC1AD845");
        assertEquals("com.google.android.gms.cast.CATEGORY_CAST/CC1AD845", base);
        assertTrue(CastMediaControlIntent.isCategoryForCast(base));
        assertTrue(CastMediaControlIntent.isCategoryForCast(CastMediaControlIntent.CATEGORY_CAST));
        assertFalse(CastMediaControlIntent.isCategoryForCast("android.media.intent.category.LIVE_AUDIO"));

        String withNs = CastMediaControlIntent.categoryForCast(
                "233637DE",
                Arrays.asList("urn:x-cast:com.google.cast.media", "urn:x-cast:com.google.cast.mdx")
        );
        assertEquals(
                "com.google.android.gms.cast.CATEGORY_CAST/233637DE/urn:x-cast:com.google.cast.media,urn:x-cast:com.google.cast.mdx",
                withNs
        );
        assertTrue(CastMediaControlIntent.isCategoryForCast(withNs));

        String onlyNs = CastMediaControlIntent.categoryForCast(
                Collections.singletonList("urn:x-cast:com.google.cast.media")
        );
        assertEquals("com.google.android.gms.cast.CATEGORY_CAST//urn:x-cast:com.google.cast.media", onlyNs);
    }

    @Test
    public void testMediaInfoAndMediaStatusJsonRoundTrip() throws Exception {
        MediaInfo source = new MediaInfo.Builder("https://cdn.example.com/episode1.m3u8")
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType("application/x-mpegurl")
                .setStreamDuration(1450000L)
                .setContentUrl("https://cdn.example.com/episode1.m3u8")
                .build();

        MediaLoadRequestData req = new MediaLoadRequestData.Builder()
                .setMediaInfo(source)
                .setAutoplay(true)
                .setCurrentTime(30000L)
                .setPlaybackRate(1.25)
                .build();

        JSONObject loadJson = req.toJson(42L);
        assertEquals("LOAD", loadJson.getString("type"));
        assertEquals(42L, loadJson.getLong("requestId"));
        assertEquals(30.0, loadJson.getDouble("currentTime"), 0.001);
        assertEquals(1.25, loadJson.getDouble("playbackRate"), 0.001);

        JSONObject statusEntry = new JSONObject()
                .put("mediaSessionId", 7L)
                .put("playerState", "PLAYING")
                .put("playbackRate", 1.25)
                .put("currentTime", 64.5)
                .put("supportedMediaCommands", 15L)
                .put("volume", new JSONObject().put("level", 0.8).put("muted", false))
                .put("media", loadJson.getJSONObject("media"));

        MediaStatus status = new MediaStatus();
        status.updateFromJson(statusEntry);

        assertEquals(7L, status.getMediaSessionId());
        assertEquals(MediaStatus.PLAYER_STATE_PLAYING, status.getPlayerState());
        assertEquals(64500L, status.getStreamPosition());
        assertEquals(0.8, status.getStreamVolume(), 0.001);
        assertFalse(status.isMute());
        assertTrue(status.isMediaCommandSupported(MediaStatus.COMMAND_PAUSE));
        assertTrue(status.isMediaCommandSupported(MediaStatus.COMMAND_SEEK));
        assertNotNull(status.getMediaInfo());
        assertEquals("https://cdn.example.com/episode1.m3u8", status.getMediaInfo().getContentId());
        assertEquals(1450000L, status.getMediaInfo().getStreamDuration());
    }
}
