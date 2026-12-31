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

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.Map;

public class RpcHelper {
    private final Map<String, RpcConnectionState> rpcStateMap = new HashMap<String, RpcConnectionState>();
    private final SharedPreferences preferences;
    private final Context context;

    public RpcHelper(Context context) {
        this.context = context;
        this.preferences = context.getSharedPreferences("wearable.rpc_service.settings", 0);
    }

    private String getRpcConnectionId(String packageName, String targetNodeId, String path, int messageOption) {
        String mode = messageOption == 1 ? "hi" : "lo";
        if (packageName.equals("com.google.android.wearable.app") && path.startsWith("/s3"))
            mode = "voice";
        return targetNodeId + ":" + mode;
    }

    public RpcHelper.RpcConnectionState useConnectionState(String packageName, String targetNodeId, String path) {
        return useConnectionState(packageName, targetNodeId, path, 0);
    }

    public RpcConnectionState useConnectionState(String packageName, String targetNodeId, String path, int messageOption) {
        return useConnectionState(packageName, targetNodeId, path, messageOption, null);
    }

    /**
     * Request ids must stay contiguous per mode: the peer reorders each mode's requests by (generation, requestId).
     * A combined id still in use therefore moves the mode to a new generation instead of skipping ids; the peer resets
     * its queue for that mode on a generation change.
     */
    public RpcConnectionState useConnectionState(String packageName, String targetNodeId, String path, int messageOption, ReplyIdFilter inUse) {
        String rpcConnectionId = getRpcConnectionId(packageName, targetNodeId, path, messageOption);
        synchronized (rpcStateMap) {
            RpcHelper.RpcConnectionState res = rpcStateMap.get(rpcConnectionId);
            if (res == null) {
                res = new RpcConnectionState(nextGeneration(rpcConnectionId));
                rpcStateMap.put(rpcConnectionId, res);
            }
            res.lastRequestId++;
            while (inUse != null && inUse.isInUse(res.combinedRequestId())) {
                res.generation = nextGeneration(rpcConnectionId);
                res.lastRequestId = 1;
            }
            return res.freeze();
        }
    }

    private int nextGeneration(String rpcConnectionId) {
        int g = preferences.getInt(rpcConnectionId, 1)+1;
        preferences.edit().putInt(rpcConnectionId, g).apply();
        return g;
    }

    public interface ReplyIdFilter {
        boolean isInUse(int combinedRequestId);
    }

    public static class RpcConnectionState {
        public int generation;
        public int lastRequestId;

        public RpcConnectionState(int generation) {
            this.generation = generation;
        }

        public int combinedRequestId() {
            return (generation + 527) * 31 + lastRequestId;
        }

        public RpcConnectionState freeze() {
            RpcConnectionState res = new RpcConnectionState(generation);
            res.lastRequestId = lastRequestId;
            return res;
        }
    }
}
