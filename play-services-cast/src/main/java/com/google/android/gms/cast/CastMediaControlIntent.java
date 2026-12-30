/*
 * Copyright (C) 2013-2017 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.android.gms.cast;

import android.text.TextUtils;

import java.util.Collection;
import java.util.Locale;

/**
 * Intent constants for use with the Cast MediaRouteProvider. This class also contains utility methods for creating
 * a control category for discovering Cast media routes that support a specific app and/or set of namespaces, to be
 * used with MediaRouteSelector.
 */
public final class CastMediaControlIntent {
    @Deprecated
    public static final String CATEGORY_CAST = "com.google.android.gms.cast.CATEGORY_CAST";
    public static final String ACTION_SYNC_STATUS = "com.google.android.gms.cast.ACTION_SYNC_STATUS";

    /**
     * The application ID for the Cast Default Media Receiver.
     */
    public static final String DEFAULT_MEDIA_RECEIVER_APPLICATION_ID = "CC1AD845";

    /**
     * An error code indicating that a Cast request has failed.
     */
    public static final int ERROR_CODE_REQUEST_FAILED = 1;

    /**
     * An error code indicating that the request could not be processed because the session could not be started.
     */
    public static final int ERROR_CODE_SESSION_START_FAILED = 2;

    /**
     * An error code indicating that the connection to the Cast device has been lost, but the system is actively
     * trying to re-establish the connection.
     */
    public static final int ERROR_CODE_TEMPORARILY_DISCONNECTED = 3;

    public static final String EXTRA_CAST_APPLICATION_ID = "com.google.android.gms.cast.EXTRA_CAST_APPLICATION_ID";
    public static final String EXTRA_CAST_RELAUNCH_APPLICATION = "com.google.android.gms.cast.EXTRA_CAST_RELAUNCH_APPLICATION";
    public static final String EXTRA_CAST_LANGUAGE_CODE = "com.google.android.gms.cast.EXTRA_CAST_LANGUAGE_CODE";
    public static final String EXTRA_CAST_STOP_APPLICATION_WHEN_SESSION_ENDS = "com.google.android.gms.cast.EXTRA_CAST_STOP_APPLICATION_WHEN_SESSION_ENDS";
    public static final String EXTRA_CUSTOM_DATA = "com.google.android.gms.cast.EXTRA_CUSTOM_DATA";
    public static final String EXTRA_DEBUG_LOGGING_ENABLED = "com.google.android.gms.cast.EXTRA_DEBUG_LOGGING_ENABLED";
    public static final String EXTRA_ERROR_CODE = "com.google.android.gms.cast.EXTRA_ERROR_CODE";

    public static final String CATEGORY_CAST_REMOTE_PLAYBACK = "com.google.android.gms.cast.CATEGORY_CAST_REMOTE_PLAYBACK";

    private CastMediaControlIntent() {
    }

    public static String categoryForCast(String applicationId) throws IllegalArgumentException {
        if (applicationId == null) {
            throw new IllegalArgumentException("applicationId cannot be null");
        }
        return buildCastCategory(CATEGORY_CAST, applicationId, null);
    }

    public static boolean isCategoryForCast(String category) {
        if (category == null) {
            return false;
        }
        return category.equals(CATEGORY_CAST) || category.startsWith(CATEGORY_CAST + "/");
    }

    public static String categoryForCast(String applicationId, Collection<String> namespaces) {
        if (applicationId == null) {
            throw new IllegalArgumentException("applicationId cannot be null");
        }
        if (namespaces == null) {
            throw new IllegalArgumentException("namespaces cannot be null");
        }
        return buildCastCategory(CATEGORY_CAST, applicationId, namespaces);
    }

    public static String categoryForCast(Collection<String> namespaces) throws IllegalArgumentException {
        if (namespaces == null) {
            throw new IllegalArgumentException("namespaces cannot be null");
        }
        return buildCastCategory(CATEGORY_CAST, null, namespaces);
    }

    public static String categoryForRemotePlayback(String applicationId) throws IllegalArgumentException {
        if (applicationId == null || applicationId.isEmpty()) {
            throw new IllegalArgumentException("applicationId cannot be null or empty");
        }
        return buildCastCategory(CATEGORY_CAST_REMOTE_PLAYBACK, applicationId, null);
    }

    public static String categoryForRemotePlayback() {
        return buildCastCategory(CATEGORY_CAST_REMOTE_PLAYBACK, null, null);
    }

    private static String buildCastCategory(String baseCategory, String applicationId, Collection<String> namespaces) {
        StringBuilder sb = new StringBuilder(baseCategory);
        if (applicationId != null) {
            String upperAppId = applicationId.toUpperCase(Locale.ROOT);
            if (!upperAppId.matches("[A-F0-9]+") && !applicationId.matches("[A-Za-z0-9_\\-]+")) {
                throw new IllegalArgumentException("Invalid application ID: " + applicationId);
            }
            sb.append("/").append(applicationId);
        }
        if (namespaces != null) {
            synchronized (namespaces) {
                if (namespaces.isEmpty() && applicationId == null) {
                    throw new IllegalArgumentException("Must specify at least one namespace");
                }
                if (applicationId == null) {
                    sb.append("/");
                }
                sb.append("/");
                boolean first = true;
                for (String ns : namespaces) {
                    if (ns == null || ns.trim().isEmpty()) {
                        throw new IllegalArgumentException("Namespaces must not be null or empty");
                    }
                    if (!first) {
                        sb.append(",");
                    }
                    first = false;
                    sb.append(encodeNamespace(ns));
                }
            }
        }
        return sb.toString();
    }

    private static String encodeNamespace(String namespace) {
        if (namespace.matches("[A-Za-z0-9_\\-:\\.]+")) {
            return namespace;
        }
        StringBuilder sb = new StringBuilder(namespace.length());
        for (int i = 0; i < namespace.length(); i++) {
            char c = namespace.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == ':' || c == '.') {
                sb.append(c);
            } else {
                sb.append(String.format(Locale.ROOT, "%%%04x", (int) c));
            }
        }
        return sb.toString();
    }

    public static String languageTagForLocale(Locale locale) {
        if (locale == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(locale.getLanguage());
        if (!locale.getCountry().isEmpty()) sb.append('-').append(locale.getCountry());
        if (!locale.getVariant().isEmpty()) sb.append('-').append(locale.getVariant());
        return sb.toString();
    }
}
