/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import android.net.Uri;
import android.os.ParcelFileDescriptor;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.Closeable;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.security.SecureRandom;

public class Payload implements Closeable {
    private static final SecureRandom RANDOM = new SecureRandom();

    @Retention(RetentionPolicy.SOURCE)
    @IntDef({Type.BYTES, Type.FILE, Type.STREAM})
    public @interface Type {
        int BYTES = 1;
        int FILE = 2;
        int STREAM = 3;
    }

    private final long id;
    @Type
    private final int type;
    @Nullable
    private final byte[] bytes;
    @Nullable
    private final File file;
    @Nullable
    private final Stream stream;
    private long offset = 0L;
    private boolean sensitive = false;

    private Payload(long id, @Type int type, @Nullable byte[] bytes, @Nullable File file, @Nullable Stream stream) {
        this.id = id;
        this.type = type;
        this.bytes = bytes;
        this.file = file;
        this.stream = stream;
    }

    private static long nextId() {
        long v;
        do {
            v = RANDOM.nextLong() & Long.MAX_VALUE;
        } while (v == 0L);
        return v;
    }

    @NonNull
    public static Payload fromBytes(@NonNull byte[] bytes) {
        return fromBytes(bytes, nextId());
    }

    @NonNull
    public static Payload fromBytes(@NonNull byte[] bytes, long id) {
        return new Payload(id, Type.BYTES, bytes.clone(), null, null);
    }

    @NonNull
    public static Payload fromFile(@NonNull java.io.File file) throws FileNotFoundException {
        ParcelFileDescriptor pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        return new Payload(nextId(), Type.FILE, null, new File(file, pfd, file.length(), Uri.fromFile(file)), null);
    }

    @NonNull
    public static Payload fromFile(@NonNull ParcelFileDescriptor pfd) {
        long size = Math.max(0L, pfd.getStatSize());
        return new Payload(nextId(), Type.FILE, null, new File(null, pfd, size, null), null);
    }

    @NonNull
    public static Payload fromFile(@NonNull ParcelFileDescriptor pfd, long id) {
        long size = Math.max(0L, pfd.getStatSize());
        return new Payload(id, Type.FILE, null, new File(null, pfd, size, null), null);
    }

    @NonNull
    public static Payload fromStream(@NonNull InputStream inputStream) {
        return new Payload(nextId(), Type.STREAM, null, null, new Stream(inputStream, null));
    }

    @NonNull
    public static Payload fromStream(@NonNull ParcelFileDescriptor pfd) {
        return new Payload(nextId(), Type.STREAM, null, null, new Stream(null, pfd));
    }

    @NonNull
    public static Payload fromStream(@NonNull ParcelFileDescriptor pfd, long id) {
        return new Payload(id, Type.STREAM, null, null, new Stream(null, pfd));
    }

    public long getId() {
        return id;
    }

    @Type
    public int getType() {
        return type;
    }

    @Nullable
    public byte[] asBytes() {
        return bytes;
    }

    @Nullable
    public File asFile() {
        return file;
    }

    @Nullable
    public Stream asStream() {
        return stream;
    }

    public long getOffset() {
        return offset;
    }

    public void setOffset(long offset) {
        this.offset = Math.max(0L, offset);
    }

    public boolean isSensitive() {
        return sensitive;
    }

    public void setSensitive(boolean sensitive) {
        this.sensitive = sensitive;
    }

    @Override
    public void close() {
        if (file != null) {
            file.close();
        }
        if (stream != null) {
            stream.close();
        }
    }

    public static class File implements Closeable {
        @Nullable
        private final java.io.File javaFile;
        @Nullable
        private final ParcelFileDescriptor pfd;
        private final long size;
        @Nullable
        private final Uri uri;

        public File(@Nullable java.io.File javaFile, @Nullable ParcelFileDescriptor pfd, long size, @Nullable Uri uri) {
            this.javaFile = javaFile;
            this.pfd = pfd;
            this.size = size;
            this.uri = uri;
        }

        @Nullable
        public java.io.File asJavaFile() {
            return javaFile;
        }

        @Nullable
        public ParcelFileDescriptor asParcelFileDescriptor() {
            return pfd;
        }

        public long getSize() {
            return size;
        }

        @Nullable
        public Uri asUri() {
            return uri;
        }

        @Override
        public void close() {
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    public static class Stream implements Closeable {
        @Nullable
        private InputStream inputStream;
        @Nullable
        private final ParcelFileDescriptor pfd;

        public Stream(@Nullable InputStream inputStream, @Nullable ParcelFileDescriptor pfd) {
            this.inputStream = inputStream;
            this.pfd = pfd;
        }

        @NonNull
        public synchronized InputStream asInputStream() {
            if (inputStream == null && pfd != null) {
                inputStream = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            }
            if (inputStream == null) {
                throw new IllegalStateException("Stream payload has neither InputStream nor ParcelFileDescriptor");
            }
            return inputStream;
        }

        @Nullable
        public ParcelFileDescriptor asParcelFileDescriptor() {
            return pfd;
        }

        @Override
        public void close() {
            if (inputStream != null) {
                try {
                    inputStream.close();
                } catch (IOException ignored) {
                }
            }
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
