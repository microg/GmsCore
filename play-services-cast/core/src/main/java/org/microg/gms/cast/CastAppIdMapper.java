/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class CastAppIdMapper {

    public static final String NAMESPACE_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat";
    public static final String NAMESPACE_CONNECTION = "urn:x-cast:com.google.cast.tp.connection";
    public static final String NAMESPACE_RECEIVER = "urn:x-cast:com.google.cast.receiver";
    public static final String NAMESPACE_MEDIA = "urn:x-cast:com.google.cast.media";
    public static final String NAMESPACE_MDX = "urn:x-cast:com.google.cast.mdx";

    public static final class AppMapping {
        public final String castAppId;
        public final String displayName;
        public final String dialAppName;
        public final String rokuChannelId;
        public final List<String> namespaces;

        public AppMapping(
                String castAppId,
                String displayName,
                String dialAppName,
                String rokuChannelId,
                List<String> namespaces) {
            this.castAppId = castAppId;
            this.displayName = displayName;
            this.dialAppName = dialAppName;
            this.rokuChannelId = rokuChannelId;
            this.namespaces = Collections.unmodifiableList(namespaces);
        }
    }

    private static final Map<String, AppMapping> MAPPINGS = new HashMap<>();

    static {
        List<String> standardMediaNamespaces = Arrays.asList(
                NAMESPACE_MEDIA,
                NAMESPACE_RECEIVER,
                NAMESPACE_CONNECTION,
                NAMESPACE_HEARTBEAT
        );
        List<String> youtubeNamespaces = Arrays.asList(
                NAMESPACE_MEDIA,
                NAMESPACE_MDX,
                NAMESPACE_RECEIVER,
                NAMESPACE_CONNECTION,
                NAMESPACE_HEARTBEAT
        );

        // Default Media Receiver & Styled Media Receiver -> Roku PlayOnRoku (15985) / Media Assistant
        register(new AppMapping("CC1AD845", "Default Media Receiver", "DefaultMediaReceiver", "15985", standardMediaNamespaces));
        register(new AppMapping("BE6E4473", "Styled Media Receiver", "DefaultMediaReceiver", "15985", standardMediaNamespaces));

        // YouTube & YouTube TV / Music
        register(new AppMapping("233637DE", "YouTube", "YouTube", "837", youtubeNamespaces));
        register(new AppMapping("5422", "YouTube", "YouTube", "837", youtubeNamespaces));
        register(new AppMapping("B143C57E", "YouTube", "YouTube", "837", youtubeNamespaces));
        register(new AppMapping("2DB7CC49", "YouTube Music", "YouTubeMusic", "837", youtubeNamespaces));
        register(new AppMapping("8E6C866D", "YouTube TV", "YouTubeTV", "195316", youtubeNamespaces));

        // Netflix
        register(new AppMapping("CA5E8412", "Netflix", "Netflix", "12", Arrays.asList(
                NAMESPACE_MEDIA,
                "urn:x-cast:com.netflix.cast.events",
                NAMESPACE_RECEIVER,
                NAMESPACE_CONNECTION,
                NAMESPACE_HEARTBEAT
        )));

        // Crunchyroll
        register(new AppMapping("78575151", "Crunchyroll", "Crunchyroll", "2595", standardMediaNamespaces));
        register(new AppMapping("AD972E9D", "Crunchyroll", "Crunchyroll", "2595", standardMediaNamespaces));
        register(new AppMapping("9C2B3623", "Crunchyroll", "Crunchyroll", "2595", standardMediaNamespaces));

        // Prime Video
        register(new AppMapping("10AAD887", "Prime Video", "AmazonInstantVideo", "13", standardMediaNamespaces));

        // Disney+
        register(new AppMapping("C3DE6BC2", "Disney+", "DisneyPlus", "291097", standardMediaNamespaces));

        // Spotify
        register(new AppMapping("CC32E753", "Spotify", "Spotify", "22297", Arrays.asList(
                NAMESPACE_MEDIA,
                "urn:x-cast:com.spotify.chromecast.secure.v1",
                NAMESPACE_RECEIVER,
                NAMESPACE_CONNECTION,
                NAMESPACE_HEARTBEAT
        )));

        // Plex
        register(new AppMapping("9AC194DC", "Plex", "Plex", "13535", standardMediaNamespaces));

        // Twitch
        register(new AppMapping("B37B7F4A", "Twitch", "Twitch", "50539", standardMediaNamespaces));

        // Jellyfin
        register(new AppMapping("F007D354", "Jellyfin", "Jellyfin", "592369", standardMediaNamespaces));

        // VLC / Generic Direct Video
        register(new AppMapping("698A9AFC", "VLC", "DefaultMediaReceiver", "15985", standardMediaNamespaces));
    }

    private CastAppIdMapper() {
    }

    private static void register(AppMapping mapping) {
        MAPPINGS.put(mapping.castAppId.toUpperCase(Locale.ROOT), mapping);
    }

    public static AppMapping resolve(String applicationId) {
        if (applicationId == null || applicationId.trim().isEmpty()) {
            return MAPPINGS.get("CC1AD845");
        }
        String normalized = applicationId.trim().toUpperCase(Locale.ROOT);
        AppMapping mapped = MAPPINGS.get(normalized);
        if (mapped != null) {
            return mapped;
        }
        return new AppMapping(
                applicationId.trim(),
                "Cast Receiver (" + applicationId.trim() + ")",
                applicationId.trim(),
                "15985",
                Arrays.asList(NAMESPACE_MEDIA, NAMESPACE_RECEIVER, NAMESPACE_CONNECTION, NAMESPACE_HEARTBEAT)
        );
    }
}
