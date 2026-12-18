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

import com.google.android.gms.common.api.Result;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.data.AbstractDataBuffer;
import com.google.android.gms.common.data.DataHolder;

import org.microg.gms.common.PublicApi;

/**
 * Data structure holding references to a set of events.
 */
@PublicApi
public class DataEventBuffer extends AbstractDataBuffer<DataEvent> implements Result {
    private final Status status;
    private final DataItemBuffer itemView;

    @PublicApi(exclude = true)
    public DataEventBuffer(DataHolder dataHolder) {
        super(dataHolder);
        this.status = new Status(dataHolder != null ? dataHolder.getStatusCode() : 8);
        this.itemView = new DataItemBuffer(dataHolder);
    }

    @Override
    public DataEvent get(int position) {
        if (dataHolder == null || position < 0 || position >= dataHolder.getCount()) {
            return null;
        }
        int windowIndex = dataHolder.getWindowIndex(position);
        int eventType = DataEvent.TYPE_CHANGED;
        try {
            eventType = dataHolder.getInteger("event_type", position, windowIndex);
        } catch (Exception ignored) {
        }
        final int finalType = eventType;
        final DataItem item = itemView.get(position);
        return new DataEvent() {
            @Override
            public DataItem getDataItem() {
                return item;
            }

            @Override
            public int getType() {
                return finalType;
            }

            @Override
            public DataEvent freeze() {
                return this;
            }

            @Override
            public boolean isDataValid() {
                return item != null;
            }
        };
    }

    @Override
    public Status getStatus() {
        return status;
    }
}
