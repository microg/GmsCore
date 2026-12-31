/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.text.TextUtils;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.internal.DataItemAssetParcelable;
import com.google.android.gms.wearable.internal.DataItemParcelable;

import org.microg.wearable.proto.AssetEntry;
import org.microg.wearable.proto.SetDataItem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import okio.ByteString;

public class DataItemRecord {
    private static final String[] EVENT_DATA_HOLDER_FIELDS = new String[]{"event_type", "path", "data", "tags", "asset_key", "asset_id"};

    public DataItemInternal dataItem;
    public String source;
    public long seqId;
    public long v1SeqId;
    public long lastModified;
    public boolean deleted;
    public boolean assetsAreReady;
    public String packageName;
    public String signatureDigest;

    public ContentValues toContentValues() {
        ContentValues contentValues = new ContentValues();
        contentValues.put("sourceNode", source);
        contentValues.put("seqId", seqId);
        contentValues.put("v1SourceNode", source);
        contentValues.put("v1SeqId", v1SeqId);
        contentValues.put("timestampMs", lastModified > 0 ? lastModified : System.currentTimeMillis());
        if (deleted) {
            contentValues.put("deleted", 1);
            contentValues.putNull("data");
        } else {
            contentValues.put("deleted", 0);
            contentValues.put("data", dataItem.data);
        }
        contentValues.put("assetsPresent", assetsAreReady ? 1 : 0);
        return contentValues;
    }

    public DataHolder toEventDataHolder() {
        DataHolder.Builder builder = DataHolder.builder(EVENT_DATA_HOLDER_FIELDS);
        HashMap<String, Object> data = new HashMap<String, Object>();
        data.put("path", dataItem.uri.toString());
        if (deleted) {
            data.put("event_type", 2);
            builder.withRow(data);
        } else {
            data.put("event_type", 1);
            data.put("data", dataItem.data);
            data.put("tags", "");
            boolean added = false;
            for (Map.Entry<String, Asset> entry : dataItem.getAssets().entrySet()) {
                added = true;
                data.put("asset_id", entry.getValue().getDigest());
                data.put("asset_key", entry.getKey());
                builder.withRow(data);
                data = new HashMap<String, Object>();
                data.put("event_type", 1);
                data.put("path", dataItem.uri.toString());
                data.put("data", dataItem.data);
                data.put("tags", "");
            }
            if (!added) {
                builder.withRow(data);
            }
        }
        return builder.build(0);
    }

    public DataItemParcelable toParcelable() {
        Map<String, DataItemAssetParcelable> assets = new HashMap<String, DataItemAssetParcelable>();
        for (Map.Entry<String, Asset> entry : dataItem.getAssets().entrySet()) {
            assets.put(entry.getKey(), new DataItemAssetParcelable(entry.getValue().getDigest(), entry.getKey()));
        }
        DataItemParcelable parcelable = new DataItemParcelable(dataItem.uri, assets);
        parcelable.data = dataItem.data;
        return parcelable;
    }

    public SetDataItem toSetDataItem() {
        SetDataItem.Builder builder = new SetDataItem.Builder()
                .packageName(packageName)
                .signatureDigest(signatureDigest)
                .uri(dataItem.uri.toString())
                .seqId(seqId)
                .deleted(deleted)
                .lastModified(lastModified);
        if (source != null) builder.source(source);
        if (dataItem.data != null) builder.data(ByteString.of(dataItem.data));
        List<AssetEntry> protoAssets = new ArrayList<AssetEntry>();
        Map<String, Asset> assets = dataItem.getAssets();
        for (Map.Entry<String, Asset> entry : assets.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && entry.getValue().getDigest() != null) {
                protoAssets.add(new AssetEntry.Builder()
                        .key(entry.getKey())
                        .unknown3(4)
                        .value(new org.microg.wearable.proto.Asset.Builder()
                                .digest(entry.getValue().getDigest())
                                .build())
                        .build());
            }
        }
        builder.assets(protoAssets);
        return builder.build();
    }

    public static DataItemRecord fromCursor(Cursor cursor) {
        DataItemRecord record = new DataItemRecord();
        long rowDataItemId = cursor.getLong(0);
        record.packageName = cursor.getString(1);
        record.signatureDigest = cursor.getString(2);
        record.dataItem = new DataItemInternal(cursor.getString(3), cursor.getString(4));
        record.seqId = cursor.getLong(5);
        record.deleted = cursor.getLong(6) > 0;
        record.source = cursor.getString(7);
        record.dataItem.data = cursor.getBlob(8);
        record.lastModified = cursor.getLong(9);
        record.assetsAreReady = cursor.getLong(10) > 0;
        if (cursor.getString(11) != null && cursor.getString(12) != null) {
            record.dataItem.addAsset(cursor.getString(11), Asset.createFromRef(cursor.getString(12)));
            while (cursor.moveToNext()) {
                if (cursor.getLong(0) == rowDataItemId) {
                    if (cursor.getString(11) != null && cursor.getString(12) != null) {
                        record.dataItem.addAsset(cursor.getString(11), Asset.createFromRef(cursor.getString(12)));
                    }
                } else {
                    cursor.moveToPrevious();
                    break;
                }
            }
        }
        return record;
    }

    public static DataItemRecord fromSetDataItem(SetDataItem setDataItem) {
        DataItemRecord record = new DataItemRecord();
        Uri parsedUri = setDataItem.uri != null ? Uri.parse(setDataItem.uri) : Uri.parse("wear://local/");
        String host = !TextUtils.isEmpty(parsedUri.getHost()) ? parsedUri.getHost() : (setDataItem.source != null ? setDataItem.source : "local");
        String path = !TextUtils.isEmpty(parsedUri.getPath()) ? parsedUri.getPath() : "/";
        record.dataItem = new DataItemInternal(host, path);
        if (setDataItem.data != null) record.dataItem.data = setDataItem.data.toByteArray();
        if (setDataItem.assets != null) {
            for (AssetEntry asset : setDataItem.assets) {
                if (asset != null && asset.key != null && asset.value != null && asset.value.digest != null) {
                    record.dataItem.addAsset(asset.key, Asset.createFromRef(asset.value.digest));
                }
            }
        }
        record.source = setDataItem.source != null ? setDataItem.source : host;
        record.seqId = setDataItem.seqId != null ? setDataItem.seqId : 0L;
        record.v1SeqId = record.seqId;
        record.lastModified = setDataItem.lastModified != null ? setDataItem.lastModified : System.currentTimeMillis();
        record.deleted = Boolean.TRUE.equals(setDataItem.deleted);
        record.assetsAreReady = record.deleted || record.dataItem.getAssets().isEmpty();
        record.packageName = setDataItem.packageName;
        record.signatureDigest = setDataItem.signatureDigest;
        return record;
    }

    @Override
    public String toString() {
        return "DataItemRecord{" +
                "dataItem=" + dataItem +
                ", source='" + source + '\'' +
                ", seqId=" + seqId +
                ", v1SeqId=" + v1SeqId +
                ", lastModified=" + lastModified +
                ", deleted=" + deleted +
                ", assetsAreReady=" + assetsAreReady +
                ", packageName='" + packageName + '\'' +
                ", signatureDigest='" + signatureDigest + '\'' +
                '}';
    }
}
