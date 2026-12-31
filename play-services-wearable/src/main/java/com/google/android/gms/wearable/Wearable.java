/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;

import com.google.android.gms.common.api.Api;
import com.google.android.gms.common.api.GoogleApi;
import com.google.android.gms.common.api.GoogleApiClient;

import org.microg.gms.common.PublicApi;
import org.microg.gms.wearable.CapabilityApiImpl;
import org.microg.gms.wearable.ChannelApiImpl;
import org.microg.gms.wearable.DataApiImpl;
import org.microg.gms.wearable.MessageApiImpl;
import org.microg.gms.wearable.NodeApiImpl;
import org.microg.gms.wearable.WearableApiClientBuilder;

import java.util.Arrays;

/**
 * An API for the Wear OS platform.
 */
@PublicApi
public class Wearable {
    /**
     * Token to pass to {@link GoogleApiClient.Builder#addApi(Api)} to enable the Wearable features.
     */
    public static final Api<WearableOptions> API = new Api<WearableOptions>(new WearableApiClientBuilder());

    public static final DataApi DataApi = new DataApiImpl();
    public static final CapabilityApi CapabilityApi = new CapabilityApiImpl();
    public static final MessageApi MessageApi = new MessageApiImpl();
    public static final NodeApi NodeApi = new NodeApiImpl();
    public static final ChannelApi ChannelApi = new ChannelApiImpl();

    private Wearable() {
    }

    public static DataClient getDataClient(Context context) {
        return getDataClient(context, WearableOptions.DEFAULT);
    }

    public static DataClient getDataClient(Activity activity) {
        return getDataClient(activity, WearableOptions.DEFAULT);
    }

    public static DataClient getDataClient(Context context, WearableOptions options) {
        WearableOptions resolved = options != null ? options : WearableOptions.DEFAULT;
        return new WearableClientsImpl.DataClientImpl(context, resolved, resolved.toGoogleApiSettings());
    }

    public static DataClient getDataClient(Activity activity, WearableOptions options) {
        WearableOptions resolved = options != null ? options : WearableOptions.DEFAULT;
        return new WearableClientsImpl.DataClientImpl(activity, resolved, resolved.toGoogleApiSettings());
    }

    public static MessageClient getMessageClient(Context context) {
        return getMessageClient(context, WearableOptions.DEFAULT);
    }

    public static MessageClient getMessageClient(Activity activity) {
        return getMessageClient(activity, WearableOptions.DEFAULT);
    }

    public static MessageClient getMessageClient(Context context, WearableOptions options) {
        WearableOptions resolved = options != null ? options : WearableOptions.DEFAULT;
        return new WearableClientsImpl.MessageClientImpl(context, resolved, resolved.toGoogleApiSettings());
    }

    public static MessageClient getMessageClient(Activity activity, WearableOptions options) {
        WearableOptions resolved = options != null ? options : WearableOptions.DEFAULT;
        return new WearableClientsImpl.MessageClientImpl(activity, resolved, resolved.toGoogleApiSettings());
    }

    public static NodeClient getNodeClient(Context context) {
        return getNodeClient(context, WearableOptions.DEFAULT);
    }

    public static NodeClient getNodeClient(Activity activity) {
        return getNodeClient(activity, WearableOptions.DEFAULT);
    }

    public static NodeClient getNodeClient(Context context, WearableOptions options) {
        WearableOptions resolved = options != null ? options : WearableOptions.DEFAULT;
        return new WearableClientsImpl.NodeClientImpl(context, resolved, resolved.toGoogleApiSettings());
    }

    public static NodeClient getNodeClient(Activity activity, WearableOptions options) {
        WearableOptions resolved = options != null ? options : WearableOptions.DEFAULT;
        return new WearableClientsImpl.NodeClientImpl(activity, resolved, resolved.toGoogleApiSettings());
    }

    public static CapabilityClient getCapabilityClient(Context context) {
        return getCapabilityClient(context, WearableOptions.DEFAULT);
    }

    public static CapabilityClient getCapabilityClient(Activity activity) {
        return getCapabilityClient(activity, WearableOptions.DEFAULT);
    }

    public static CapabilityClient getCapabilityClient(Context context, WearableOptions options) {
        WearableOptions resolved = options != null ? options : WearableOptions.DEFAULT;
        return new WearableClientsImpl.CapabilityClientImpl(context, resolved, resolved.toGoogleApiSettings());
    }

    public static CapabilityClient getCapabilityClient(Activity activity, WearableOptions options) {
        WearableOptions resolved = options != null ? options : WearableOptions.DEFAULT;
        return new WearableClientsImpl.CapabilityClientImpl(activity, resolved, resolved.toGoogleApiSettings());
    }

    public static ChannelClient getChannelClient(Context context) {
        return getChannelClient(context, WearableOptions.DEFAULT);
    }

    public static ChannelClient getChannelClient(Activity activity) {
        return getChannelClient(activity, WearableOptions.DEFAULT);
    }

    public static ChannelClient getChannelClient(Context context, WearableOptions options) {
        WearableOptions resolved = options != null ? options : WearableOptions.DEFAULT;
        return new WearableClientsImpl.ChannelClientImpl(context, resolved, resolved.toGoogleApiSettings());
    }

    public static ChannelClient getChannelClient(Activity activity, WearableOptions options) {
        WearableOptions resolved = options != null ? options : WearableOptions.DEFAULT;
        return new WearableClientsImpl.ChannelClientImpl(activity, resolved, resolved.toGoogleApiSettings());
    }

    public static final class WearableOptions implements Api.ApiOptions.Optional {
        @PublicApi(exclude = true)
        public static final WearableOptions DEFAULT = new Builder().build();

        @PublicApi(exclude = true)
        public boolean firstPartyMode = false;
        private final Looper looper;

        public WearableOptions() {
            this.looper = null;
        }

        private WearableOptions(Builder builder) {
            this.looper = builder.looper;
            this.firstPartyMode = builder.firstPartyMode;
        }

        @PublicApi(exclude = true)
        public GoogleApi.Settings toGoogleApiSettings() {
            if (looper == null) return GoogleApi.Settings.DEFAULT_SETTINGS;
            return new GoogleApi.Settings.Builder().setLooper(looper).build();
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof WearableOptions)) return false;
            WearableOptions that = (WearableOptions) o;
            return firstPartyMode == that.firstPartyMode
                    && (looper != null ? looper.equals(that.looper) : that.looper == null);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(new Object[]{WearableOptions.class, firstPartyMode, looper});
        }

        public static class Builder {
            private Looper looper;
            private boolean firstPartyMode = false;

            public Builder setLooper(Looper looper) {
                this.looper = looper;
                return this;
            }

            @PublicApi(exclude = true)
            public Builder setFirstPartyMode(boolean firstPartyMode) {
                this.firstPartyMode = firstPartyMode;
                return this;
            }

            public WearableOptions build() {
                return new WearableOptions(this);
            }
        }
    }
}
