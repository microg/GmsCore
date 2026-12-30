/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.internal;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.cast.framework.media.internal.IFetchBitmapTask;
import com.google.android.gms.cast.framework.media.internal.IFetchBitmapTaskProgressPublisher;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class FetchBitmapTaskImpl extends IFetchBitmapTask.Stub {
    private static final String TAG = "GmsCastFetchBitmap";
    private static final int TIMEOUT_MS = 5000;
    private static final long DEFAULT_MAX_BYTES = 8L * 1024L * 1024L;

    private final Context context;
    private final IFetchBitmapTaskProgressPublisher progressPublisher;
    private final int targetWidth;
    private final int targetHeight;
    private final boolean filter;
    private final long maxBytes;

    public FetchBitmapTaskImpl(
            IObjectWrapper contextWrapper,
            IObjectWrapper asyncTaskWrapper,
            IFetchBitmapTaskProgressPublisher progressPublisher,
            int width,
            int height,
            boolean filter,
            long maxBytes) {
        Object unwrappedCtx = contextWrapper != null ? ObjectWrapper.unwrap(contextWrapper) : null;
        this.context = unwrappedCtx instanceof Context ? (Context) unwrappedCtx : null;
        this.progressPublisher = progressPublisher;
        this.targetWidth = Math.max(0, width);
        this.targetHeight = Math.max(0, height);
        this.filter = filter;
        this.maxBytes = maxBytes > 0 ? maxBytes : DEFAULT_MAX_BYTES;
    }

    @Override
    public Bitmap fetch(Uri uri) throws RemoteException {
        if (uri == null) {
            return null;
        }
        String scheme = uri.getScheme();
        byte[] rawBytes;
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
            rawBytes = downloadHttp(uri.toString());
        } else if (context != null) {
            rawBytes = readContentUri(context.getContentResolver(), uri);
        } else {
            return null;
        }

        if (rawBytes == null || rawBytes.length == 0) {
            return null;
        }

        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }

            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, targetWidth, targetHeight);
            Bitmap decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.length, decodeOpts);
            if (decoded == null) {
                return null;
            }
            if (targetWidth > 0 && targetHeight > 0
                    && (decoded.getWidth() > targetWidth || decoded.getHeight() > targetHeight)) {
                Bitmap scaled = Bitmap.createScaledBitmap(decoded, targetWidth, targetHeight, filter);
                if (scaled != decoded) {
                    decoded.recycle();
                }
                return scaled;
            }
            return decoded;
        } catch (OutOfMemoryError | Exception e) {
            Log.w(TAG, "Failed decoding Cast artwork bitmap: " + e.getMessage());
            return null;
        }
    }

    private byte[] downloadHttp(String urlString) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlString).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) {
                return null;
            }
            long total = android.os.Build.VERSION.SDK_INT >= 24 ? conn.getContentLengthLong() : conn.getContentLength();
            if (total > maxBytes) {
                return null;
            }
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                long downloaded = 0L;
                int n;
                while ((n = in.read(buf)) != -1) {
                    downloaded += n;
                    if (downloaded > maxBytes) {
                        return null;
                    }
                    out.write(buf, 0, n);
                    if (progressPublisher != null && total > 0) {
                        try {
                            progressPublisher.publishProgress(downloaded, total);
                        } catch (RemoteException ignored) {
                        }
                    }
                }
                return out.toByteArray();
            }
        } catch (Exception e) {
            Log.d(TAG, "HTTP bitmap download failed: " + e.getMessage());
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private byte[] readContentUri(ContentResolver resolver, Uri uri) {
        try (InputStream in = resolver.openInputStream(uri);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) return null;
            byte[] buf = new byte[4096];
            long total = 0L;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) return null;
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private static int computeInSampleSize(int width, int height, int reqWidth, int reqHeight) {
        int inSampleSize = 1;
        if (reqWidth > 0 && reqHeight > 0 && (height > reqHeight || width > reqWidth)) {
            int halfHeight = height / 2;
            int halfWidth = width / 2;
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2;
            }
        }
        return Math.max(1, inSampleSize);
    }
}
