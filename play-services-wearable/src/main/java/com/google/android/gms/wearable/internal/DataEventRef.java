/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataItem;

public class DataEventRef implements DataEvent {
    private final DataHolder dataHolder;
    private final int startRow;
    private final int rowCount;

    public DataEventRef(DataHolder dataHolder, int startRow, int rowCount) {
        this.dataHolder = dataHolder;
        this.startRow = startRow;
        this.rowCount = rowCount;
    }

    @Override
    public DataItem getDataItem() {
        return new DataItemRef(dataHolder, startRow, rowCount);
    }

    @Override
    public int getType() {
        int win = dataHolder.getWindowIndex(startRow);
        return dataHolder.getInteger("event_type", startRow, win);
    }

    @Override
    public DataEvent freeze() {
        final int frozenType = getType();
        final DataItem frozenItem = getDataItem().freeze();
        return new DataEvent() {
            @Override
            public DataItem getDataItem() {
                return frozenItem;
            }

            @Override
            public int getType() {
                return frozenType;
            }

            @Override
            public DataEvent freeze() {
                return this;
            }

            @Override
            public boolean isDataValid() {
                return true;
            }

            @Override
            public String toString() {
                return "DataEventEntity{type=" + frozenType + ", dataitem=" + frozenItem + "}";
            }
        };
    }

    @Override
    public boolean isDataValid() {
        return dataHolder != null && !dataHolder.isClosed();
    }

    @Override
    public String toString() {
        return "DataEventRef{type=" + getType() + ", dataitem=" + getDataItem() + "}";
    }
}
