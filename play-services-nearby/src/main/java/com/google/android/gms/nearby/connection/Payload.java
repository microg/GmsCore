/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class Payload {
    public enum Type {
        BYTES,
        FILE,
        STREAM
    }

    private final Type type;
    private final byte[] bytes;

    private Payload(Type type, byte[] bytes) {
        this.type = type;
        this.bytes = bytes;
    }

    public static Payload fromBytes(byte[] bytes) {
        if (bytes == null) bytes = new byte[0];
        return new Payload(Type.BYTES, bytes.clone());
    }

    public Type getType() {
        return type;
    }

    public byte[] asBytes() {
        return bytes.clone();
    }
}
