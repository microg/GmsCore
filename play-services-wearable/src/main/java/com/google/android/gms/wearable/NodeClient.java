/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import android.app.Activity;
import android.content.Context;

import com.google.android.gms.common.api.GoogleApi;
import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

import java.util.List;

@PublicApi
public abstract class NodeClient extends GoogleApi<Wearable.WearableOptions> {
    public static final String ACTION_NODE_MIGRATED = "com.google.android.gms.wearable.NODE_MIGRATED";

    public NodeClient(Context context, Settings settings) {
        super(context, Wearable.API, Wearable.WearableOptions.DEFAULT, settings);
    }

    public NodeClient(Activity activity, Settings settings) {
        super(activity, Wearable.API, Wearable.WearableOptions.DEFAULT, settings);
    }

    protected NodeClient(Context context, Wearable.WearableOptions options, Settings settings) {
        super(context, Wearable.API, options != null ? options : Wearable.WearableOptions.DEFAULT, settings);
    }

    protected NodeClient(Activity activity, Wearable.WearableOptions options, Settings settings) {
        super(activity, Wearable.API, options != null ? options : Wearable.WearableOptions.DEFAULT, settings);
    }

    public abstract Task<String> getCompanionPackageForNode(String nodeId);

    public abstract Task<List<Node>> getConnectedNodes();

    public abstract Task<Node> getLocalNode();

    public abstract Task<String> getNodeId(String packageName);

    public interface OnNodeMigratedListener {
        void onNodeMigrated(String nodeId, DataItemBuffer archive);
    }
}
