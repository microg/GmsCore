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

package com.google.android.gms.wearable;

import android.net.Uri;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Result;
import com.google.android.gms.common.api.Status;

import org.microg.gms.common.PublicApi;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@PublicApi
public interface MessageApi {
    String ACTION_MESSAGE_RECEIVED = "com.google.android.gms.wearable.MESSAGE_RECEIVED";
    int FILTER_LITERAL = 0;
    int FILTER_PREFIX = 1;
    int UNKNOWN_REQUEST_ID = -1;

    PendingResult<Status> addListener(GoogleApiClient client, MessageListener listener);

    PendingResult<Status> addListener(GoogleApiClient client, MessageListener listener, Uri uri, @FilterType int filterType);

    PendingResult<Status> removeListener(GoogleApiClient client, MessageListener listener);

    PendingResult<SendMessageResult> sendMessage(GoogleApiClient client, String nodeId, String path, byte[] data);

    @Retention(RetentionPolicy.SOURCE)
    @interface FilterType {
    }

    interface MessageListener {
        void onMessageReceived(MessageEvent messageEvent);
    }

    interface SendMessageResult extends Result {
        int getRequestId();
    }
}
