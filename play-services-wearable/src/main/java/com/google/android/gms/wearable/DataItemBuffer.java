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

package com.google.android.gms.wearable;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.Result;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.data.AbstractDataBuffer;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.internal.DataItemRef;

import org.microg.gms.common.PublicApi;

import java.util.ArrayList;
import java.util.List;

@PublicApi
public class DataItemBuffer extends AbstractDataBuffer<DataItem> implements Result {
    private final Status status;
    private List<Integer> entityOffsets;

    @PublicApi(exclude = true)
    public DataItemBuffer(DataHolder dataHolder) {
        super(dataHolder);
        this.status = new Status(dataHolder != null ? dataHolder.getStatusCode() : CommonStatusCodes.INTERNAL_ERROR);
    }

    @PublicApi(exclude = true)
    public DataItemBuffer(DataHolder dataHolder, Status status) {
        super(dataHolder);
        this.status = status != null ? status : new Status(dataHolder != null ? dataHolder.getStatusCode() : CommonStatusCodes.INTERNAL_ERROR);
    }

    private synchronized void ensureIndexed() {
        if (entityOffsets != null) return;
        entityOffsets = new ArrayList<Integer>();
        if (dataHolder == null || dataHolder.getCount() == 0) return;
        String lastKey = null;
        int totalRows = dataHolder.getCount();
        for (int row = 0; row < totalRows; row++) {
            int win = dataHolder.getWindowIndex(row);
            String path = dataHolder.getString("path", row, win);
            String host = dataHolder.hasColumn("host") ? dataHolder.getString("host", row, win) : "";
            String key = (host != null ? host : "") + "|" + (path != null ? path : "");
            if (row == 0 || !key.equals(lastKey)) {
                entityOffsets.add(row);
                lastKey = key;
            }
        }
    }

    @Override
    public int getCount() {
        ensureIndexed();
        return entityOffsets.size();
    }

    @Override
    public DataItem get(int position) {
        ensureIndexed();
        if (position < 0 || position >= entityOffsets.size()) {
            throw new IndexOutOfBoundsException("Position " + position + " out of bounds for count " + entityOffsets.size());
        }
        int startRow = entityOffsets.get(position);
        int endRow = (position + 1 < entityOffsets.size()) ? entityOffsets.get(position + 1) : dataHolder.getCount();
        return new DataItemRef(dataHolder, startRow, endRow - startRow);
    }

    @Override
    public Status getStatus() {
        return status;
    }
}
