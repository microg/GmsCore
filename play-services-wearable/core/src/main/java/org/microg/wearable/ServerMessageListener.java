/*
 * SPDX-FileCopyrightText: 2015, 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.wearable;

import org.microg.wearable.proto.Connect;
import org.microg.wearable.proto.RootMessage;

import java.io.IOException;

public abstract class ServerMessageListener extends MessageListener {
    private final Connect localConnect;
    private volatile Connect remoteConnect;

    protected ServerMessageListener(Connect localConnect) {
        this.localConnect = localConnect;
    }

    public Connect getLocalConnect() {
        return localConnect;
    }

    public Connect getRemoteConnect() {
        return remoteConnect;
    }

    @Override
    public void onConnected(WearableConnection connection) {
        super.onConnected(connection);
        try {
            connection.writeMessage(new RootMessage.Builder().connect(localConnect).build());
        } catch (IOException ignored) {
        }
    }

    @Override
    public void onConnect(Connect connect) {
        this.remoteConnect = connect;
    }
}
