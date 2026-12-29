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

package org.microg.gms.wearable;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.internal.AncsNotificationParcelable;
import com.google.android.gms.wearable.internal.AmsEntityUpdateParcelable;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.ChannelEventParcelable;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.MessageEventParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;

import java.util.List;

/**
 * Base class for the {@link IWearableListener.Stub} bridges that translate the low-level
 * service callbacks into the public {@link com.google.android.gms.wearable.DataApi.DataListener},
 * {@link com.google.android.gms.wearable.MessageApi.MessageListener} and
 * {@link com.google.android.gms.wearable.NodeApi.NodeListener} callbacks registered through
 * {@code GoogleApiClient}. Subclasses override only the events they care about.
 */
public abstract class BaseWearableListener extends IWearableListener.Stub {
    @Override
    public void onDataChanged(DataHolder data) {
    }

    @Override
    public void onMessageReceived(MessageEventParcelable messageEvent) {
    }

    @Override
    public void onPeerConnected(NodeParcelable node) {
    }

    @Override
    public void onPeerDisconnected(NodeParcelable node) {
    }

    @Override
    public void onConnectedNodes(List<NodeParcelable> nodes) {
    }

    @Override
    public void onNotificationReceived(AncsNotificationParcelable notification) {
    }

    @Override
    public void onChannelEvent(ChannelEventParcelable channelEvent) {
    }

    @Override
    public void onConnectedCapabilityChanged(CapabilityInfoParcelable capabilityInfo) {
    }

    @Override
    public void onEntityUpdate(AmsEntityUpdateParcelable update) {
    }
}