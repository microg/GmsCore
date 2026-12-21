/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable.notification;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;

/**
 * Pure-Java mapper and storm-control filter for bridging phone notifications
 * onto the Wear OS DataLayer. Intentionally free of Android framework types
 * so it can be unit-tested independently before wiring a NotificationListenerService.
 */
public class NotificationBridgeMapper {
    public static final String PATH_PREFIX = "/notification/";
    public static final int MAX_TITLE_LENGTH = 256;
    public static final int MAX_TEXT_LENGTH = 1024;
    public static final long DEFAULT_COOLDOWN_MS = 1500L;

    private final long cooldownMs;
    private final Map<String, Long> lastSentByPackage = new HashMap<>();

    public NotificationBridgeMapper() {
        this(DEFAULT_COOLDOWN_MS);
    }

    public NotificationBridgeMapper(long cooldownMs) {
        this.cooldownMs = Math.max(0L, cooldownMs);
    }

    public static final class BridgedNotification {
        public final String path;
        public final String packageName;
        public final String title;
        public final String text;
        public final long postTimeMs;

        public BridgedNotification(String path, String packageName, String title, String text, long postTimeMs) {
            this.path = path;
            this.packageName = packageName;
            this.title = title;
            this.text = text;
            this.postTimeMs = postTimeMs;
        }
    }

    public boolean shouldBridge(String packageName, String title, String text, boolean ongoing, boolean clearable) {
        if (packageName == null || packageName.trim().isEmpty()) {
            return false;
        }
        if (ongoing || !clearable) {
            return false;
        }
        return !isBlank(title) || !isBlank(text);
    }

    public synchronized boolean shouldThrottle(String packageName, long nowMs) {
        if (packageName == null || cooldownMs == 0L) {
            return false;
        }
        Long previous = lastSentByPackage.get(packageName);
        if (previous != null && (nowMs - previous) < cooldownMs) {
            return true;
        }
        lastSentByPackage.put(packageName, nowMs);
        return false;
    }

    public BridgedNotification map(
            String key,
            String packageName,
            String title,
            String text,
            long postTimeMs,
            boolean ongoing,
            boolean clearable,
            long nowMs) {
        if (!shouldBridge(packageName, title, text, ongoing, clearable)) {
            return null;
        }
        if (shouldThrottle(packageName, nowMs)) {
            return null;
        }
        String safeKey = key != null ? key : (packageName + ":" + postTimeMs);
        String path = PATH_PREFIX + shortHash(safeKey);
        return new BridgedNotification(
                path,
                packageName.trim(),
                truncate(title, MAX_TITLE_LENGTH),
                truncate(text, MAX_TEXT_LENGTH),
                postTimeMs
        );
    }

    public static String truncate(String value, int maxLen) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.length() <= maxLen) {
            return trimmed;
        }
        return trimmed.substring(0, maxLen);
    }

    public static String shortHash(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
