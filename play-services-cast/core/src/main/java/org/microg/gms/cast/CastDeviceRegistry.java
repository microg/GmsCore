/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import com.google.android.gms.cast.CastDevice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class CastDeviceRegistry {

    public enum Protocol {
        CAST_V2,
        ROKU_ECP,
        DIAL
    }

    public static final class DiscoveredDevice {
        public final String deviceId;
        public final Protocol protocol;
        public final CastDevice castDevice;
        public final String ecpBaseUrl;
        public final String dialApplicationUrl;
        public final String locationUrl;
        public final long updatedAtMs;

        public DiscoveredDevice(
                String deviceId,
                Protocol protocol,
                CastDevice castDevice,
                String ecpBaseUrl,
                String dialApplicationUrl,
                String locationUrl) {
            this.deviceId = deviceId;
            this.protocol = protocol;
            this.castDevice = castDevice;
            this.ecpBaseUrl = normalizeBaseUrl(ecpBaseUrl);
            this.dialApplicationUrl = normalizeBaseUrl(dialApplicationUrl);
            this.locationUrl = locationUrl;
            this.updatedAtMs = System.currentTimeMillis();
        }

        private static String normalizeBaseUrl(String url) {
            if (url == null || url.trim().isEmpty()) {
                return null;
            }
            String trimmed = url.trim();
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            return trimmed;
        }
    }

    public interface Listener {
        void onDevicesChanged(List<DiscoveredDevice> devices);
    }

    private static final CastDeviceRegistry INSTANCE = new CastDeviceRegistry();

    private final Map<String, DiscoveredDevice> devicesById = new ConcurrentHashMap<>();
    private final Map<String, String> mdnsNameToId = new ConcurrentHashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    public static CastDeviceRegistry getInstance() {
        return INSTANCE;
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public synchronized void registerMdnsDevice(String serviceName, CastDevice device) {
        if (device == null) return;
        String id = device.getDeviceId();
        if (id == null || id.isEmpty()) return;

        String hostAddress = device.getAddress();
        if (hostAddress != null && !hostAddress.isEmpty()) {
            List<String> supersededIds = new ArrayList<>();
            for (DiscoveredDevice existing : devicesById.values()) {
                if (existing.protocol != Protocol.CAST_V2
                        && existing.castDevice != null
                        && Objects.equals(hostAddress, existing.castDevice.getAddress())
                        && !Objects.equals(id, existing.deviceId)) {
                    supersededIds.add(existing.deviceId);
                }
            }
            for (String oldId : supersededIds) {
                devicesById.remove(oldId);
            }
        }

        DiscoveredDevice discovered = new DiscoveredDevice(id, Protocol.CAST_V2, device, null, null, null);
        devicesById.put(id, discovered);
        if (serviceName != null && !serviceName.isEmpty()) {
            mdnsNameToId.put(serviceName, id);
        }
        notifyListeners();
    }

    public synchronized void removeMdnsService(String serviceName) {
        if (serviceName == null) return;
        String id = mdnsNameToId.remove(serviceName);
        if (id != null) {
            DiscoveredDevice removed = devicesById.remove(id);
            if (removed != null) {
                notifyListeners();
            }
        }
    }

    public synchronized void registerDialOrRokuDevice(DiscoveredDevice candidate) {
        if (candidate == null || candidate.castDevice == null || candidate.deviceId == null) {
            return;
        }
        String hostAddress = candidate.castDevice.getAddress();
        if (hostAddress != null && !hostAddress.isEmpty()) {
            for (DiscoveredDevice existing : devicesById.values()) {
                if (existing.protocol == Protocol.CAST_V2
                        && existing.castDevice != null
                        && Objects.equals(hostAddress, existing.castDevice.getAddress())) {
                    // Native Cast v2 device on the same IP takes precedence over its DIAL announcement.
                    return;
                }
            }
        }

        DiscoveredDevice current = devicesById.get(candidate.deviceId);
        if (current != null) {
            if (current.protocol == Protocol.CAST_V2) {
                return;
            }
            // Merge ROKU_ECP and DIAL metadata if a Roku device answers both ST targets.
            Protocol mergedProtocol = (current.protocol == Protocol.ROKU_ECP || candidate.protocol == Protocol.ROKU_ECP)
                    ? Protocol.ROKU_ECP
                    : candidate.protocol;
            String mergedEcp = candidate.ecpBaseUrl != null ? candidate.ecpBaseUrl : current.ecpBaseUrl;
            String mergedDial = candidate.dialApplicationUrl != null ? candidate.dialApplicationUrl : current.dialApplicationUrl;
            String mergedLocation = candidate.locationUrl != null ? candidate.locationUrl : current.locationUrl;
            CastDevice mergedDevice = candidate.protocol == Protocol.ROKU_ECP ? candidate.castDevice : current.castDevice;
            devicesById.put(candidate.deviceId, new DiscoveredDevice(
                    candidate.deviceId,
                    mergedProtocol,
                    mergedDevice,
                    mergedEcp,
                    mergedDial,
                    mergedLocation
            ));
        } else {
            devicesById.put(candidate.deviceId, candidate);
        }
        notifyListeners();
    }

    public synchronized void removeDeviceById(String deviceId) {
        if (deviceId != null && devicesById.remove(deviceId) != null) {
            notifyListeners();
        }
    }

    public synchronized void clear() {
        devicesById.clear();
        mdnsNameToId.clear();
        notifyListeners();
    }

    public DiscoveredDevice getByDeviceId(String deviceId) {
        if (deviceId == null) return null;
        String normalized = deviceId.startsWith("__cast_nearby___") ? deviceId.substring(16) : deviceId;
        return devicesById.get(normalized);
    }

    public DiscoveredDevice resolveForCastDevice(CastDevice castDevice) {
        if (castDevice == null) return null;
        DiscoveredDevice byId = getByDeviceId(castDevice.getDeviceId());
        if (byId != null) {
            return byId;
        }
        String address = castDevice.getAddress();
        if (address != null && !address.isEmpty()) {
            for (DiscoveredDevice d : devicesById.values()) {
                if (d.castDevice != null && Objects.equals(address, d.castDevice.getAddress())) {
                    return d;
                }
            }
        }
        return null;
    }

    public List<DiscoveredDevice> getAllDevices() {
        return Collections.unmodifiableList(new ArrayList<>(devicesById.values()));
    }

    private void notifyListeners() {
        List<DiscoveredDevice> snapshot = Collections.unmodifiableList(new ArrayList<>(devicesById.values()));
        for (Listener listener : listeners) {
            listener.onDevicesChanged(snapshot);
        }
    }
}
