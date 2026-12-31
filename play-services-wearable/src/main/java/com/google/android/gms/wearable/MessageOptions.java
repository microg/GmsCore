/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

@PublicApi
public class MessageOptions extends AutoSafeParcelable {
    public static final int MESSAGE_PRIORITY_LOW = 0;
    public static final int MESSAGE_PRIORITY_HIGH = 1;

    @Field(2)
    private int priority;

    private MessageOptions() {
        this.priority = MESSAGE_PRIORITY_LOW;
    }

    public MessageOptions(int priority) {
        this.priority = priority;
    }

    public int getPriority() {
        return priority;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MessageOptions)) return false;
        return priority == ((MessageOptions) o).priority;
    }

    @Override
    public int hashCode() {
        return priority;
    }

    @Override
    public String toString() {
        return "MessageOptions[priority=" + priority + "]";
    }

    public static final Creator<MessageOptions> CREATOR = findCreator(MessageOptions.class);
}
