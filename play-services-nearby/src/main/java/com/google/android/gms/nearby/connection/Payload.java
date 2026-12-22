/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import android.os.ParcelFileDescriptor;

import org.microg.gms.common.PublicApi;

import java.io.File;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicLong;

@PublicApi
public final class Payload {
    public @interface Type {
        int BYTES = 1;
        int FILE = 2;
        int STREAM = 3;
    }

    private static final AtomicLong NEXT_ID = new AtomicLong(1);

    private final long id;
    private final int type;
    private final byte[] bytes;
    private long offset;

    private Payload(int type, byte[] bytes) {
        this.id = NEXT_ID.getAndIncrement();
        this.type = type;
        this.bytes = bytes;
    }

    public static Payload fromBytes(byte[] bytes) {
        if (bytes == null) bytes = new byte[0];
        return new Payload(Type.BYTES, bytes.clone());
    }

    public static Payload fromFile(File javaFile) {
        throw new UnsupportedOperationException("file payloads are not yet implemented");
    }

    public static Payload fromFile(ParcelFileDescriptor pfd) {
        throw new UnsupportedOperationException("file payloads are not yet implemented");
    }

    public static Payload fromStream(InputStream inputStream) {
        throw new UnsupportedOperationException("stream payloads are not yet implemented");
    }

    public static Payload fromStream(ParcelFileDescriptor pfd) {
        throw new UnsupportedOperationException("stream payloads are not yet implemented");
    }

    public long getId() {
        return id;
    }

    public int getType() {
        return type;
    }

    public byte[] asBytes() {
        if (type != Type.BYTES || bytes == null) return null;
        return bytes.clone();
    }

    public File asFile() {
        return null;
    }

    public Stream asStream() {
        return null;
    }

    public long getOffset() {
        return offset;
    }

    public void setOffset(long offset) {
        this.offset = offset;
    }

    public void setFileName(String name) {
    }

    public void setParentFolder(String parentFolder) {
    }

    public void setSensitive(boolean isSensitive) {
    }

    public void close() {
    }

    public static final class File {
        private File() {
        }

        public ParcelFileDescriptor getParcelFileDescriptor() {
            return null;
        }

        public long getSize() {
            return 0;
        }
    }

    public static final class Stream {
        private Stream() {
        }

        public InputStream getInputStream() {
            return null;
        }
    }
}
