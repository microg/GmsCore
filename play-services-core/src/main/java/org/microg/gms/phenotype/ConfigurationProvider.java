/*
 * Copyright (C) 2018 microG Project Team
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

package org.microg.gms.phenotype;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.phenotype.Flag;

public class ConfigurationProvider extends ContentProvider {
    private static final String TAG = "GmsPhenotypeCfgProvider";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection, @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        String configPackage = Uri.decode(uri.getLastPathSegment());
        if (configPackage == null) return null;
        MatrixCursor cursor = new MatrixCursor(new String[]{"key", "value"});
        Flag[] flags = PhenotypeServiceKt.getConfiguredFlags(configPackage);
        if (flags != null) {
            for (Flag flag : flags) {
                String value = formatFlagValue(flag);
                if (flag.name != null && value != null) {
                    cursor.addRow(new Object[]{flag.name, value});
                }
            }
            Log.d(TAG, "Served " + flags.length + " flags for " + configPackage);
        }
        return cursor;
    }

    @Nullable
    private static String formatFlagValue(@NonNull Flag flag) {
        switch (flag.dataType) {
            case Flag.DATA_TYPE_LONG:
                return Long.toString(flag.getLong());
            case Flag.DATA_TYPE_BOOL:
                return Boolean.toString(flag.getBool());
            case Flag.DATA_TYPE_DOUBLE:
                return Double.toString(flag.getDouble());
            case Flag.DATA_TYPE_STRING:
                return flag.getString();
            case Flag.DATA_TYPE_BYTES:
                byte[] bytes = flag.getBytes();
                return bytes != null ? Base64.encodeToString(bytes, Base64.NO_WRAP) : null;
            default:
                return null;
        }
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return null;
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues contentValues) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String s, @Nullable String[] strings) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues contentValues, @Nullable String s, @Nullable String[] strings) {
        throw new UnsupportedOperationException();
    }
}
