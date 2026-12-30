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

package org.microg.gms.cast;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.Cast;
import com.google.android.gms.cast.JoinOptions;
import com.google.android.gms.cast.LaunchOptions;
import com.google.android.gms.common.api.Api;
import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;

import org.microg.gms.common.api.GoogleApiClientImpl;

import java.io.IOException;

public class CastApiImpl implements Cast.CastApi {

    private static CastClientImpl getClient(GoogleApiClient client) {
        if (client instanceof GoogleApiClientImpl) {
            Api.Client apiClient = ((GoogleApiClientImpl) client).getApiConnection(Cast.API);
            if (apiClient instanceof CastClientImpl) {
                return (CastClientImpl) apiClient;
            }
        }
        throw new IllegalStateException("GoogleApiClient is not configured with Cast.API");
    }

    @Override
    public int getActiveInputState(GoogleApiClient client) {
        return getClient(client).getActiveInputState();
    }

    @Override
    public ApplicationMetadata getApplicationMetadata(GoogleApiClient client) {
        return getClient(client).getApplicationMetadata();
    }

    @Override
    public String getApplicationStatus(GoogleApiClient client) {
        return getClient(client).getApplicationStatus();
    }

    @Override
    public int getStandbyState(GoogleApiClient client) {
        return getClient(client).getStandbyState();
    }

    @Override
    public double getVolume(GoogleApiClient client) {
        return getClient(client).getVolume();
    }

    @Override
    public boolean isMute(GoogleApiClient client) {
        return getClient(client).isMute();
    }

    @Override
    public PendingResult<Cast.ApplicationConnectionResult> joinApplication(GoogleApiClient client) {
        return getClient(client).joinApplication(null, null, new JoinOptions());
    }

    @Override
    public PendingResult<Cast.ApplicationConnectionResult> joinApplication(GoogleApiClient client, String applicationId, String sessionId) {
        return getClient(client).joinApplication(applicationId, sessionId, new JoinOptions());
    }

    @Override
    public PendingResult<Cast.ApplicationConnectionResult> joinApplication(GoogleApiClient client, String applicationId) {
        return getClient(client).joinApplication(applicationId, null, new JoinOptions());
    }

    @Override
    public PendingResult<Cast.ApplicationConnectionResult> launchApplication(GoogleApiClient client, String applicationId, LaunchOptions launchOptions) {
        return getClient(client).launchApplication(applicationId, launchOptions);
    }

    @Override
    public PendingResult<Cast.ApplicationConnectionResult> launchApplication(GoogleApiClient client, String applicationId) {
        LaunchOptions options = new LaunchOptions();
        options.setRelaunchIfRunning(false);
        return getClient(client).launchApplication(applicationId, options);
    }

    @Override
    @Deprecated
    public PendingResult<Cast.ApplicationConnectionResult> launchApplication(GoogleApiClient client, String applicationId, boolean relaunchIfRunning) {
        LaunchOptions options = new LaunchOptions();
        options.setRelaunchIfRunning(relaunchIfRunning);
        return getClient(client).launchApplication(applicationId, options);
    }

    @Override
    public PendingResult<Status> leaveApplication(GoogleApiClient client) {
        return getClient(client).leaveApplication();
    }

    @Override
    public void removeMessageReceivedCallbacks(GoogleApiClient client, String namespace) throws IOException {
        getClient(client).removeMessageReceivedCallbacks(namespace);
    }

    @Override
    public void requestStatus(GoogleApiClient client) throws IOException {
        getClient(client).requestStatus();
    }

    @Override
    public PendingResult<Status> sendMessage(GoogleApiClient client, String namespace, String message) {
        return getClient(client).sendMessage(namespace, message);
    }

    @Override
    public void setMessageReceivedCallbacks(GoogleApiClient client, String namespace, Cast.MessageReceivedCallback callbacks) throws IOException {
        getClient(client).setMessageReceivedCallbacks(namespace, callbacks);
    }

    @Override
    public void setMute(GoogleApiClient client, boolean mute) throws IOException {
        getClient(client).setMute(mute);
    }

    @Override
    public void setVolume(GoogleApiClient client, double volume) throws IOException {
        getClient(client).setVolume(volume);
    }

    @Override
    public PendingResult<Status> stopApplication(GoogleApiClient client) {
        return getClient(client).stopApplication(null);
    }

    @Override
    public PendingResult<Status> stopApplication(GoogleApiClient client, String sessionId) {
        return getClient(client).stopApplication(sessionId);
    }
}
