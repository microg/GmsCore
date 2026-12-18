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

import android.os.Bundle;
import android.net.Uri;

import com.google.android.gms.common.images.WebImage;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@PublicApi
public class CastDevice extends AutoSafeParcelable {
    private static final String EXTRA_CAST_DEVICE = "com.google.android.gms.cast.EXTRA_CAST_DEVICE";
    private static final String NEARBY_PREFIX = "__cast_nearby__";

    public CastDevice () {
    }

    public CastDevice (
            String id, String name, InetAddress host, int port, String
            deviceVersion, String friendlyName, String modelName, String
            iconPath, int status, int capabilities) {
        this.deviceId = id;
        this.address = host != null ? host.getHostAddress() : null;
        this.servicePort = port;
        this.deviceVersion = deviceVersion;
        this.friendlyName = friendlyName;
        this.icons = new ArrayList<WebImage>();
        if (this.address != null && iconPath != null && !iconPath.isEmpty()) {
            String normalizedPath = iconPath.startsWith("/") ? iconPath : "/" + iconPath;
            Uri iconUri = Uri.parse(String.format("http://%s:8008%s", this.address, normalizedPath));
            if (iconUri != null) {
                this.icons.add(new WebImage(iconUri));
            }
        }
        this.modelName = modelName;
        this.capabilities = capabilities;
        this.status = status;
    }

    /**
     * Video-output device capability.
     */
    public static final int CAPABILITY_VIDEO_OUT = 1;

    /**
     * Video-input device capability.
     */
    public static final int CAPABILITY_VIDEO_IN = 2;

    /**
     * Audio-output device capability.
     */
    public static final int CAPABILITY_AUDIO_OUT = 4;

    /**
     * Audio-input device capability.
     */
    public static final int CAPABILITY_AUDIO_IN = 8;

    /**
     * Multizone group device capability.
     */
    public static final int CAPABILITY_MULTIZONE_GROUP = 32;

    @SafeParceled(1)
    private int versionCode = 3;

    @SafeParceled(2)
    private String deviceId;

    @SafeParceled(3)
    private String address;

    @SafeParceled(4)
    private String friendlyName;

    @SafeParceled(5)
    private String modelName;

    @SafeParceled(6)
    private String deviceVersion;

    @SafeParceled(7)
    private int servicePort;

    @SafeParceled(value = 8, subClass = WebImage.class)
    private ArrayList<WebImage> icons;

    @SafeParceled(9)
    private int capabilities;

    @SafeParceled(10)
    private int status;

    @SafeParceled(11)
    private String unknown;

    public String getDeviceId() {
        if (deviceId != null && deviceId.startsWith(NEARBY_PREFIX) && deviceId.length() > NEARBY_PREFIX.length() + 1) {
            return deviceId.substring(NEARBY_PREFIX.length() + 1);
        }
        return deviceId;
    }

    public String getDeviceVersion() {
        return deviceVersion;
    }

    public String getFriendlyName() {
        return friendlyName;
    }

    public static CastDevice getFromBundle(Bundle extras) {
        if (extras == null) {
            return null;
        }
        extras.setClassLoader(CastDevice.class.getClassLoader());
        return extras.getParcelable(EXTRA_CAST_DEVICE);
    }

    public WebImage getIcon(int preferredWidth, int preferredHeight) {
        if (icons == null || icons.isEmpty()) {
            return null;
        }
        if (preferredWidth <= 0 || preferredHeight <= 0) {
            return icons.get(0);
        }
        WebImage bestLarger = null;
        WebImage bestSmaller = null;
        for (WebImage icon : icons) {
            int width = icon.getWidth();
            int height = icon.getHeight();
            if (width >= preferredWidth && height >= preferredHeight) {
                if (bestLarger == null || (bestLarger.getWidth() > width && bestLarger.getHeight() > height)) {
                    bestLarger = icon;
                }
            } else if (width < preferredWidth && height < preferredHeight) {
                if (bestSmaller == null || (bestSmaller.getWidth() < width && bestSmaller.getHeight() < height)) {
                    bestSmaller = icon;
                }
            }
        }
        if (bestLarger != null) {
            return bestLarger;
        }
        if (bestSmaller != null) {
            return bestSmaller;
        }
        return icons.get(0);
    }

    public List<WebImage> getIcons() {
        if (icons == null) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(icons);
    }

    public String getAddress() {
        return address;
    }

    public String getModelName() {
        return modelName;
    }

    public int getServicePort() {
        return servicePort;
    }

    public int getCapabilities() {
        return capabilities;
    }

    public int getStatus() {
        return status;
    }

    public boolean hasCapabilities(int[] capabilities) {
        if (capabilities == null) {
            return false;
        }
        for (int capability : capabilities) {
            if (!this.hasCapability(capability)) {
                return false;
            }
        }
        return true;
    }

    public boolean hasCapability(int capability) {
        return (capability & capabilities) == capability;
    }

    public boolean hasIcons() {
        return icons != null && !icons.isEmpty();
    }

    public boolean isOnLocalNetwork() {
        return deviceId == null || !deviceId.startsWith(NEARBY_PREFIX);
    }

    public boolean isSameDevice(CastDevice castDevice) {
        if (castDevice == null) {
            return false;
        }
        if (deviceId == null) {
            return castDevice.deviceId == null;
        }
        return deviceId.equals(castDevice.deviceId);
    }

    public void putInBundle(Bundle bundle) {
        if (bundle == null) {
            return;
        }
        bundle.putParcelable(EXTRA_CAST_DEVICE, this);
    }

    @Override
    public String toString() {
        return "CastDevice{" +
                "deviceId=" + this.deviceId +
                ", address=" + address +
                ", friendlyName=" + friendlyName +
                ", modelName=" + modelName +
                ", deviceVersion=" + deviceVersion +
                ", servicePort=" + servicePort +
                (icons == null ? "" : (", icons=" + icons.toString())) +
                ", capabilities=" + capabilities +
                ", status=" + status +
                "}";
    }

    public static Creator<CastDevice> CREATOR = new AutoCreator<CastDevice>(CastDevice.class);
}
