/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.media;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

@PublicApi
public class NotificationAction extends AutoSafeParcelable {
    @Field(2)
    private String action;
    @Field(3)
    private int iconResId;
    @Field(4)
    private String contentDescription;

    public NotificationAction() {
    }

    public NotificationAction(String action, int iconResId, String contentDescription) {
        this.action = action;
        this.iconResId = iconResId;
        this.contentDescription = contentDescription;
    }

    public String getAction() {
        return action;
    }

    public int getIconResId() {
        return iconResId;
    }

    public String getContentDescription() {
        return contentDescription;
    }

    public static final class Builder {
        private String action;
        private int iconResId;
        private String contentDescription;

        public Builder setAction(String action) {
            this.action = action;
            return this;
        }

        public Builder setIconResId(int iconResId) {
            this.iconResId = iconResId;
            return this;
        }

        public Builder setContentDescription(String contentDescription) {
            this.contentDescription = contentDescription;
            return this;
        }

        public NotificationAction build() {
            return new NotificationAction(action, iconResId, contentDescription);
        }
    }

    public static final Creator<NotificationAction> CREATOR = new AutoCreator<>(NotificationAction.class);
}
