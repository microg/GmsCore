/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.media;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

@PublicApi
public class ImageHints extends AutoSafeParcelable {
    @Field(2)
    private int type;
    @Field(3)
    private int widthInPixels;
    @Field(4)
    private int heightInPixels;

    public ImageHints() {
    }

    public ImageHints(int type, int widthInPixels, int heightInPixels) {
        this.type = type;
        this.widthInPixels = widthInPixels;
        this.heightInPixels = heightInPixels;
    }

    public int getType() {
        return type;
    }

    public int getWidthInPixels() {
        return widthInPixels;
    }

    public int getHeightInPixels() {
        return heightInPixels;
    }

    public static final Creator<ImageHints> CREATOR = new AutoCreator<>(ImageHints.class);
}
