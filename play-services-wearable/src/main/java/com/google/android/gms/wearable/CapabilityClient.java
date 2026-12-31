/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;

import com.google.android.gms.common.api.GoogleApi;
import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Map;

@PublicApi
public abstract class CapabilityClient extends GoogleApi<Wearable.WearableOptions> {
    public static final String ACTION_CAPABILITY_CHANGED = "com.google.android.gms.wearable.CAPABILITY_CHANGED";
    public static final int FILTER_ALL = 0;
    public static final int FILTER_REACHABLE = 1;
    public static final int FILTER_LITERAL = 0;
    public static final int FILTER_PREFIX = 1;

    public CapabilityClient(Context context, Settings settings) {
        super(context, Wearable.API, Wearable.WearableOptions.DEFAULT, settings);
    }

    public CapabilityClient(Activity activity, Settings settings) {
        super(activity, Wearable.API, Wearable.WearableOptions.DEFAULT, settings);
    }

    protected CapabilityClient(Context context, Wearable.WearableOptions options, Settings settings) {
        super(context, Wearable.API, options != null ? options : Wearable.WearableOptions.DEFAULT, settings);
    }

    protected CapabilityClient(Activity activity, Wearable.WearableOptions options, Settings settings) {
        super(activity, Wearable.API, options != null ? options : Wearable.WearableOptions.DEFAULT, settings);
    }

    public abstract Task<Void> addListener(OnCapabilityChangedListener listener, String capability);

    public abstract Task<Void> addListener(OnCapabilityChangedListener listener, Uri uri, @CapabilityFilterType int filterType);

    public abstract Task<Void> addLocalCapability(String capability);

    public abstract Task<Map<String, CapabilityInfo>> getAllCapabilities(@NodeFilterType int nodeFilter);

    public abstract Task<CapabilityInfo> getCapability(String capability, @NodeFilterType int nodeFilter);

    public abstract Task<Boolean> removeListener(OnCapabilityChangedListener listener);

    public abstract Task<Boolean> removeListener(OnCapabilityChangedListener listener, String capability);

    public abstract Task<Void> removeLocalCapability(String capability);

    @Retention(RetentionPolicy.SOURCE)
    public @interface CapabilityFilterType {
    }

    @Retention(RetentionPolicy.SOURCE)
    public @interface NodeFilterType {
    }

    public interface OnCapabilityChangedListener extends CapabilityApi.CapabilityListener {
        @Override
        void onCapabilityChanged(CapabilityInfo capabilityInfo);
    }
}
