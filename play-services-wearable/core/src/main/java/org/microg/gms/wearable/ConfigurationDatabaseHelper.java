/*
 * Copyright (C) 2013-2017 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.microg.gms.wearable;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.google.android.gms.wearable.ConnectionConfiguration;

import java.util.ArrayList;
import java.util.List;

public class ConfigurationDatabaseHelper extends SQLiteOpenHelper {

    public static final String NULL_STRING = "NULL_STRING";
    public static final String TABLE_NAME = "connectionConfigurations";
    public static final String BY_NAME = "name=?";
    private static final int DB_VERSION = 3;

    public ConfigurationDatabaseHelper(Context context) {
        super(context, "connectionconfig.db", null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE connectionConfigurations ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "androidId TEXT,"
                + "name TEXT NOT NULL,"
                + "pairedBtAddress TEXT NOT NULL,"
                + "connectionType INTEGER NOT NULL,"
                + "role INTEGER NOT NULL,"
                + "connectionEnabled INTEGER NOT NULL,"
                + "nodeId TEXT,"
                + "packageName TEXT,"
                + "dataItemSyncEnabled INTEGER NOT NULL DEFAULT 1,"
                + "removeOnUnbond INTEGER NOT NULL DEFAULT 0,"
                + "skipIfNotBonded INTEGER NOT NULL DEFAULT 0,"
                + "UNIQUE(name) ON CONFLICT REPLACE);");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 3) {
            addColumnIfMissing(db, "packageName", "TEXT");
            addColumnIfMissing(db, "dataItemSyncEnabled", "INTEGER NOT NULL DEFAULT 1");
            addColumnIfMissing(db, "removeOnUnbond", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(db, "skipIfNotBonded", "INTEGER NOT NULL DEFAULT 0");
        }
    }

    private static void addColumnIfMissing(SQLiteDatabase db, String column, String spec) {
        try {
            db.execSQL("ALTER TABLE " + TABLE_NAME + " ADD COLUMN " + column + " " + spec + ";");
        } catch (Exception ignored) {
            // Column already exists
        }
    }

    private static ConnectionConfiguration configFromCursor(final Cursor cursor) {
        String name = cursor.getString(cursor.getColumnIndexOrThrow("name"));
        String pairedBtAddress = cursor.getString(cursor.getColumnIndexOrThrow("pairedBtAddress"));
        int connectionType = cursor.getInt(cursor.getColumnIndexOrThrow("connectionType"));
        int role = cursor.getInt(cursor.getColumnIndexOrThrow("role"));
        int enabled = cursor.getInt(cursor.getColumnIndexOrThrow("connectionEnabled"));
        String nodeId = cursor.getString(cursor.getColumnIndexOrThrow("nodeId"));
        if (NULL_STRING.equals(name)) name = null;
        if (NULL_STRING.equals(pairedBtAddress)) pairedBtAddress = null;
        ConnectionConfiguration config = new ConnectionConfiguration(name, pairedBtAddress, connectionType, role, enabled > 0, nodeId);
        int pkgIdx = cursor.getColumnIndex("packageName");
        if (pkgIdx >= 0) config.packageName = cursor.getString(pkgIdx);
        int syncIdx = cursor.getColumnIndex("dataItemSyncEnabled");
        if (syncIdx >= 0) config.dataItemSyncEnabled = cursor.getInt(syncIdx) != 0;
        int removeIdx = cursor.getColumnIndex("removeOnUnbond");
        if (removeIdx >= 0) config.removeConnectionWhenBondRemovedByUser = cursor.getInt(removeIdx) != 0;
        int skipIdx = cursor.getColumnIndex("skipIfNotBonded");
        if (skipIdx >= 0) config.skipConnectingIfDeviceNotBonded = cursor.getInt(skipIdx) != 0;
        return config;
    }

    public ConnectionConfiguration getConfiguration(String name) {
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

    public ConnectionConfiguration getConfigurationByNodeId(String nodeId) {
        if (nodeId == null) return null;
        Cursor cursor = getReadableDatabase().query(TABLE_NAME, null, "nodeId=?", new String[]{nodeId}, null, null, null);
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

    public ConnectionConfiguration getConfigurationByAddress(String bluetoothAddress) {
        if (bluetoothAddress == null) return null;
        Cursor cursor = getReadableDatabase().query(TABLE_NAME, null, "LOWER(pairedBtAddress)=LOWER(?)", new String[]{bluetoothAddress}, null, null, null);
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

    public void putConfiguration(ConnectionConfiguration config) {
        putConfiguration(config, null);
    }

    public void putConfiguration(ConnectionConfiguration config, String oldNodeId) {
        ContentValues contentValues = new ContentValues();
        if (config.name != null) {
            contentValues.put("name", config.name);
        } else if (config.role == 2) {
            contentValues.put("name", "server");
        } else {
            contentValues.put("name", NULL_STRING);
        }
        if (config.address != null) {
            contentValues.put("pairedBtAddress", config.address);
        } else {
            contentValues.put("pairedBtAddress", NULL_STRING);
        }
        contentValues.put("connectionType", config.type);
        contentValues.put("role", config.role);
        contentValues.put("connectionEnabled", config.enabled ? 1 : 0);
        contentValues.put("nodeId", config.nodeId);
        if (config.packageName != null) {
            contentValues.put("packageName", config.packageName);
        }
        contentValues.put("dataItemSyncEnabled", config.dataItemSyncEnabled ? 1 : 0);
        contentValues.put("removeOnUnbond", config.removeConnectionWhenBondRemovedByUser ? 1 : 0);
        contentValues.put("skipIfNotBonded", config.skipConnectingIfDeviceNotBonded ? 1 : 0);
        if (oldNodeId == null) {
            getWritableDatabase().insert(TABLE_NAME, null, contentValues);
        } else {
            getWritableDatabase().update(TABLE_NAME, contentValues, "nodeId=?", new String[]{oldNodeId});
        }
    }

    public ConnectionConfiguration[] getAllConfigurations() {
        Cursor cursor = getReadableDatabase().query(TABLE_NAME, null, null, null, null, null, null);
        if (cursor != null) {
            try {
                List<ConnectionConfiguration> configurations = new ArrayList<>();
                while (cursor.moveToNext()) {
                    configurations.add(configFromCursor(cursor));
                }
                return configurations.toArray(new ConnectionConfiguration[0]);
            } finally {
                cursor.close();
            }
        } else {
            return new ConnectionConfiguration[0];
        }
    }

    public void setEnabledState(String name, boolean enabled) {
        if (name == null) return;
        getWritableDatabase().execSQL(
                "UPDATE connectionConfigurations SET connectionEnabled=? WHERE name=?",
                new String[]{enabled ? "1" : "0", name}
        );
    }

    public int deleteConfiguration(String name) {
        if (name == null) return 0;
        return getWritableDatabase().delete(TABLE_NAME, BY_NAME, new String[]{name});
    }
}
