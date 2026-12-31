/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import android.app.Activity;
import android.content.Context;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.AddLocalCapabilityResponse;
import com.google.android.gms.wearable.internal.ChannelParcelable;
import com.google.android.gms.wearable.internal.ChannelReceiveFileResponse;
import com.google.android.gms.wearable.internal.ChannelSendFileResponse;
import com.google.android.gms.wearable.internal.CloseChannelResponse;
import com.google.android.gms.wearable.internal.DeleteDataItemsResponse;
import com.google.android.gms.wearable.internal.GetAllCapabilitiesResponse;
import com.google.android.gms.wearable.internal.GetCapabilityResponse;
import com.google.android.gms.wearable.internal.GetChannelInputStreamResponse;
import com.google.android.gms.wearable.internal.GetChannelOutputStreamResponse;
import com.google.android.gms.wearable.internal.GetCompanionPackageForNodeResponse;
import com.google.android.gms.wearable.internal.GetConnectedNodesResponse;
import com.google.android.gms.wearable.internal.GetDataItemResponse;
import com.google.android.gms.wearable.internal.GetLocalNodeResponse;
import com.google.android.gms.wearable.internal.GetNodeIdResponse;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.OpenChannelResponse;
import com.google.android.gms.wearable.internal.PutDataResponse;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;
import com.google.android.gms.wearable.internal.RemoveLocalCapabilityResponse;
import com.google.android.gms.wearable.internal.SendMessageResponse;
import com.google.android.gms.wearable.internal.SendRequestResponse;

import org.microg.gms.common.api.PendingGoogleApiCall;
import org.microg.gms.wearable.BaseWearableCallbacks;
import org.microg.gms.wearable.CapabilityApiImpl;
import org.microg.gms.wearable.ChannelImpl;
import org.microg.gms.wearable.DataApiImpl;
import org.microg.gms.wearable.WearableClientImpl;
import org.microg.gms.wearable.WearableListenerPool;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

final class WearableClientsImpl {
    private WearableClientsImpl() {
    }

    private static <T> void completeStatus(int statusCode, T value, TaskCompletionSource<T> tcs) {
        if (statusCode == CommonStatusCodes.SUCCESS) {
            tcs.setResult(value);
        } else {
            tcs.setException(new ApiException(new Status(statusCode, WearableStatusCodes.getStatusCodeString(statusCode))));
        }
    }

    private static void completeAddListener(Status status, TaskCompletionSource<Void> tcs) {
        int code = status != null ? status.getStatusCode() : CommonStatusCodes.INTERNAL_ERROR;
        if (code == CommonStatusCodes.SUCCESS || code == WearableStatusCodes.DUPLICATE_LISTENER) {
            tcs.setResult(null);
        } else {
            tcs.setException(new ApiException(status != null ? status : Status.INTERNAL_ERROR));
        }
    }

    private static void completeRemoveListener(Status status, TaskCompletionSource<Boolean> tcs) {
        int code = status != null ? status.getStatusCode() : CommonStatusCodes.INTERNAL_ERROR;
        if (code == CommonStatusCodes.SUCCESS) {
            tcs.setResult(Boolean.TRUE);
        } else if (code == WearableStatusCodes.UNKNOWN_LISTENER) {
            tcs.setResult(Boolean.FALSE);
        } else {
            tcs.setException(new ApiException(status != null ? status : Status.INTERNAL_ERROR));
        }
    }

    private static String extractToken(ChannelClient.Channel channel) {
        if (channel == null) throw new IllegalArgumentException("channel must not be null");
        if (channel instanceof ChannelParcelable) {
            return ((ChannelParcelable) channel).token;
        }
        throw new IllegalArgumentException("channel implementation is unsupported: " + channel.getClass());
    }

    static final class DataClientImpl extends DataClient {
        DataClientImpl(Context context, Wearable.WearableOptions options, Settings settings) {
            super(context, options, settings);
        }

        DataClientImpl(Activity activity, Wearable.WearableOptions options, Settings settings) {
            super(activity, options, settings);
        }

