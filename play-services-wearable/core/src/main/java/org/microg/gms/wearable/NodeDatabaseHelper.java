/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;
import android.util.Log;

import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.DataApi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class NodeDatabaseHelper extends SQLiteOpenHelper {
    private static final String TAG = "GmsWearNodeDB";

    private static final String DB_NAME = "node.db";
    private static final String[] GDIBHAP_FIELDS = new String[]{
            "dataitems_id", "packageName", "signatureDigest", "host", "path",
            "seqId", "deleted", "sourceNode", "data", "timestampMs",
            "assetsPresent", "assetname", "assets_digest", "v1SourceNode", "v1SeqId"
    };
    private static final int VERSION = 9;

    private final ClockworkNodePreferences clockworkNodePreferences;

    public NodeDatabaseHelper(Context context) {
        this(context, DB_NAME);
    }

    public NodeDatabaseHelper(Context context, String dbName) {
        super(context, dbName, null, VERSION);
        this.clockworkNodePreferences = new ClockworkNodePreferences(context);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE appkeys(_id INTEGER PRIMARY KEY AUTOINCREMENT,packageName TEXT NOT NULL,signatureDigest TEXT NOT NULL);");
        db.execSQL("CREATE TABLE dataitems(_id INTEGER PRIMARY KEY AUTOINCREMENT, appkeys_id INTEGER NOT NULL REFERENCES appkeys(_id), host TEXT NOT NULL, path TEXT NOT NULL, seqId INTEGER NOT NULL, deleted INTEGER NOT NULL, sourceNode TEXT NOT NULL, data BLOB, timestampMs INTEGER NOT NULL, assetsPresent INTEGER NOT NULL, v1SourceNode TEXT NOT NULL, v1SeqId INTEGER NOT NULL);");
        db.execSQL("CREATE TABLE assets(digest TEXT PRIMARY KEY, dataPresent INTEGER NOT NULL DEFAULT 0, timestampMs INTEGER NOT NULL);");
        db.execSQL("CREATE TABLE assetrefs(assetname TEXT NOT NULL, dataitems_id INTEGER NOT NULL REFERENCES dataitems(_id), assets_digest TEXT NOT NULL REFERENCES assets(digest));");
        db.execSQL("CREATE TABLE assetsacls(appkeys_id INTEGER NOT NULL REFERENCES appkeys(_id), assets_digest TEXT NOT NULL);");
        db.execSQL("CREATE TABLE nodeinfo(node TEXT NOT NULL PRIMARY KEY, seqId INTEGER, lastActivityMs INTEGER);");
        db.execSQL("CREATE VIEW appKeyDataItems AS SELECT appkeys._id AS appkeys_id, appkeys.packageName AS packageName, appkeys.signatureDigest AS signatureDigest, dataitems._id AS dataitems_id, dataitems.host AS host, dataitems.path AS path, dataitems.seqId AS seqId, dataitems.deleted AS deleted, dataitems.sourceNode AS sourceNode, dataitems.data AS data, dataitems.timestampMs AS timestampMs, dataitems.assetsPresent AS assetsPresent, dataitems.v1SourceNode AS v1SourceNode, dataitems.v1SeqId AS v1SeqId FROM appkeys, dataitems WHERE appkeys._id=dataitems.appkeys_id");
        db.execSQL("CREATE VIEW appKeyAcls AS SELECT appkeys._id AS appkeys_id, appkeys.packageName AS packageName, appkeys.signatureDigest AS signatureDigest, assetsacls.assets_digest AS assets_digest FROM appkeys, assetsacls WHERE _id=appkeys_id");
        db.execSQL("CREATE VIEW dataItemsAndAssets AS SELECT appKeyDataItems.packageName AS packageName, appKeyDataItems.signatureDigest AS signatureDigest, appKeyDataItems.dataitems_id AS dataitems_id, appKeyDataItems.host AS host, appKeyDataItems.path AS path, appKeyDataItems.seqId AS seqId, appKeyDataItems.deleted AS deleted, appKeyDataItems.sourceNode AS sourceNode, appKeyDataItems.data AS data, appKeyDataItems.timestampMs AS timestampMs, appKeyDataItems.assetsPresent AS assetsPresent, assetrefs.assetname AS assetname, assetrefs.assets_digest AS assets_digest, appKeyDataItems.v1SourceNode AS v1SourceNode, appKeyDataItems.v1SeqId AS v1SeqId FROM appKeyDataItems LEFT OUTER JOIN assetrefs ON appKeyDataItems.dataitems_id=assetrefs.dataitems_id");
        db.execSQL("CREATE VIEW assetsReadyStatus AS SELECT dataitems_id AS dataitems_id, COUNT(*) = SUM(COALESCE(dataPresent, 0)) AS nowReady, assetsPresent AS markedReady FROM assetrefs, dataitems LEFT OUTER JOIN assets ON assetrefs.assets_digest = assets.digest WHERE assetrefs.dataitems_id=dataitems._id GROUP BY dataitems_id;");
        db.execSQL("CREATE UNIQUE INDEX appkeys_NAME_AND_SIG ON appkeys(packageName,signatureDigest);");
        db.execSQL("CREATE UNIQUE INDEX assetrefs_ASSET_REFS ON assetrefs(assets_digest,dataitems_id,assetname);");
        db.execSQL("CREATE UNIQUE INDEX assets_DIGEST ON assets(digest);");
        db.execSQL("CREATE UNIQUE INDEX assetsacls_APPKEY_AND_DIGEST ON assetsacls(appkeys_id,assets_digest);");
        db.execSQL("CREATE UNIQUE INDEX dataitems_APPKEY_HOST_AND_PATH ON dataitems(appkeys_id,host,path);");
        db.execSQL("CREATE UNIQUE INDEX dataitems_SOURCENODE_AND_SEQID ON dataitems(sourceNode,seqId);");
        db.execSQL("CREATE UNIQUE INDEX dataitems_SOURCENODE_DELETED_AND_SEQID ON dataitems(sourceNode,deleted,seqId);");
    }

    public static String escapeSqlLike(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public synchronized Cursor getDataItemsForDataHolder(String packageName, String signatureDigest) {
        return getDataItemsForDataHolderByHostAndPath(packageName, signatureDigest, null, null, DataApi.FILTER_LITERAL);
    }

    public synchronized Cursor getDataItemsForDataHolderByHostAndPath(String packageName, String signatureDigest, String host, String path) {
        return getDataItemsForDataHolderByHostAndPath(packageName, signatureDigest, host, path, DataApi.FILTER_LITERAL);
    }

    public synchronized Cursor getDataItemsForDataHolderByHostAndPath(String packageName, String signatureDigest, String host, String path, int filterType) {
        List<String> args = new ArrayList<String>();
        StringBuilder where = new StringBuilder("packageName = ? AND signatureDigest = ?");
        args.add(packageName);
        args.add(signatureDigest);

        if (!TextUtils.isEmpty(host) && !"*".equals(host)) {
            if (host.contains("*")) {
                where.append(" AND host LIKE ? ESCAPE '\\'");
                args.add(escapeSqlLike(host).replace("*", "%"));
            } else {
                where.append(" AND host = ?");
                args.add(host);
            }
        }
        if (path != null) {
            if (filterType == DataApi.FILTER_PREFIX) {
                where.append(" AND path LIKE ? ESCAPE '\\'");
                args.add(escapeSqlLike(path) + "%");
            } else if (path.contains("*")) {
                where.append(" AND path LIKE ? ESCAPE '\\'");
                args.add(escapeSqlLike(path).replace("*", "%"));
            } else {
                where.append(" AND path = ?");
                args.add(path);
            }
        }
        where.append(" AND deleted = 0 AND assetsPresent != 0");
        return getReadableDatabase().rawQuery(
                "SELECT host AS host, ('wear://' || host || path) AS path, data AS data, '' AS tags, assetname AS asset_key, assets_digest AS asset_id " +
                        "FROM dataItemsAndAssets WHERE " + where + " ORDER BY host, path, dataitems_id",
                args.toArray(new String[0]));
    }

    public synchronized Cursor getDataItemsByHostAndPath(String packageName, String signatureDigest, String host, String path) {
        return getDataItemsByHostAndPath(getReadableDatabase(), packageName, signatureDigest, host, path, DataApi.FILTER_LITERAL);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion != VERSION) {
            db.execSQL("DROP VIEW IF EXISTS assetsReadyStatus;");
            db.execSQL("DROP VIEW IF EXISTS dataItemsAndAssets;");
            db.execSQL("DROP VIEW IF EXISTS appKeyAcls;");
            db.execSQL("DROP VIEW IF EXISTS appKeyDataItems;");
            db.execSQL("DROP TABLE IF EXISTS nodeinfo;");
            db.execSQL("DROP TABLE IF EXISTS assetsacls;");
            db.execSQL("DROP TABLE IF EXISTS assetrefs;");
            db.execSQL("DROP TABLE IF EXISTS assets;");
            db.execSQL("DROP TABLE IF EXISTS dataitems;");
            db.execSQL("DROP TABLE IF EXISTS appkeys;");
            onCreate(db);
        }
    }

    private static synchronized long getAppKey(SQLiteDatabase db, String packageName, String signatureDigest) {
        Cursor cursor = db.rawQuery("SELECT _id FROM appkeys WHERE packageName=? AND signatureDigest=?", new String[]{packageName, signatureDigest});
        if (cursor != null) {
            try {
                if (cursor.moveToNext()) {
                    return cursor.getLong(0);
                }
            } finally {
                cursor.close();
            }
        }
        ContentValues appKey = new ContentValues();
        appKey.put("packageName", packageName);
        appKey.put("signatureDigest", signatureDigest);
        return db.insert("appkeys", null, appKey);
    }

    public synchronized void putRecord(DataItemRecord record) {
        if (record == null || record.packageName == null || record.signatureDigest == null || record.dataItem == null) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        Cursor cursor = getDataItemsByHostAndPath(db, record.packageName, record.signatureDigest, record.dataItem.host, record.dataItem.path, DataApi.FILTER_LITERAL);
        try {
            String key;
            if (cursor != null && cursor.moveToNext()) {
                key = cursor.getString(0);
                updateRecord(db, key, record);
            } else {
                key = insertRecord(db, record);
            }
            ContentValues update = new ContentValues();
            update.put("assetsPresent", record.assetsAreReady ? 1 : 0);
            db.update("dataitems", update, "_id=?", new String[]{key});
            db.setTransactionSuccessful();
        } finally {
            if (cursor != null) cursor.close();
            db.endTransaction();
        }
    }

    private static void updateRecord(SQLiteDatabase db, String key, DataItemRecord record) {
        ContentValues cv = record.toContentValues();
        db.update("dataitems", cv, "_id=?", new String[]{key});
        db.delete("assetrefs", "dataitems_id=?", new String[]{key});
        finishRecord(db, key, record);
    }

    private static String insertRecord(SQLiteDatabase db, DataItemRecord record) {
        ContentValues contentValues = record.toContentValues();
        contentValues.put("appkeys_id", getAppKey(db, record.packageName, record.signatureDigest));
        contentValues.put("host", record.dataItem.host);
        contentValues.put("path", record.dataItem.path);
        String key = Long.toString(db.insertWithOnConflict("dataitems", "host", contentValues, SQLiteDatabase.CONFLICT_REPLACE));
        db.delete("assetrefs", "dataitems_id=?", new String[]{key});
        return finishRecord(db, key, record);
    }

    private static String finishRecord(SQLiteDatabase db, String key, DataItemRecord record) {
        if (!record.deleted) {
            Map<String, Asset> assets = record.dataItem.getAssets();
            if (assets.isEmpty()) {
                record.assetsAreReady = true;
            } else {
                long appKeyId = getAppKey(db, record.packageName, record.signatureDigest);
                for (Map.Entry<String, Asset> asset : assets.entrySet()) {
                    if (asset.getValue() == null || asset.getValue().getDigest() == null) continue;
                    ContentValues assetValues = new ContentValues();
                    assetValues.put("assets_digest", asset.getValue().getDigest());
                    assetValues.put("dataitems_id", key);
                    assetValues.put("assetname", asset.getKey());
                    db.insertWithOnConflict("assetrefs", "assetname", assetValues, SQLiteDatabase.CONFLICT_IGNORE);

                    ContentValues acl = new ContentValues();
                    acl.put("appkeys_id", appKeyId);
                    acl.put("assets_digest", asset.getValue().getDigest());
                    db.insertWithOnConflict("assetsacls", null, acl, SQLiteDatabase.CONFLICT_IGNORE);
                }
                Cursor status = db.query("assetsReadyStatus", new String[]{"nowReady"}, "dataitems_id=?", new String[]{key}, null, null, null);
                if (status != null) {
                    try {
                        record.assetsAreReady = status.moveToNext() && status.getLong(0) != 0;
                    } finally {
                        status.close();
                    }
                }
            }
        } else {
            record.assetsAreReady = true;
        }
        return key;
    }

    private static Cursor getDataItemsByHostAndPath(SQLiteDatabase db, String packageName, String signatureDigest, String host, String path, int filterType) {
        return getDataItemsByHostAndPathInternal(db, packageName, signatureDigest, host, path, filterType, false);
    }

    private static Cursor getDataItemsByHostAndPathInternal(SQLiteDatabase db, String packageName, String signatureDigest, String host, String path, int filterType, boolean includeDeleted) {
        List<String> args = new ArrayList<String>();
        StringBuilder where = new StringBuilder("packageName = ? AND signatureDigest = ?");
        args.add(packageName);
        args.add(signatureDigest);
        if (!TextUtils.isEmpty(host) && !"*".equals(host)) {
            where.append(" AND host = ?");
            args.add(host);
        }
        if (path != null) {
            if (filterType == DataApi.FILTER_PREFIX) {
                where.append(" AND path LIKE ? ESCAPE '\\'");
                args.add(escapeSqlLike(path) + "%");
            } else {
                where.append(" AND path = ?");
                args.add(path);
            }
        }
        if (!includeDeleted) {
            where.append(" AND deleted = 0");
        }
        return db.query("dataItemsAndAssets", GDIBHAP_FIELDS, where.toString(), args.toArray(new String[0]), null, null, "packageName, signatureDigest, host, path, dataitems_id");
    }

    public Cursor getModifiedDataItems(final String nodeId, final long seqId, final boolean excludeDeleted) {
        String selection = "sourceNode = ? AND seqId > ?" + (excludeDeleted ? " AND deleted = 0" : "");
        return getReadableDatabase().query("dataItemsAndAssets", GDIBHAP_FIELDS, selection, new String[]{nodeId, Long.toString(seqId)}, null, null, "seqId, dataitems_id", null);
    }

    public synchronized List<DataItemRecord> deleteDataItems(String packageName, String signatureDigest, String host, String path) {
        return deleteDataItems(packageName, signatureDigest, host, path, DataApi.FILTER_LITERAL);
    }

    public synchronized List<DataItemRecord> deleteDataItems(String packageName, String signatureDigest, String host, String path, int filterType) {
        List<DataItemRecord> updated = new ArrayList<DataItemRecord>();
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        Cursor cursor = getDataItemsByHostAndPath(db, packageName, signatureDigest, host, path, filterType);
        try {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String rowId = cursor.getString(0);
                    DataItemRecord record = DataItemRecord.fromCursor(cursor);
                    record.deleted = true;
                    record.assetsAreReady = true;
                    record.dataItem.data = null;
                    record.lastModified = System.currentTimeMillis();
                    record.seqId = clockworkNodePreferences.getNextSeqId();
                    record.v1SeqId = record.seqId;
                    updateRecord(db, rowId, record);
                    updated.add(record);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            if (cursor != null) cursor.close();
            db.endTransaction();
        }
        return updated;
    }

    /**
     * Queries active capability DataItems stored under /capabilities/<packageName>/<signatureDigest>/<encodedCapability>.
     * Returns Map<capabilityName, Set<hostNodeId>> regardless of assetsPresent (capability items carry no assets).
     */
    public synchronized Map<String, Set<String>> getCapabilityNodeMap(String packageName, String signatureDigest) {
        Map<String, Set<String>> result = new LinkedHashMap<String, Set<String>>();
        if (TextUtils.isEmpty(packageName) || TextUtils.isEmpty(signatureDigest)) return result;
        String prefix = "/capabilities/" + packageName + "/" + signatureDigest + "/";
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT DISTINCT host, path FROM appKeyDataItems WHERE packageName = ? AND signatureDigest = ? AND deleted = 0 AND path LIKE ? ESCAPE '\\'",
                new String[]{packageName, signatureDigest, escapeSqlLike(prefix) + "%"});
        if (cursor != null) {
            try {
                while (cursor.moveToNext()) {
                    String host = cursor.getString(0);
                    String fullPath = cursor.getString(1);
                    if (host == null || fullPath == null || !fullPath.startsWith(prefix)) continue;
                    String encodedCap = fullPath.substring(prefix.length());
                    if (encodedCap.isEmpty()) continue;
                    String decodedCap = android.net.Uri.decode(encodedCap);
                    Set<String> nodes = result.get(decodedCap);
                    if (nodes == null) {
                        nodes = new LinkedHashSet<String>();
                        result.put(decodedCap, nodes);
                    }
                    nodes.add(host);
                }
            } finally {
                cursor.close();
            }
        }
        return result;
    }

    public long getCurrentSeqId(String sourceNode) {
        if (TextUtils.isEmpty(sourceNode)) return 1;
        Cursor cursor = getReadableDatabase().query("dataItemsAndAssets", new String[]{"seqId"}, "sourceNode=?", new String[]{sourceNode}, null, null, "seqId DESC", "1");
        long res = 1;
        if (cursor != null) {
            try {
                if (cursor.moveToFirst()) {
                    res = cursor.getLong(0);
                }
            } finally {
                cursor.close();
            }
        }
        return res;
    }

    public synchronized void putAsset(Asset asset, boolean dataPresent) {
        if (asset == null || asset.getDigest() == null) return;
        ContentValues cv = new ContentValues();
        cv.put("digest", asset.getDigest());
        cv.put("dataPresent", dataPresent ? 1 : 0);
        cv.put("timestampMs", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("assets", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized void allowAssetAccess(String digest, String packageName, String signatureDigest) {
        if (digest == null || packageName == null || signatureDigest == null) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("assets_digest", digest);
        cv.put("appkeys_id", getAppKey(db, packageName, signatureDigest));
        db.insertWithOnConflict("assetsacls", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized boolean hasAssetAccess(String digest, String packageName, String signatureDigest) {
        if (digest == null || packageName == null || signatureDigest == null) return false;
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT 1 FROM appKeyAcls WHERE assets_digest = ? AND packageName = ? AND signatureDigest = ? LIMIT 1",
                new String[]{digest, packageName, signatureDigest});
        if (cursor == null) return false;
        try {
            return cursor.moveToNext();
        } finally {
            cursor.close();
        }
    }

    public Cursor listMissingAssets() {
        return getReadableDatabase().query("dataItemsAndAssets", GDIBHAP_FIELDS, "assetsPresent = 0 AND assets_digest NOT NULL", null, null, null, "packageName, signatureDigest, host, path");
    }

    public boolean hasAsset(Asset asset) {
        if (asset == null || asset.getDigest() == null) return false;
        Cursor cursor = getReadableDatabase().query("assets", new String[]{"dataPresent"}, "digest=?", new String[]{asset.getDigest()}, null, null, null);
        if (cursor == null) return false;
        try {
            return cursor.moveToNext() && cursor.getInt(0) == 1;
        } finally {
            cursor.close();
        }
    }

    public synchronized void markAssetAsPresent(String digest) {
        if (digest == null) return;
        ContentValues cv = new ContentValues();
        cv.put("dataPresent", 1);
        SQLiteDatabase db = getWritableDatabase();
        db.update("assets", cv, "digest=?", new String[]{digest});
        Cursor status = db.query("assetsReadyStatus", null, "nowReady != markedReady", null, null, null, null);
        if (status != null) {
            try {
                while (status.moveToNext()) {
                    cv = new ContentValues();
                    cv.put("assetsPresent", status.getInt(status.getColumnIndexOrThrow("nowReady")));
                    db.update("dataitems", cv, "_id=?", new String[]{Integer.toString(status.getInt(status.getColumnIndexOrThrow("dataitems_id")))});
                }
            } finally {
                status.close();
            }
        }
    }

    public synchronized Map<String, Long> getPackageStorageBytes() {
        Map<String, Long> totals = new LinkedHashMap<String, Long>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT packageName, COALESCE(SUM(LENGTH(data)), 0) FROM appKeyDataItems WHERE deleted = 0 GROUP BY packageName",
                null);
        if (cursor != null) {
            try {
                while (cursor.moveToNext()) {
                    totals.put(cursor.getString(0), cursor.getLong(1));
                }
            } finally {
                cursor.close();
            }
        }
        return totals;
    }

    public synchronized void clearAllData() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("assetrefs", null, null);
            db.delete("assetsacls", null, null);
            db.delete("assets", null, null);
            db.delete("dataitems", null, null);
            db.delete("nodeinfo", null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
