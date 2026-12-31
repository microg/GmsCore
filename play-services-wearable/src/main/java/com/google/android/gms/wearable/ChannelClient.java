/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Parcelable;

import com.google.android.gms.common.api.GoogleApi;
import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@PublicApi
public abstract class ChannelClient extends GoogleApi<Wearable.WearableOptions> {
    public static final String ACTION_CHANNEL_EVENT = "com.google.android.gms.wearable.CHANNEL_EVENT";

    public ChannelClient(Context context, Settings settings) {
        super(context, Wearable.API, Wearable.WearableOptions.DEFAULT, settings);
    }

    public ChannelClient(Activity activity, Settings settings) {
        super(activity, Wearable.API, Wearable.WearableOptions.DEFAULT, settings);
    }

    protected ChannelClient(Context context, Wearable.WearableOptions options, Settings settings) {
        super(context, Wearable.API, options != null ? options : Wearable.WearableOptions.DEFAULT, settings);
    }

    protected ChannelClient(Activity activity, Wearable.WearableOptions options, Settings settings) {
        super(activity, Wearable.API, options != null ? options : Wearable.WearableOptions.DEFAULT, settings);
    }

    public abstract Task<Void> close(Channel channel);

    public abstract Task<Void> close(Channel channel, int errorCode);

    public abstract Task<InputStream> getInputStream(Channel channel);

    public abstract Task<OutputStream> getOutputStream(Channel channel);

    public abstract Task<Channel> openChannel(String nodeId, String path);

    public abstract Task<Void> receiveFile(Channel channel, Uri uri, boolean append);

    public abstract Task<Void> registerChannelCallback(ChannelCallback callback);

    public abstract Task<Void> registerChannelCallback(Channel channel, ChannelCallback callback);

    public abstract Task<Void> sendFile(Channel channel, Uri uri);

    public abstract Task<Void> sendFile(Channel channel, Uri uri, long startOffset, long length);

    public abstract Task<Boolean> unregisterChannelCallback(ChannelCallback callback);

    public abstract Task<Boolean> unregisterChannelCallback(Channel channel, ChannelCallback callback);

    public interface Channel extends Parcelable {
        String getNodeId();

        String getPath();
    }

    @Retention(RetentionPolicy.SOURCE)
    public @interface CloseReason {
    }

    public abstract static class ChannelCallback {
        public static final int CLOSE_REASON_NORMAL = 0;
        public static final int CLOSE_REASON_DISCONNECTED = 1;
        public static final int CLOSE_REASON_REMOTE_CLOSE = 2;
        public static final int CLOSE_REASON_LOCAL_CLOSE = 3;
        public static final int CLOSE_REASON_CONNECTION_TIMEOUT = 4;

        public void onChannelOpened(Channel channel) {
        }

        public void onChannelClosed(Channel channel, @CloseReason int closeReason, int appSpecificErrorCode) {
        }

        public void onInputClosed(Channel channel, @CloseReason int closeReason, int appSpecificErrorCode) {
        }

        public void onOutputClosed(Channel channel, @CloseReason int closeReason, int appSpecificErrorCode) {
        }
    }
}
