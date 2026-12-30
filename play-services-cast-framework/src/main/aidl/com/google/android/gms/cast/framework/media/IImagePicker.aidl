package com.google.android.gms.cast.framework.media;

import com.google.android.gms.cast.MediaMetadata;
import com.google.android.gms.cast.framework.media.ImageHints;
import com.google.android.gms.common.images.WebImage;
import com.google.android.gms.dynamic.IObjectWrapper;

interface IImagePicker {
    WebImage onPickImage(in MediaMetadata metadata, int type) = 0;
    IObjectWrapper getWrappedClientObject() = 1;
    int getSupportedVersion() = 2;
    WebImage onPickImageWithHints(in MediaMetadata metadata, in ImageHints hints) = 3;
}
