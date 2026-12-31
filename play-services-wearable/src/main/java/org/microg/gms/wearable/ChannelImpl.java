/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.Context;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.wearable.Channel;
import com.google.android.gms.wearable.ChannelApi;
import com.google.android.gms.wearable.ChannelClient;
import com.google.android.gms.wearable.ChannelIOException;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.ChannelParcelable;
import com.google.android.gms.wearable.internal.ChannelReceiveFileResponse;
import com.google.android.gms.wearable.internal.ChannelSendFileResponse;
import com.google.android.gms.wearable.internal.CloseChannelResponse;
import com.google.android.gms.wearable.internal.GetChannelInputStreamResponse;
import com.google.android.gms.wearable.internal.GetChannelOutputStreamResponse;
import com.google.android.gms.wearable.internal.IChannelStreamCallbacks;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;

import org.microg.gms.common.GmsConnector;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

public class ChannelImpl extends ChannelParcelable implements Channel, ChannelClient.Channel {
    private ChannelImpl() {
        super();
    }

    public ChannelImpl(String token, String nodeId, String path) {
        super(token, nodeId, path);
    }

    public ChannelImpl(ChannelParcelable wrapped) {
        this(wrapped.token, wrapped.nodeId, wrapped.path);
    }

    public static Object scopedKey(Object listener, String token) {
        return Arrays.asList(listener, token);
    }

    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, final ChannelApi.ChannelListener listener) {
        if (listener == null) throw new IllegalArgumentException("listener must not be null");
        final Looper looper = client != null ? client.getLooper() : Looper.getMainLooper();
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateChannelStub(scopedKey(listener, token), listener, looper);
            IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createFilter(ChannelApi.ACTION_CHANNEL_EVENT)};
            wearClient.getServiceInterface().addListener(new BaseWearableCallbacks() {
                @Override
                public void onStatus(Status status) {
                    resultProvider.onResultAvailable(status);
                }
            }, new AddListenerRequest(stub, filters, token, null));
        });
    }

    @Override
    public PendingResult<Status> close(GoogleApiClient client) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().closeChannel(new BaseWearableCallbacks() {
                    @Override
                    public void onCloseChannelResponse(CloseChannelResponse response) {
                        resultProvider.onResultAvailable(new Status(response.statusCode));
                    }
                }, token));
    }

    @Override
    public PendingResult<Status> close(GoogleApiClient client, final int errorCode) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().closeChannelWithError(new BaseWearableCallbacks() {
                    @Override
                    public void onCloseChannelResponse(CloseChannelResponse response) {
                        resultProvider.onResultAvailable(new Status(response.statusCode));
                    }
                }, token, errorCode));
    }

    @Override
    public PendingResult<GetInputStreamResult> getInputStream(GoogleApiClient client) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, GetInputStreamResult>) (wearClient, resultProvider) -> {
            final StreamStateHolder state = new StreamStateHolder();
            wearClient.getServiceInterface().getChannelInputStream(new BaseWearableCallbacks() {
                @Override
                public void onGetChannelInputStreamResponse(GetChannelInputStreamResponse response) {
                    InputStream stream = response.fileDescriptor != null
                            ? new ChannelInputStream(new ParcelFileDescriptor.AutoCloseInputStream(response.fileDescriptor), state)
                            : null;
                    resultProvider.onResultAvailable(new GetInputStreamResultImpl(new Status(response.statusCode), stream));
                }
            }, state, token);
        });
    }

    @Override
    public PendingResult<GetOutputStreamResult> getOutputStream(GoogleApiClient client) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, GetOutputStreamResult>) (wearClient, resultProvider) -> {
            final StreamStateHolder state = new StreamStateHolder();
            wearClient.getServiceInterface().getChannelOutputStream(new BaseWearableCallbacks() {
                @Override
                public void onGetChannelOutputStreamResponse(GetChannelOutputStreamResponse response) {
                    OutputStream stream = response.fileDescriptor != null
                            ? new ChannelOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(response.fileDescriptor), state)
                            : null;
                    resultProvider.onResultAvailable(new GetOutputStreamResultImpl(new Status(response.statusCode), stream));
                }
            }, state, token);
        });
    }

    @Override
    public String getNodeId() {
        return nodeId;
    }

    @Override
    public String getPath() {
        return path;
    }

    public String getToken() {
        return token;
    }

    public static ParcelFileDescriptor openFileUri(Context context, Uri uri, String mode) throws FileNotFoundException {
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
            int flags = mode.contains("w")
                    ? (ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_CREATE | (mode.contains("a") ? ParcelFileDescriptor.MODE_APPEND : ParcelFileDescriptor.MODE_TRUNCATE))
                    : ParcelFileDescriptor.MODE_READ_ONLY;
            return ParcelFileDescriptor.open(new File(uri.getPath()), flags);
        }
        return context.getContentResolver().openFileDescriptor(uri, mode);
    }

    @Override
    public PendingResult<Status> receiveFile(final GoogleApiClient client, final Uri uri, final boolean append) {
        if (uri == null) throw new IllegalArgumentException("uri must not be null");
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            final ParcelFileDescriptor pfd;
            try {
                pfd = openFileUri(wearClient.getContext(), uri, append ? "wa" : "w");
            } catch (FileNotFoundException e) {
                resultProvider.onResultAvailable(new Status(CommonStatusCodes.ERROR));
                return;
            }
            if (pfd == null) {
                resultProvider.onResultAvailable(new Status(CommonStatusCodes.ERROR));
                return;
            }
            try {
                wearClient.getServiceInterface().writeChannelInputToFd(new BaseWearableCallbacks() {
                    @Override
                    public void onChannelReceiveFileResponse(ChannelReceiveFileResponse response) {
                        resultProvider.onResultAvailable(new Status(response.statusCode));
                    }
                }, token, pfd);
            } finally {
                try {
                    pfd.close();
                } catch (IOException ignored) {
                }
            }
        });
    }

    @Override
    public PendingResult<Status> removeListener(GoogleApiClient client, final ChannelApi.ChannelListener listener) {
        if (listener == null) throw new IllegalArgumentException("listener must not be null");
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            IWearableListener stub = WearableListenerPool.INSTANCE.removeStub(scopedKey(listener, token));
            if (stub == null) {
                resultProvider.onResultAvailable(new Status(WearableStatusCodes.UNKNOWN_LISTENER));
                return;
            }
            wearClient.getServiceInterface().removeListener(new BaseWearableCallbacks() {
                @Override
                public void onStatus(Status status) {
                    resultProvider.onResultAvailable(status);
                }
            }, new RemoveListenerRequest(stub));
        });
    }

    @Override
    public PendingResult<Status> sendFile(GoogleApiClient client, Uri uri) {
        return sendFile(client, uri, 0L, -1L);
    }

    @Override
    public PendingResult<Status> sendFile(GoogleApiClient client, final Uri uri, final long startOffset, final long length) {
        if (uri == null) throw new IllegalArgumentException("uri must not be null");
        if (startOffset < 0L) throw new IllegalArgumentException("startOffset is negative: " + startOffset);
        if (length < 0L && length != -1L) throw new IllegalArgumentException("invalid length: " + length);
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            final ParcelFileDescriptor pfd;
            try {
                pfd = openFileUri(wearClient.getContext(), uri, "r");
            } catch (FileNotFoundException e) {
                resultProvider.onResultAvailable(new Status(CommonStatusCodes.ERROR));
                return;
            }
            if (pfd == null) {
                resultProvider.onResultAvailable(new Status(CommonStatusCodes.ERROR));
                return;
            }
            try {
                wearClient.getServiceInterface().readChannelOutputFromFd(new BaseWearableCallbacks() {
                    @Override
                    public void onChannelSendFileResponse(ChannelSendFileResponse response) {
                        resultProvider.onResultAvailable(new Status(response.statusCode));
                    }
                }, token, pfd, startOffset, length);
            } finally {
                try {
                    pfd.close();
                } catch (IOException ignored) {
                }
            }
        });
    }

    public static final class StreamStateHolder extends IChannelStreamCallbacks.Stub {
        volatile boolean unexpectedClose = false;
        volatile int closeReason = 0;
        volatile int appErrorCode = 0;

        @Override
        public void onChannelUnexpectedlyClosed(int closeReason, int appSpecificErrorCode) {
            this.closeReason = closeReason;
            this.appErrorCode = appSpecificErrorCode;
            this.unexpectedClose = (closeReason != ChannelApi.ChannelListener.CLOSE_REASON_NORMAL);
        }

        void throwIfUnexpectedClose() throws ChannelIOException {
            if (unexpectedClose) {
                throw new ChannelIOException("Channel closed unexpectedly before stream EOF", closeReason, appErrorCode);
            }
        }
    }

    public static final class ChannelInputStream extends InputStream {
        private final InputStream delegate;
        private final StreamStateHolder state;

        public ChannelInputStream(InputStream delegate, StreamStateHolder state) {
            this.delegate = delegate;
            this.state = state;
        }

        private int checkRead(int result) throws ChannelIOException {
            if (result == -1) {
                state.throwIfUnexpectedClose();
            }
            return result;
        }

        @Override
        public int read() throws IOException {
            return checkRead(delegate.read());
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            return checkRead(delegate.read(b, off, len));
        }

        @Override
        public int available() throws IOException {
            return delegate.available();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }

    public static final class ChannelOutputStream extends OutputStream {
        private final OutputStream delegate;
        private final StreamStateHolder state;

        public ChannelOutputStream(OutputStream delegate, StreamStateHolder state) {
            this.delegate = delegate;
            this.state = state;
        }

        @Override
        public void write(int b) throws IOException {
            try {
                delegate.write(b);
            } catch (IOException e) {
                state.throwIfUnexpectedClose();
                throw e;
            }
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            try {
                delegate.write(b, off, len);
            } catch (IOException e) {
                state.throwIfUnexpectedClose();
                throw e;
            }
        }

        @Override
        public void flush() throws IOException {
            try {
                delegate.flush();
            } catch (IOException e) {
                state.throwIfUnexpectedClose();
                throw e;
            }
        }

        @Override
        public void close() throws IOException {
            try {
                delegate.close();
            } catch (IOException e) {
                state.throwIfUnexpectedClose();
                throw e;
            }
        }
    }

    public static final class GetInputStreamResultImpl implements GetInputStreamResult {
        private final Status status;
        private final InputStream inputStream;

        public GetInputStreamResultImpl(Status status, InputStream inputStream) {
            this.status = status;
            this.inputStream = inputStream;
        }

        @Override
        public InputStream getInputStream() {
            return inputStream;
        }

        @Override
        public void release() {
            if (inputStream != null) {
                try {
                    inputStream.close();
                } catch (IOException ignored) {
                }
            }
        }

        @Override
        public Status getStatus() {
            return status;
        }
    }

    public static final class GetOutputStreamResultImpl implements GetOutputStreamResult {
        private final Status status;
        private final OutputStream outputStream;

        public GetOutputStreamResultImpl(Status status, OutputStream outputStream) {
            this.status = status;
            this.outputStream = outputStream;
        }

        @Override
        public OutputStream getOutputStream() {
            return outputStream;
        }

        @Override
        public void release() {
            if (outputStream != null) {
                try {
                    outputStream.close();
                } catch (IOException ignored) {
                }
            }
        }

        @Override
        public Status getStatus() {
            return status;
        }
    }

    public static final Creator<ChannelImpl> CREATOR = new AutoCreator<ChannelImpl>(ChannelImpl.class);
}
