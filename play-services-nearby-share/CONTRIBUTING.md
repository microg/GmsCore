# Nearby Share / Quick Share - Contributor Guide

## Quick Start

This guide helps contributors get started with implementing Nearby Share for MicroG.

## Prerequisites

- Android SDK (API 24+)
- JDK 8 or 17
- Kotlin 1.8+
- Git
- Two Android devices (for testing)

## Setting Up Development Environment

1. **Clone the repository**:
   ```bash
   git clone https://github.com/microg/GmsCore.git
   cd GmsCore
   ```

2. **Enable the nearby-share module**:
   Create or edit `local.properties`:
   ```properties
   modules.nearby-share=true
   ```

3. **Build the project**:
   ```bash
   ./gradlew :play-services-nearby-share:assembleDebug
   ./gradlew :play-services-nearby-share-core:assembleDebug
   ```

4. **Install on device**:
   ```bash
   adb install -r play-services-nearby-share/build/outputs/apk/debug/play-services-nearby-share-debug.apk
   ```

## Understanding the Codebase

### Module Structure

```
play-services-nearby-share/        # API library (interfaces only)
└── core/                          # Service implementation
    ├── crypto/                   # UKEY2 encryption
    ├── protocol/                 # Protocol buffers
    ├── transport/                # Transfer transports
    ├── discovery/               # Device discovery
    └── ui/                      # User interface
```

### Key Components

#### 1. Cryptography (`crypto/`)
The most critical component. All security depends on this.

**Files to implement**:
- `Ukey2Handshake.kt` - P256_SHA512 key exchange
- `SecureMessage.kt` - AES-256-CBC + HMAC-SHA256
- `PinDerivation.kt` - 4-digit PIN from handshake

**Reference implementations**:
- Bada: `core-protocol/src/main/kotlin/org/bluehouse/bada/protocol/crypto/`
- NearShare: `nearshare/core/crypto.py`
- Google UKEY2: https://github.com/google/ukey2

#### 2. Protocol Buffers (`protocol/`)
Define the wire protocol messages.

**Files to add**:
- `connection_response.proto`
- `transfer_metadata.proto`
- `payload_transfer.proto`
- `secure_message.proto`

**Source**:
- Bada: `core-protocol/src/main/proto/`
- Chromium: `chrome/browser/nearby_sharing/proto/`

#### 3. Discovery (`discovery/`)
Find nearby devices.

**Files to implement**:
- `MdnsDiscovery.kt` - mDNS browsing/advertising
- `BleDiscovery.kt` - BLE beacon scanning/advertising

**Reference**:
- Bada: `discovery-android/src/main/kotlin/`
- NearShare: `nearshare/mdns.py`, `nearshare/ble.py`

#### 4. Transport (`transport/`)
Transfer data over different mediums.

**Files to implement**:
- `WifiLanTransport.kt` - TCP over WiFi
- `WifiDirectTransport.kt` - P2P WiFi
- `BluetoothTransport.kt` - RFCOMM (optional)

**Reference**:
- Bada: `service-android/src/main/kotlin/`
- NearShare: `nearshare/transport/`

## Implementation Workflow

### Step 1: Study Reference Code

Before implementing, study the reference implementations:

1. **Bada** (Kotlin, closest to our target):
   ```bash
   git clone https://github.com/kyujin-cho/Bada.git
   cd Bada
   # Read core-protocol module first
   ```

2. **NearDrop Protocol** (Documentation):
   ```bash
   curl https://raw.githubusercontent.com/grishka/NearDrop/master/PROTOCOL.md
   ```

### Step 2: Pick a Component

Choose one component to implement:
- [ ] Cryptography (highest priority)
- [ ] Protocol Buffers
- [ ] mDNS Discovery
- [ ] BLE Discovery
- [ ] WiFi LAN Transport
- [ ] WiFi Direct Transport
- [ ] Transfer Management
- [ ] UI Integration

### Step 3: Implement with Tests

For each component:

1. Create the Kotlin file
2. Implement the core logic
3. Add unit tests
4. Test with reference implementation

Example structure:
```kotlin
package org.microg.gms.nearby.share.crypto

class Ukey2Handshake {
    fun initiate(): ByteArray {
        // TODO: Implement
    }

    fun respond(clientInit: ByteArray): ByteArray {
        // TODO: Implement
    }

    fun finalize(serverInit: ByteArray): SecretKey {
        // TODO: Implement
    }
}
```

### Step 4: Test Interoperability

Test against stock Android Quick Share:

1. Enable Nearby Share on a stock Android device
2. Run your implementation on a MicroG device
3. Attempt discovery and transfer
4. Capture logs with `adb logcat`

