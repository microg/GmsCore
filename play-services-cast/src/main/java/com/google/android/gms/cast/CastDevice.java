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

import android.net.Uri;
import android.os.Bundle;

import com.google.android.gms.common.images.WebImage;
import com.google.android.gms.common.internal.ReflectedParcelable;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

@PublicApi
public class CastDevice extends AutoSafeParcelable implements ReflectedParcelable {
    public static final String EXTRA_CAST_DEVICE = "com.google.android.gms.cast.EXTRA_CAST_DEVICE";

    public static final int CAPABILITY_VIDEO_OUT = 1;
    public static final int CAPABILITY_VIDEO_IN = 2;
    public static final int CAPABILITY_AUDIO_OUT = 4;
    public static final int CAPABILITY_AUDIO_IN = 8;
    public static final int CAPABILITY_MULTIZONE_GROUP = 32;

    @Field(2)
    private String deviceId;
    @Field(3)
    private String address;
    @Field(4)
    private String friendlyName;
    @Field(5)
    private String modelName;
    @Field(6)
    private String deviceVersion;
    @Field(7)
    private int servicePort;
    @Field(value = 8, subClass = WebImage.class)
    private List<WebImage> icons = new ArrayList<>();
    @Field(9)
    private int capabilities;
    @Field(10)
    private int status = -1;
    @Field(11)
    private String statusText;
    @Field(12)
    private String receiverMetricsId;
    @Field(13)
    private int rcnEnabledStatus;
    @Field(14)
    private String hotspotBssid;
    @Field(15)
    private byte[] ipLowestTwoBytes;
    @Field(16)
    private String cloudDeviceId;
    @Field(17)
    private boolean isCloudOnly;

    private transient InetAddress inetAddress;

    public CastDevice() {
    }

    public CastDevice(
            String id, String name, InetAddress host, int port, String deviceVersion,
            String friendlyName, String modelName, String iconPath, int status, int capabilities) {
        this.deviceId = id != null ? id : "";
        this.inetAddress = host;
        this.address = host != null ? host.getHostAddress() : "";
        this.servicePort = port;
        this.deviceVersion = deviceVersion != null ? deviceVersion : "";
        this.friendlyName = friendlyName != null ? friendlyName : (name != null ? name : "");
        this.modelName = modelName != null ? modelName : "";
        this.icons = new ArrayList<>();
        if (iconPath != null && !iconPath.isEmpty()) {
            Uri parsedUri = null;
            if (iconPath.startsWith("http://") || iconPath.startsWith("https://")) {
                parsedUri = Uri.parse(iconPath);
            } else if (this.address != null && !this.address.isEmpty()) {
                String normalizedPath = iconPath.startsWith("/") ? iconPath : ("/" + iconPath);
                int iconPort = port > 0 && port != 8009 ? port : 8008;
                parsedUri = Uri.parse("http://" + this.address + ":" + iconPort + normalizedPath);
            }
            if (parsedUri != null) {
                this.icons.add(new WebImage(parsedUri));
            }
        }
        this.status = status;
        this.capabilities = capabilities;
        if (host != null) {
            byte[] raw = host.getAddress();
            if (raw != null && raw.length >= 2) {
                this.ipLowestTwoBytes = new byte[]{raw[raw.length - 2], raw[raw.length - 1]};
            }
        }
    }

    public String getDeviceId() {
        return deviceId != null && deviceId.startsWith("__cast_nearby___")
                ? deviceId.substring(16)
                : (deviceId != null ? deviceId : "");
    }

    public String getRawDeviceId() {
        return deviceId;
    }

    public String getDeviceVersion() {
        return deviceVersion;
    }

    public String getFriendlyName() {
        return friendlyName;
    }

    public String getAddress() {
        return address;
    }

    public InetAddress getInetAddress() {
        if (inetAddress != null) {
            return inetAddress;
        }
        if (address != null && !address.isEmpty()) {
            try {
                inetAddress = InetAddress.getByName(address);
                return inetAddress;
            } catch (UnknownHostException ignored) {
            }
        }
        return null;
    }

    @Deprecated
    public Inet4Address getIpAddress() {
        InetAddress addr = getInetAddress();
        if (addr instanceof Inet4Address) {
            return (Inet4Address) addr;
        }
        return null;
    }

    public boolean hasIPv4Address() {
        return getInetAddress() instanceof Inet4Address;
    }

    public boolean hasIPv6Address() {
        return getInetAddress() instanceof Inet6Address;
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

    public String getStatusText() {
        return statusText;
    }

    public void setStatusText(String statusText) {
        this.statusText = statusText;
    }

    public static CastDevice getFromBundle(Bundle extras) {
        if (extras == null) {
            return null;
        }
        ClassLoader loader = CastDevice.class.getClassLoader();
        if (loader != null) {
            extras.setClassLoader(loader);
        }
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
        WebImage largestSmaller = null;
        for (WebImage img : icons) {
            int w = img.getWidth();
            int h = img.getHeight();
            if (w >= preferredWidth && h >= preferredHeight) {
                if (bestLarger == null || (bestLarger.getWidth() > w && bestLarger.getHeight() > h)) {
                    bestLarger = img;
                }
            } else if (w < preferredWidth && h < preferredHeight) {
                if (largestSmaller == null || (largestSmaller.getWidth() < w && largestSmaller.getHeight() < h)) {
                    largestSmaller = img;
                }
            }
        }
        if (bestLarger != null) {
            return bestLarger;
        }
        if (largestSmaller != null) {
            return largestSmaller;
        }
        return icons.get(0);
    }

    public List<WebImage> getIcons() {
        return icons != null ? Collections.unmodifiableList(icons) : Collections.emptyList();
    }

    public void setIcons(List<WebImage> icons) {
        this.icons = icons != null ? new ArrayList<>(icons) : new ArrayList<>();
    }

    public boolean hasCapabilities(int[] capabilities) {
        if (capabilities == null) {
            return false;
        }
        for (int capability : capabilities) {
            if (!hasCapability(capability)) {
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
        return (deviceId == null || !deviceId.startsWith("__cast_nearby___")) && !isCloudOnly;
    }

    public boolean isSameDevice(CastDevice castDevice) {
        if (castDevice == null) {
            return false;
        }
        if (deviceId == null) {
            return castDevice.deviceId == null;
        }
        return Objects.equals(getDeviceId(), castDevice.getDeviceId());
    }

    public void putInBundle(Bundle bundle) {
        if (bundle == null) {
            return;
        }
        bundle.putParcelable(EXTRA_CAST_DEVICE, this);
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (!(obj instanceof CastDevice)) {
            return false;
        }
        CastDevice other = (CastDevice) obj;
        if (deviceId == null) {
            return other.deviceId == null;
        }
        return Objects.equals(deviceId, other.deviceId)
                && Objects.equals(address, other.address)
                && servicePort == other.servicePort
                && Objects.equals(modelName, other.modelName)
                && Objects.equals(friendlyName, other.friendlyName)
                && Objects.equals(deviceVersion, other.deviceVersion)
                && status == other.status
                && capabilities == other.capabilities;
    }

    @Override
    public int hashCode() {
        return deviceId != null ? deviceId.hashCode() : 0;
    }

    @Override
    public String toString() {
        return String.format("\"%s\" (%s)", friendlyName, deviceId);
    }

    public static final Creator<CastDevice> CREATOR = new AutoCreator<>(CastDevice.class);
}
