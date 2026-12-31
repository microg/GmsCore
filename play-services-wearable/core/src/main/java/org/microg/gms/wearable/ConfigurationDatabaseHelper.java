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

import com.google.android.gms.wearable.ConnectionConfiguration;

import java.util.ArrayList;
import java.util.List;

public class ConfigurationDatabaseHelper extends SQLiteOpenHelper {

    public static final String NULL_STRING = "NULL_STRING";
    public static final String TABLE_NAME = "connectionConfigurations";
    public static final String BY_NAME = "name=?";
    private static final int VERSION = 3;

    public ConfigurationDatabaseHelper(Context context) {
        this(context, "connectionconfig.db");
    }

    public ConfigurationDatabaseHelper(Context context, String dbName) {
        super(context, dbName, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE connectionConfigurations (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "androidId TEXT," +
                "name TEXT NOT NULL," +
                "pairedBtAddress TEXT NOT NULL," +
                "connectionType INTEGER NOT NULL," +
                "role INTEGER NOT NULL," +
                "connectionEnabled INTEGER NOT NULL," +
                "nodeId TEXT," +
                "peerNodeId TEXT," +
                "packageName TEXT," +
                "dataItemSyncEnabled INTEGER NOT NULL DEFAULT 1," +
                "UNIQUE(name) ON CONFLICT REPLACE);");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 3) {
            try {
                db.execSQL("ALTER TABLE connectionConfigurations ADD COLUMN peerNodeId TEXT;");
            } catch (Exception ignored) {
            }
            try {
                db.execSQL("ALTER TABLE connectionConfigurations ADD COLUMN packageName TEXT;");
            } catch (Exception ignored) {
            }
            try {
                db.execSQL("ALTER TABLE connectionConfigurations ADD COLUMN dataItemSyncEnabled INTEGER NOT NULL DEFAULT 1;");
            } catch (Exception ignored) {
            }
        }
    }

    private static String nullableColumn(Cursor cursor, String columnName) {
        int idx = cursor.getColumnIndex(columnName);
        if (idx < 0 || cursor.isNull(idx)) return null;
        String v = cursor.getString(idx);
        return NULL_STRING.equals(v) ? null : v;
    }

    private static ConnectionConfiguration configFromCursor(final Cursor cursor) {
        String name = nullableColumn(cursor, "name");
        String pairedBtAddress = nullableColumn(cursor, "pairedBtAddress");
        int connectionType = cursor.getInt(cursor.getColumnIndexOrThrow("connectionType"));
        int role = cursor.getInt(cursor.getColumnIndexOrThrow("role"));
        boolean enabled = cursor.getInt(cursor.getColumnIndexOrThrow("connectionEnabled")) > 0;
        String nodeId = nullableColumn(cursor, "nodeId");
        String peerNodeId = nullableColumn(cursor, "peerNodeId");
        String packageName = nullableColumn(cursor, "packageName");
        int syncIdx = cursor.getColumnIndex("dataItemSyncEnabled");
        boolean dataItemSyncEnabled = syncIdx < 0 || cursor.getInt(syncIdx) > 0;

        ConnectionConfiguration cfg = new ConnectionConfiguration(name, pairedBtAddress, connectionType, role, enabled, false, peerNodeId, true, nodeId, packageName);
        cfg.dataItemSyncEnabled = dataItemSyncEnabled;
        return cfg;
    }

    public synchronized ConnectionConfiguration getConfiguration(String name) {
        if (name == null) return null;
        Cursor cursor = getReadableDatabase().query(TABLE_NAME, null, BY_NAME, new String[]{name}, null, null, null);
        ConnectionConfiguration config = null;
        if (cursor != null) {
            try {
                if (cursor.moveToNext()) {
                    config = configFromCursor(cursor);
                }
            } finally {
                cursor.close();
            }
        }
        return config;
    }

    public synchronized void putConfiguration(ConnectionConfiguration config) {
        putConfiguration(config, null);
    }

    public synchronized void putConfiguration(ConnectionConfiguration config, String oldNodeId) {
        if (config == null) return;
        ContentValues contentValues = new ContentValues();
        String effectiveName;
        if (!TextUtils.isEmpty(config.name)) {
            effectiveName = config.name;
        } else if (config.role == ConnectionConfiguration.ROLE_SERVER) {
            effectiveName = "server";
        } else if (!TextUtils.isEmpty(config.address)) {
            effectiveName = config.address;
        } else {
            effectiveName = NULL_STRING;
        }
        contentValues.put("name", effectiveName);
        contentValues.put("pairedBtAddress", config.address != null ? config.address : NULL_STRING);
        contentValues.put("connectionType", config.type);
        contentValues.put("role", config.role);
        contentValues.put("connectionEnabled", config.enabled ? 1 : 0);
        contentValues.put("nodeId", config.nodeId);
        contentValues.put("peerNodeId", config.peerNodeId);
        contentValues.put("packageName", config.packageName);
        contentValues.put("dataItemSyncEnabled", config.dataItemSyncEnabled ? 1 : 0);
        if (oldNodeId == null) {
            getWritableDatabase().insertWithOnConflict(TABLE_NAME, null, contentValues, SQLiteDatabase.CONFLICT_REPLACE);
        } else {
            int updated = getWritableDatabase().update(TABLE_NAME, contentValues, "nodeId=?", new String[]{oldNodeId});
            if (updated == 0) {
                getWritableDatabase().insertWithOnConflict(TABLE_NAME, null, contentValues, SQLiteDatabase.CONFLICT_REPLACE);
            }
        }
    }

    public synchronized ConnectionConfiguration[] getAllConfigurations() {
        Cursor cursor = getReadableDatabase().query(TABLE_NAME, null, null, null, null, null, null);
        List<ConnectionConfiguration> configurations = new ArrayList<ConnectionConfiguration>();
        if (cursor != null) {
            try {
                while (cursor.moveToNext()) {
                    configurations.add(configFromCursor(cursor));
                }
            } finally {
                cursor.close();
            }
        }
        return configurations.toArray(new ConnectionConfiguration[0]);
    }

    public synchronized void setEnabledState(String name, boolean enabled) {
        if (name == null) return;
        ContentValues cv = new ContentValues();
        cv.put("connectionEnabled", enabled ? 1 : 0);
        getWritableDatabase().update(TABLE_NAME, cv, BY_NAME, new String[]{name});
    }

    public synchronized int deleteConfiguration(String name) {
        if (name == null) return 0;
        return getWritableDatabase().delete(TABLE_NAME, BY_NAME, new String[]{name});
    }
}
