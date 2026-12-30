/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.MenuItemCompat;
import androidx.mediarouter.app.MediaRouteActionProvider;
import androidx.mediarouter.app.MediaRouteButton;
import androidx.mediarouter.media.MediaRouteSelector;

import org.microg.gms.common.PublicApi;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

@PublicApi
public final class CastButtonFactory {
    private static final List<WeakReference<MenuItem>> trackedMenuItems = new ArrayList<>();
    private static final List<WeakReference<MediaRouteButton>> trackedButtons = new ArrayList<>();

    private CastButtonFactory() {
    }

    @Nullable
    public static MenuItem setUpMediaRouteButton(@NonNull Context context, @NonNull Menu menu, int menuResourceId) {
        if (menu == null) return null;
        MenuItem item = menu.findItem(menuResourceId);
        if (item == null) return null;

        MediaRouteActionProvider provider = (MediaRouteActionProvider) MenuItemCompat.getActionProvider(item);
        if (provider != null) {
            CastContext castContext = getCastContextOrNull(context);
            if (castContext != null) {
                MediaRouteSelector selector = castContext.getMergedSelector();
                if (selector != null) {
                    provider.setRouteSelector(selector);
                }
            }
            synchronized (trackedMenuItems) {
                trackedMenuItems.add(new WeakReference<>(item));
            }
        }
        return item;
    }

    public static void setUpMediaRouteButton(@NonNull Context context, @NonNull MediaRouteButton button) {
        if (button == null) return;
        CastContext castContext = getCastContextOrNull(context);
        if (castContext != null) {
            MediaRouteSelector selector = castContext.getMergedSelector();
            if (selector != null) {
                button.setRouteSelector(selector);
            }
        }
        synchronized (trackedButtons) {
            trackedButtons.add(new WeakReference<>(button));
        }
    }

    private static CastContext getCastContextOrNull(Context context) {
        try {
            CastContext existing = CastContext.getSharedInstance();
            if (existing != null) return existing;
            return CastContext.getSharedInstance(context);
        } catch (Exception e) {
            return null;
        }
    }
}
