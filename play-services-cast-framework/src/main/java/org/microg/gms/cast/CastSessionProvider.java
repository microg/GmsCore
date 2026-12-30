/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import android.content.Context;

import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.CastSession;
import com.google.android.gms.cast.framework.Session;
import com.google.android.gms.cast.framework.SessionProvider;

public class CastSessionProvider extends SessionProvider {
    private final CastOptions castOptions;

    public CastSessionProvider(Context applicationContext, CastOptions castOptions) {
        super(applicationContext, buildCategory(castOptions));
        this.castOptions = castOptions;
    }

    private static String buildCategory(CastOptions options) {
        String appId = options != null ? options.getReceiverApplicationId() : null;
        if (appId == null || appId.isEmpty()) {
            appId = CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID;
        }
        if (options == null || options.getSupportedNamespaces().isEmpty()) {
            return CastMediaControlIntent.categoryForCast(appId);
        }
        return CastMediaControlIntent.categoryForCast(appId, options.getSupportedNamespaces());
    }

    @Override
    public Session createSession(String sessionId) {
        return new CastSession(getContext(), getCategory(), sessionId, castOptions);
    }

    @Override
    public boolean isSessionRecoverable() {
        return castOptions != null && castOptions.getResumeSavedSession();
    }
}
