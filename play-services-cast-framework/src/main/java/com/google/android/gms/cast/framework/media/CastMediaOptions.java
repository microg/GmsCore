/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.media;

import android.os.IBinder;
import android.os.RemoteException;

import com.google.android.gms.dynamic.ObjectWrapper;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

@PublicApi
public class CastMediaOptions extends AutoSafeParcelable {
    @Field(2)
    private String mediaIntentReceiverClassName = MediaIntentReceiver.class.getName();
    @Field(3)
    private String expandedControllerActivityClassName;
    @Field(4)
    private IBinder imagePickerBinder;
    @Field(5)
    private NotificationOptions notificationOptions = new NotificationOptions.Builder().build();
    @Field(6)
    private boolean disableRemoteControlNotification;
    @Field(7)
    private boolean mediaSessionEnabled = true;

    public CastMediaOptions() {
    }

    public String getMediaIntentReceiverClassName() {
        return mediaIntentReceiverClassName;
    }

    public String getExpandedControllerActivityClassName() {
        return expandedControllerActivityClassName;
    }

    public ImagePicker getImagePicker() {
        if (imagePickerBinder == null) {
            return null;
        }
        IImagePicker picker = IImagePicker.Stub.asInterface(imagePickerBinder);
        if (picker == null) {
            return null;
        }
        try {
            Object unwrapped = ObjectWrapper.unwrap(picker.getWrappedClientObject());
            if (unwrapped instanceof ImagePicker) {
                return (ImagePicker) unwrapped;
            }
        } catch (RemoteException ignored) {
        }
        return null;
    }

    public NotificationOptions getNotificationOptions() {
        return notificationOptions;
    }

    public boolean getMediaSessionEnabled() {
        return mediaSessionEnabled;
    }

    public boolean isRemoteControlNotificationDisabled() {
        return disableRemoteControlNotification;
    }

    public static final class Builder {
        private String mediaIntentReceiverClassName = MediaIntentReceiver.class.getName();
        private String expandedControllerActivityClassName;
        private ImagePicker imagePicker;
        private NotificationOptions notificationOptions = new NotificationOptions.Builder().build();
        private boolean mediaSessionEnabled = true;

        public Builder setMediaIntentReceiverClassName(String className) {
            this.mediaIntentReceiverClassName = className;
            return this;
        }

        public Builder setExpandedControllerActivityClassName(String className) {
            this.expandedControllerActivityClassName = className;
            return this;
        }

        public Builder setImagePicker(ImagePicker imagePicker) {
            this.imagePicker = imagePicker;
            return this;
        }

        public Builder setNotificationOptions(NotificationOptions notificationOptions) {
            this.notificationOptions = notificationOptions;
            return this;
        }

        public Builder setMediaSessionEnabled(boolean mediaSessionEnabled) {
            this.mediaSessionEnabled = mediaSessionEnabled;
            return this;
        }

        public CastMediaOptions build() {
            CastMediaOptions options = new CastMediaOptions();
            options.mediaIntentReceiverClassName = this.mediaIntentReceiverClassName;
            options.expandedControllerActivityClassName = this.expandedControllerActivityClassName;
            options.imagePickerBinder = this.imagePicker != null ? this.imagePicker.getImpl().asBinder() : null;
            options.notificationOptions = this.notificationOptions;
            options.disableRemoteControlNotification = (this.notificationOptions == null);
            options.mediaSessionEnabled = this.mediaSessionEnabled;
            return options;
        }
    }

    public static final Creator<CastMediaOptions> CREATOR = new AutoCreator<>(CastMediaOptions.class);
}
