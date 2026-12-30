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

package com.google.android.gms.cast;

import org.microg.safeparcel.AutoSafeParcelable;

import java.util.Objects;

public class JoinOptions extends AutoSafeParcelable {
    public static final int CONNECTION_TYPE_STRONG = 0;
    public static final int CONNECTION_TYPE_INVISIBLE = 2;

    @Field(2)
    private int connectionType = CONNECTION_TYPE_STRONG;

    public JoinOptions() {
    }

    public JoinOptions(int connectionType) {
        this.connectionType = connectionType;
    }

    public int getConnectionType() {
        return connectionType;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof JoinOptions)) return false;
        return connectionType == ((JoinOptions) obj).connectionType;
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(connectionType);
    }

    public static final Creator<JoinOptions> CREATOR = new AutoCreator<>(JoinOptions.class);
}