        @Override
        public Task<Void> addListener(OnDataChangedListener listener) {
            if (listener == null) throw new IllegalArgumentException("listener must not be null");
            final IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createFilter(ACTION_DATA_CHANGED)};
            return registerDataListener(listener, filters);
        }

        @Override
        public Task<Void> addListener(OnDataChangedListener listener, Uri uri, int filterType) {
            if (listener == null || uri == null) throw new IllegalArgumentException("listener and uri must not be null");
            if (filterType != FILTER_LITERAL && filterType != FILTER_PREFIX) {
                throw new IllegalArgumentException("invalid filter type: " + filterType);
            }
            final IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createFilter(ACTION_DATA_CHANGED, uri, filterType)};
            return registerDataListener(listener, filters);
        }

        private Task<Void> registerDataListener(final OnDataChangedListener listener, final IntentFilter[] filters) {
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateDataStub(listener, getLooper());
                client.getServiceInterface().addListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeAddListener(status, tcs);
                    }
                }, new AddListenerRequest(stub, filters, null, null));
            });
        }

        @Override
        public Task<Boolean> removeListener(final OnDataChangedListener listener) {
            if (listener == null) throw new IllegalArgumentException("listener must not be null");
            return scheduleTask((PendingGoogleApiCall<Boolean, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.removeStub(listener);
                if (stub == null) {
                    tcs.setResult(Boolean.FALSE);
                    return;
                }
                client.getServiceInterface().removeListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeRemoveListener(status, tcs);
                    }
                }, new RemoveListenerRequest(stub));
            });
        }

        @Override
        public Task<DataItem> putDataItem(final PutDataRequest request) {
            if (request == null) throw new IllegalArgumentException("request must not be null");
            return scheduleTask((PendingGoogleApiCall<DataItem, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().putData(new BaseWearableCallbacks() {
                        @Override
                        public void onPutDataResponse(PutDataResponse response) {
                            completeStatus(response.statusCode, response.dataItem, tcs);
                        }
                    }, request));
        }

        @Override
        public Task<DataItem> getDataItem(final Uri uri) {
            if (uri == null) throw new IllegalArgumentException("uri must not be null");
            return scheduleTask((PendingGoogleApiCall<DataItem, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().getDataItem(new BaseWearableCallbacks() {
                        @Override
                        public void onGetDataItemResponse(GetDataItemResponse response) {
                            completeStatus(response.statusCode, response.dataItem, tcs);
                        }
                    }, uri));
        }

        @Override
        public Task<DataItemBuffer> getDataItems() {
            return scheduleTask((PendingGoogleApiCall<DataItemBuffer, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().getDataItems(new BaseWearableCallbacks() {
                        @Override
                        public void onDataItemChanged(DataHolder dataHolder) {
                            DataItemBuffer buffer = new DataItemBuffer(dataHolder);
                            if (buffer.getStatus().isSuccess()) {
                                tcs.setResult(buffer);
                            } else {
                                Status st = buffer.getStatus();
                                buffer.release();
                                tcs.setException(new ApiException(st));
                            }
                        }
                    }));
        }

        @Override
        public Task<DataItemBuffer> getDataItems(Uri uri) {
            return getDataItems(uri, FILTER_LITERAL);
        }

        @Override
        public Task<DataItemBuffer> getDataItems(final Uri uri, final int filterType) {
            if (uri == null) throw new IllegalArgumentException("uri must not be null");
            return scheduleTask((PendingGoogleApiCall<DataItemBuffer, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().getDataItemsByUriWithFilter(new BaseWearableCallbacks() {
                        @Override
                        public void onDataItemChanged(DataHolder dataHolder) {
                            DataItemBuffer buffer = new DataItemBuffer(dataHolder);
                            if (buffer.getStatus().isSuccess()) {
                                tcs.setResult(buffer);
                            } else {
                                Status st = buffer.getStatus();
                                buffer.release();
                                tcs.setException(new ApiException(st));
                            }
                        }
                    }, uri, filterType));
        }

        @Override
        public Task<Integer> deleteDataItems(Uri uri) {
            return deleteDataItems(uri, FILTER_LITERAL);
        }

        @Override
        public Task<Integer> deleteDataItems(final Uri uri, final int filterType) {
            if (uri == null) throw new IllegalArgumentException("uri must not be null");
            return scheduleTask((PendingGoogleApiCall<Integer, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().deleteDataItemsWithFilter(new BaseWearableCallbacks() {
                        @Override
                        public void onDeleteDataItemsResponse(DeleteDataItemsResponse response) {
                            completeStatus(response.statusCode, response.count, tcs);
                        }
                    }, uri, filterType));
        }

        @Override
        public Task<GetFdForAssetResponse> getFdForAsset(DataItemAsset asset) {
            if (asset == null || asset.getId() == null) {
                throw new IllegalArgumentException("asset and asset id must not be null");
            }
            return getFdForAsset(Asset.createFromRef(asset.getId()));
        }

        @Override
        public Task<GetFdForAssetResponse> getFdForAsset(final Asset asset) {
            if (asset == null) throw new IllegalArgumentException("asset must not be null");
            return scheduleTask((PendingGoogleApiCall<GetFdForAssetResponse, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().getFdForAsset(new BaseWearableCallbacks() {
                        @Override
                        public void onGetFdForAssetResponse(com.google.android.gms.wearable.internal.GetFdForAssetResponse response) {
                            if (response.statusCode != CommonStatusCodes.SUCCESS) {
                                completeStatus(response.statusCode, null, tcs);
                                return;
                            }
                            final DataApiImpl.GetFdForAssetResultImpl wrapped = new DataApiImpl.GetFdForAssetResultImpl(Status.SUCCESS, response.pfd);
                            tcs.setResult(new GetFdForAssetResponse() {
                                @Override
                                public ParcelFileDescriptor getFdForAsset() {
                                    return wrapped.getFd();
                                }

                                @Override
                                public InputStream getInputStream() {
                                    return wrapped.getInputStream();
                                }

                                @Override
                                public void release() {
                                    wrapped.release();
                                }
                            });
                        }
                    }, asset));
        }
    }

    static final class MessageClientImpl extends MessageClient {
        MessageClientImpl(Context context, Wearable.WearableOptions options, Settings settings) {
            super(context, options, settings);
        }

        MessageClientImpl(Activity activity, Wearable.WearableOptions options, Settings settings) {
            super(activity, options, settings);
        }

        @Override
        public Task<Void> addListener(OnMessageReceivedListener listener) {
            if (listener == null) throw new IllegalArgumentException("listener must not be null");
            return registerMessageListener(listener, new IntentFilter[]{WearableListenerPool.createFilter(ACTION_MESSAGE_RECEIVED)});
        }

        @Override
        public Task<Void> addListener(OnMessageReceivedListener listener, Uri uri, int filterType) {
            if (listener == null || uri == null) throw new IllegalArgumentException("listener and uri must not be null");
            if (filterType != FILTER_LITERAL && filterType != FILTER_PREFIX) {
                throw new IllegalArgumentException("invalid filter type: " + filterType);
            }
            return registerMessageListener(listener, new IntentFilter[]{WearableListenerPool.createFilter(ACTION_MESSAGE_RECEIVED, uri, filterType)});
        }

        private Task<Void> registerMessageListener(final OnMessageReceivedListener listener, final IntentFilter[] filters) {
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateMessageStub(listener, getLooper());
                client.getServiceInterface().addListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeAddListener(status, tcs);
                    }
                }, new AddListenerRequest(stub, filters, null, null));
            });
        }

        @Override
        public Task<Void> addRpcService(RpcService rpcService, String pathPrefix) {
            return addRpcService(rpcService, pathPrefix, "*");
        }

        @Override
        public Task<Void> addRpcService(final RpcService rpcService, String pathPrefix, String nodeId) {
            if (rpcService == null || pathPrefix == null || nodeId == null) {
                throw new IllegalArgumentException("rpcService, pathPrefix, and nodeId must not be null");
            }
            Uri uri = new Uri.Builder().scheme("wear").authority(nodeId).path(pathPrefix).build();
            final IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createFilter(ACTION_REQUEST_RECEIVED, uri, FILTER_PREFIX)};
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateRpcStub(rpcService, getLooper());
                client.getServiceInterface().addListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeAddListener(status, tcs);
                    }
                }, new AddListenerRequest(stub, filters, null, null));
            });
        }

        @Override
        public Task<Boolean> removeListener(final OnMessageReceivedListener listener) {
            if (listener == null) throw new IllegalArgumentException("listener must not be null");
            return unregisterKey(listener);
        }

        @Override
        public Task<Boolean> removeRpcService(final RpcService rpcService) {
            if (rpcService == null) throw new IllegalArgumentException("rpcService must not be null");
            return unregisterKey(rpcService);
        }

        private Task<Boolean> unregisterKey(final Object key) {
            return scheduleTask((PendingGoogleApiCall<Boolean, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.removeStub(key);
                if (stub == null) {
                    tcs.setResult(Boolean.FALSE);
                    return;
                }
                client.getServiceInterface().removeListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeRemoveListener(status, tcs);
                    }
                }, new RemoveListenerRequest(stub));
            });
        }

        @Override
        public Task<Integer> sendMessage(final String nodeId, final String path, final byte[] data) {
            return scheduleTask((PendingGoogleApiCall<Integer, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().sendMessage(new BaseWearableCallbacks() {
                        @Override
                        public void onSendMessageResponse(SendMessageResponse response) {
                            completeStatus(response.statusCode, response.requestId, tcs);
                        }
                    }, nodeId, path, data));
        }

        @Override
        public Task<Integer> sendMessage(final String nodeId, final String path, final byte[] data, final MessageOptions options) {
            return scheduleTask((PendingGoogleApiCall<Integer, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().sendMessageWithOptions(new BaseWearableCallbacks() {
                        @Override
                        public void onSendMessageResponse(SendMessageResponse response) {
                            completeStatus(response.statusCode, response.requestId, tcs);
                        }
                    }, nodeId, path, data, options != null ? options : new MessageOptions(MessageOptions.MESSAGE_PRIORITY_LOW)));
        }

        @Override
        public Task<byte[]> sendRequest(final String nodeId, final String path, final byte[] request) {
            return scheduleTask((PendingGoogleApiCall<byte[], WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().sendRequest(new BaseWearableCallbacks() {
                        @Override
                        public void onSendRequestResponse(SendRequestResponse response) {
                            completeStatus(response.statusCode, response.response, tcs);
                        }
                    }, nodeId, path, request));
        }
    }

    static final class NodeClientImpl extends NodeClient {
        NodeClientImpl(Context context, Wearable.WearableOptions options, Settings settings) {
            super(context, options, settings);
        }

        NodeClientImpl(Activity activity, Wearable.WearableOptions options, Settings settings) {
            super(activity, options, settings);
        }

        @Override
        public Task<Node> getLocalNode() {
            return scheduleTask((PendingGoogleApiCall<Node, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().getLocalNode(new BaseWearableCallbacks() {
                        @Override
                        public void onGetLocalNodeResponse(GetLocalNodeResponse response) {
                            completeStatus(response.statusCode, response.node, tcs);
                        }
                    }));
        }

        @Override
        public Task<List<Node>> getConnectedNodes() {
            return scheduleTask((PendingGoogleApiCall<List<Node>, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().getConnectedNodes(new BaseWearableCallbacks() {
                        @Override
                        public void onGetConnectedNodesResponse(GetConnectedNodesResponse response) {
                            List<Node> list = response.nodes != null ? new ArrayList<Node>(response.nodes) : Collections.<Node>emptyList();
                            completeStatus(response.statusCode, list, tcs);
                        }
                    }));
        }

        @Override
        public Task<String> getCompanionPackageForNode(final String nodeId) {
            return scheduleTask((PendingGoogleApiCall<String, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().getCompanionPackageForNode(new BaseWearableCallbacks() {
                        @Override
                        public void onGetCompanionPackageForNodeResponse(GetCompanionPackageForNodeResponse response) {
                            completeStatus(response.statusCode, response.packageName, tcs);
                        }
                    }, nodeId));
        }

        @Override
        public Task<String> getNodeId(final String packageName) {
            return scheduleTask((PendingGoogleApiCall<String, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().getNodeId(new BaseWearableCallbacks() {
                        @Override
                        public void onGetNodeIdResponse(GetNodeIdResponse response) {
                            completeStatus(response.statusCode, response.nodeId, tcs);
                        }
                    }, packageName));
        }
    }

    static final class CapabilityClientImpl extends CapabilityClient {
        CapabilityClientImpl(Context context, Wearable.WearableOptions options, Settings settings) {
            super(context, options, settings);
        }

        CapabilityClientImpl(Activity activity, Wearable.WearableOptions options, Settings settings) {
            super(activity, options, settings);
        }

        @Override
        public Task<Void> addListener(final OnCapabilityChangedListener listener, final String capability) {
            if (listener == null || capability == null) {
                throw new IllegalArgumentException("listener and capability must not be null");
            }
            final CapabilityApi.CapabilityListener filtered = info -> {
                if (capability.equals(info.getName())) {
                    listener.onCapabilityChanged(info);
                }
            };
            final IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createCapabilityFilter(capability)};
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateCapabilityStub(CapabilityApiImpl.scopedKey(listener, capability), filtered, getLooper());
                client.getServiceInterface().addListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeAddListener(status, tcs);
                    }
                }, new AddListenerRequest(stub, filters, null, capability));
            });
        }

        @Override
        public Task<Void> addListener(final OnCapabilityChangedListener listener, Uri uri, int filterType) {
            if (listener == null || uri == null) throw new IllegalArgumentException("listener and uri must not be null");
            final IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createFilter(ACTION_CAPABILITY_CHANGED, uri, filterType)};
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateCapabilityStub(listener, listener, getLooper());
                client.getServiceInterface().addListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeAddListener(status, tcs);
                    }
                }, new AddListenerRequest(stub, filters, null, null));
            });
        }

        @Override
        public Task<Boolean> removeListener(final OnCapabilityChangedListener listener) {
            if (listener == null) throw new IllegalArgumentException("listener must not be null");
            return removeKey(listener);
        }

        @Override
        public Task<Boolean> removeListener(final OnCapabilityChangedListener listener, final String capability) {
            if (listener == null || capability == null) {
                throw new IllegalArgumentException("listener and capability must not be null");
            }
            return removeKey(CapabilityApiImpl.scopedKey(listener, capability));
        }

        private Task<Boolean> removeKey(final Object key) {
            return scheduleTask((PendingGoogleApiCall<Boolean, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.removeStub(key);
                if (stub == null) {
                    tcs.setResult(Boolean.FALSE);
                    return;
                }
                client.getServiceInterface().removeListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeRemoveListener(status, tcs);
                    }
                }, new RemoveListenerRequest(stub));
            });
        }

        @Override
        public Task<Void> addLocalCapability(final String capability) {
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().addLocalCapability(new BaseWearableCallbacks() {
                        @Override
                        public void onAddLocalCapabilityResponse(AddLocalCapabilityResponse response) {
                            completeStatus(response.statusCode, null, tcs);
                        }
                    }, capability));
        }

        @Override
        public Task<Void> removeLocalCapability(final String capability) {
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().removeLocalCapability(new BaseWearableCallbacks() {
                        @Override
                        public void onRemoveLocalCapabilityResponse(RemoveLocalCapabilityResponse response) {
                            completeStatus(response.statusCode, null, tcs);
                        }
                    }, capability));
        }

        @Override
        public Task<CapabilityInfo> getCapability(final String capability, final int nodeFilter) {
            return scheduleTask((PendingGoogleApiCall<CapabilityInfo, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().getConnectedCapability(new BaseWearableCallbacks() {
                        @Override
                        public void onGetCapabilityResponse(GetCapabilityResponse response) {
                            completeStatus(response.statusCode, response.capabilityInfo, tcs);
                        }
                    }, capability, nodeFilter));
        }

        @Override
        public Task<Map<String, CapabilityInfo>> getAllCapabilities(final int nodeFilter) {
            return scheduleTask((PendingGoogleApiCall<Map<String, CapabilityInfo>, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().getAllCapabilities(new BaseWearableCallbacks() {
                        @Override
                        public void onGetAllCapabilitiesResponse(GetAllCapabilitiesResponse response) {
                            completeStatus(response.statusCode, CapabilityApiImpl.toCapabilityMap(response.capabilities), tcs);
                        }
                    }, nodeFilter));
        }
    }

    static final class ChannelClientImpl extends ChannelClient {
        ChannelClientImpl(Context context, Wearable.WearableOptions options, Settings settings) {
            super(context, options, settings);
        }

        ChannelClientImpl(Activity activity, Wearable.WearableOptions options, Settings settings) {
            super(activity, options, settings);
        }

        @Override
        public Task<Channel> openChannel(final String nodeId, final String path) {
            if (nodeId == null || path == null) throw new IllegalArgumentException("nodeId and path must not be null");
            return scheduleTask((PendingGoogleApiCall<Channel, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().openChannel(new BaseWearableCallbacks() {
                        @Override
                        public void onOpenChannelResponse(OpenChannelResponse response) {
                            Channel ch = response.channel != null ? new ChannelImpl(response.channel) : null;
                            completeStatus(response.statusCode, ch, tcs);
                        }
                    }, nodeId, path));
        }

        @Override
        public Task<Void> close(Channel channel) {
            final String token = extractToken(channel);
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().closeChannel(new BaseWearableCallbacks() {
                        @Override
                        public void onCloseChannelResponse(CloseChannelResponse response) {
                            completeStatus(response.statusCode, null, tcs);
                        }
                    }, token));
        }

        @Override
        public Task<Void> close(Channel channel, final int errorCode) {
            final String token = extractToken(channel);
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) ->
                    client.getServiceInterface().closeChannelWithError(new BaseWearableCallbacks() {
                        @Override
                        public void onCloseChannelResponse(CloseChannelResponse response) {
                            completeStatus(response.statusCode, null, tcs);
                        }
                    }, token, errorCode));
        }

        @Override
        public Task<InputStream> getInputStream(Channel channel) {
            final String token = extractToken(channel);
            return scheduleTask((PendingGoogleApiCall<InputStream, WearableClientImpl>) (client, tcs) -> {
                final ChannelImpl.StreamStateHolder state = new ChannelImpl.StreamStateHolder();
                client.getServiceInterface().getChannelInputStream(new BaseWearableCallbacks() {
                    @Override
                    public void onGetChannelInputStreamResponse(GetChannelInputStreamResponse response) {
                        InputStream stream = response.fileDescriptor != null
                                ? new ChannelImpl.ChannelInputStream(new ParcelFileDescriptor.AutoCloseInputStream(response.fileDescriptor), state)
                                : null;
                        completeStatus(response.statusCode, stream, tcs);
                    }
                }, state, token);
            });
        }

        @Override
        public Task<OutputStream> getOutputStream(Channel channel) {
            final String token = extractToken(channel);
            return scheduleTask((PendingGoogleApiCall<OutputStream, WearableClientImpl>) (client, tcs) -> {
                final ChannelImpl.StreamStateHolder state = new ChannelImpl.StreamStateHolder();
                client.getServiceInterface().getChannelOutputStream(new BaseWearableCallbacks() {
                    @Override
                    public void onGetChannelOutputStreamResponse(GetChannelOutputStreamResponse response) {
                        OutputStream stream = response.fileDescriptor != null
                                ? new ChannelImpl.ChannelOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(response.fileDescriptor), state)
                                : null;
                        completeStatus(response.statusCode, stream, tcs);
                    }
                }, state, token);
            });
        }

        @Override
        public Task<Void> receiveFile(Channel channel, final Uri uri, final boolean append) {
            final String token = extractToken(channel);
            if (uri == null) throw new IllegalArgumentException("uri must not be null");
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) -> {
                final ParcelFileDescriptor pfd;
                try {
                    pfd = ChannelImpl.openFileUri(client.getContext(), uri, append ? "wa" : "w");
                } catch (FileNotFoundException e) {
                    completeStatus(CommonStatusCodes.ERROR, null, tcs);
                    return;
                }
                if (pfd == null) {
                    completeStatus(CommonStatusCodes.ERROR, null, tcs);
                    return;
                }
                try {
                    client.getServiceInterface().writeChannelInputToFd(new BaseWearableCallbacks() {
                        @Override
                        public void onChannelReceiveFileResponse(ChannelReceiveFileResponse response) {
                            completeStatus(response.statusCode, null, tcs);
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
        public Task<Void> sendFile(Channel channel, Uri uri) {
            return sendFile(channel, uri, 0L, -1L);
        }

        @Override
        public Task<Void> sendFile(Channel channel, final Uri uri, final long startOffset, final long length) {
            final String token = extractToken(channel);
            if (uri == null) throw new IllegalArgumentException("uri must not be null");
            if (startOffset < 0L) throw new IllegalArgumentException("startOffset is negative: " + startOffset);
            if (length < 0L && length != -1L) throw new IllegalArgumentException("invalid length: " + length);
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) -> {
                final ParcelFileDescriptor pfd;
                try {
                    pfd = ChannelImpl.openFileUri(client.getContext(), uri, "r");
                } catch (FileNotFoundException e) {
                    completeStatus(CommonStatusCodes.ERROR, null, tcs);
                    return;
                }
                if (pfd == null) {
                    completeStatus(CommonStatusCodes.ERROR, null, tcs);
                    return;
                }
                try {
                    client.getServiceInterface().readChannelOutputFromFd(new BaseWearableCallbacks() {
                        @Override
                        public void onChannelSendFileResponse(ChannelSendFileResponse response) {
                            completeStatus(response.statusCode, null, tcs);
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

        @Override
        public Task<Void> registerChannelCallback(final ChannelCallback callback) {
            if (callback == null) throw new IllegalArgumentException("callback must not be null");
            final IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createFilter(ACTION_CHANNEL_EVENT)};
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateChannelCallbackStub(callback, callback, getLooper());
                client.getServiceInterface().addListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeAddListener(status, tcs);
                    }
                }, new AddListenerRequest(stub, filters, null, null));
            });
        }

        @Override
        public Task<Void> registerChannelCallback(Channel channel, final ChannelCallback callback) {
            final String token = extractToken(channel);
            if (callback == null) throw new IllegalArgumentException("callback must not be null");
            final IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createFilter(ACTION_CHANNEL_EVENT)};
            return scheduleTask((PendingGoogleApiCall<Void, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateChannelCallbackStub(ChannelImpl.scopedKey(callback, token), callback, getLooper());
                client.getServiceInterface().addListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeAddListener(status, tcs);
                    }
                }, new AddListenerRequest(stub, filters, token, null));
            });
        }

        @Override
        public Task<Boolean> unregisterChannelCallback(final ChannelCallback callback) {
            if (callback == null) throw new IllegalArgumentException("callback must not be null");
            return unregisterKey(callback);
        }

        @Override
        public Task<Boolean> unregisterChannelCallback(Channel channel, final ChannelCallback callback) {
            final String token = extractToken(channel);
            if (callback == null) throw new IllegalArgumentException("callback must not be null");
            return unregisterKey(ChannelImpl.scopedKey(callback, token));
        }

        private Task<Boolean> unregisterKey(final Object key) {
            return scheduleTask((PendingGoogleApiCall<Boolean, WearableClientImpl>) (client, tcs) -> {
                IWearableListener stub = WearableListenerPool.INSTANCE.removeStub(key);
                if (stub == null) {
                    tcs.setResult(Boolean.FALSE);
                    return;
                }
                client.getServiceInterface().removeListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        completeRemoveListener(status, tcs);
                    }
                }, new RemoveListenerRequest(stub));
            });
        }
    }
}