## Testing

### Unit Tests

```bash
./gradlew :play-services-nearby-share-core:test
```

### Integration Tests

Requires two devices:

```bash
# Device 1 (receiver)
adb shell am startservice -a com.google.android.gms.nearby.sharing.START

# Device 2 (sender)
# Use system share sheet to send file
```

### Debug Logging

Enable detailed logging:

```bash
adb shell setprop log.tag.NearbyShare DEBUG
adb logcat | grep NearbyShare
```

## Common Pitfalls

### 1. Bluetooth Permissions
Android 12+ requires these permissions:
```xml
<uses-permission android:name="android.permission.BLUETOOTH_SCAN" />
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
```

### 2. Location Permission
Android 11 and below route BLE through location:
```xml
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
```

### 3. NEARBY_WIFI_DEVICES
Android 13+ uses this instead of location:
```xml
<uses-permission android:name="android.permission.NEARBY_WIFI_DEVICES" />
```

### 4. mDNS on Guest Networks
Many routers block mDNS on guest networks. Test on main network.

### 5. Battery Optimization
Foreground service may be killed. Request exemption:
```kotlin
val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
```

## Debugging Tools

### Wireshark
Capture network traffic to verify protocol:
```bash
# On Android device
adb shell tcpdump -i any -w /sdcard/capture.pcap
adb pull /sdcard/capture.pcap
# Open in Wireshark
```

### nmap
Test mDNS advertisement:
```bash
nmap -sV --script broadcast-nearby <device_ip>
```

### hcitool (Linux)
Debug BLE:
```bash
hcitool lescan
```

## Reference Implementations Deep Dive

### Bada Architecture

Bada has a clean modular structure:

```
core-protocol/          # Pure Kotlin, no Android deps
├── crypto/            # UKEY2, encryption
├── proto/             # Protocol buffers
└── protocol/          # Message handling

discovery-android/     # Android-specific discovery
└── mdns/              # mDNS implementation
└── ble/               # BLE implementation

service-android/       # Android service integration
└── transport/         # WiFi/Bluetooth transports
└── ui/                # User interface
```

**Key insight**: Keep protocol logic pure Kotlin, separate Android-specific code.

### NearShare Architecture

NearShare is Python but well-structured:

```
nearshare/
├── core/
│   ├── crypto.py      # UKEY2 implementation
│   ├── mdns.py        # mDNS discovery
│   └── ble.py         # BLE discovery
└── transport/
    ├── wifi.py        # WiFi transport
    └── bluetooth.py   # Bluetooth transport
```

**Key insight**: Async/await pattern works well for I/O operations.

## Submitting Changes

1. **Create a branch**:
   ```bash
   git checkout -b nearby-share/<component-name>
   ```

2. **Make changes**:
   - Implement your component
   - Add tests
   - Update documentation

3. **Commit**:
   ```bash
   git add .
   git commit -m "nearby-share: implement <component>"
   ```

4. **Push and create PR**:
   ```bash
   git push origin nearby-share/<component-name>
   # Create PR on GitHub
   ```

### PR Template

```markdown
## Summary
- Implemented <component>
- Added tests for <feature>
- Updated documentation

## Testing
- [ ] Unit tests pass
- [ ] Integration tests pass
- [ ] Tested with stock Android Quick Share
- [ ] Tested with MicroG device

## References
- Bada: <link to relevant code>
- NearDrop Protocol: <link to section>
```

## Getting Help

### Resources
- [Bada Repository](https://github.com/kyujin-cho/Bada)
- [NearShare Repository](https://github.com/dhiva-labs/nearshare)
- [NearDrop Protocol](https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md)
- [Google UKEY2](https://github.com/google/ukey2)

### Communication
- GitHub Issues: https://github.com/microg/GmsCore/issues/1272
- MicroG Discord: (check repository for link)

## Current Status

This is a **foundation PR**. The module structure is in place, but implementation is incomplete.

**Completed**:
- [x] Module structure
- [x] Build configuration
- [x] Service interfaces
- [x] Design documentation

**TODO** (see DESIGN.md for details):
- [ ] Cryptography implementation
- [ ] Protocol buffer integration
- [ ] Discovery layer
- [ ] Transport layer
- [ ] Transfer management
- [ ] UI integration
- [ ] Testing

## License

This project is licensed under Apache-2.0.

When incorporating code from reference implementations:
- Bada is GPL-3.0 (do not copy code directly, study logic only)
- NearShare is MIT (can adapt with attribution)
- pyquickshare is MIT (can adapt with attribution)
- Google UKEY2 is Apache-2.0 (can use directly)

Always check and respect original licenses!
