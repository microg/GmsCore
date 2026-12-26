/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.wearable;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

/** Delivery options for wearable messages and requests. */
public class MessageOptions extends AutoSafeParcelable {
    @SafeParceled(2)
    public int priority;

    public MessageOptions() { }

    public MessageOptions(int priority) {
        this.priority = priority;
    }

    public static final Creator<MessageOptions> CREATOR = new AutoCreator<>(MessageOptions.class);
}
