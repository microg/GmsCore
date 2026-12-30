/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.media;

import com.google.android.gms.cast.MediaMetadata;
import com.google.android.gms.common.images.WebImage;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import org.microg.gms.common.Constants;
import org.microg.gms.common.PublicApi;

@PublicApi
public class ImagePicker {
    public static final int IMAGE_TYPE_UNKNOWN = -1;
    public static final int IMAGE_TYPE_MEDIA_ROUTE_CONTROLLER_DIALOG_BACKGROUND = 0;
    public static final int IMAGE_TYPE_NOTIFICATION_THUMBNAIL = 1;
    public static final int IMAGE_TYPE_MINI_CONTROLLER_THUMBNAIL = 2;
    public static final int IMAGE_TYPE_LOCK_SCREEN_BACKGROUND = 3;
    public static final int IMAGE_TYPE_EXPANDED_CONTROLLER_BACKGROUND = 4;

    private final IImagePicker binder = new IImagePicker.Stub() {
        @Override
        public WebImage onPickImage(MediaMetadata metadata, int type) {
            return ImagePicker.this.onPickImage(metadata, type);
        }

        @Override
        public IObjectWrapper getWrappedClientObject() {
            return ObjectWrapper.wrap(ImagePicker.this);
        }

        @Override
        public int getSupportedVersion() {
            return Constants.GMS_VERSION_CODE;
        }

        @Override
        public WebImage onPickImageWithHints(MediaMetadata metadata, ImageHints hints) {
            return ImagePicker.this.onPickImage(metadata, hints != null ? hints : new ImageHints(IMAGE_TYPE_UNKNOWN, 0, 0));
        }
    };

    @Deprecated
    public WebImage onPickImage(MediaMetadata mediaMetadata, int type) {
        if (mediaMetadata == null || !mediaMetadata.hasImages()) {
            return null;
        }
        return mediaMetadata.getImages().get(0);
    }

    public WebImage onPickImage(MediaMetadata mediaMetadata, ImageHints hints) {
        return onPickImage(mediaMetadata, hints != null ? hints.getType() : IMAGE_TYPE_UNKNOWN);
    }

    public final IImagePicker getImpl() {
        return binder;
    }
}
