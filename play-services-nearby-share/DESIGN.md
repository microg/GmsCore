# Nearby Share / Quick Share Implementation Design

## Overview

This document outlines the design and implementation plan for adding Nearby Share (now rebranded as Quick Share by Google) support to MicroG. This feature enables wireless file sharing between Android devices, similar to Apple's AirDrop.

**Status**: Foundation PR - Module structure and documentation created. Full implementation requires multiple contributors and several months of development.

## Background

Nearby Share is a peer-to-peer file sharing protocol developed by Google. It uses multiple transport mechanisms:

- **mDNS**: For device discovery on local networks
- **BLE (Bluetooth Low Energy)**: For "fast init" and nudging nearby devices
- **WiFi LAN**: For high-speed transfers on shared networks
- **WiFi Direct**: For direct device-to-device transfers
- **Bluetooth Classic**: Fallback for slower transfers

The protocol features:
- End-to-end encryption via UKEY2 (Google's key exchange protocol)
- 4-digit PIN verification for security
- Automatic transport selection and fallback
- Support for files, text, and WiFi credentials

## Implementation Strategy

### Phase 1: Foundation (Current PR)
- [x] Create module structure (`play-services-nearby-share`)
- [x] Set up build configuration
- [x] Define service interfaces
- [x] Create this design document

### Phase 2: Cryptography Layer (2-3 weeks)
**Priority: CRITICAL - All security depends on this**

Implement UKEY2 encryption:
- P256_SHA512 commitment handshake
- HKDF key schedule
- AES-256-CBC encryption
- HMAC-SHA256 authentication
- Sequence number enforcement
- 4-digit PIN derivation

**Reference**: [Google UKEY2](https://github.com/google/ukey2)

**Existing implementations to study**:
- Bada: `core-protocol/src/main/kotlin/org/bluehouse/bada/protocol/crypto/`
- NearShare: `nearshare/core/crypto.py`

### Phase 3: Protocol Buffers (1-2 weeks)
Extract and integrate protocol buffer definitions from:
- Chromium sources: `chrome/browser/nearby_sharing/`
- Bada's proto files: `core-protocol/src/main/proto/`
- NearShare's proto files: `protos/`

Required protobufs:
- `connection_response.proto`
- `transfer_metadata.proto`
- `payload_transfer.proto`
- `secure_message.proto`

### Phase 4: Discovery Layer (2-3 weeks)
Implement device discovery:

**mDNS Discovery**:
- Advertise service on `_googlecast._tcp.local` (port 5000+)
- Browse for nearby devices
- Parse device metadata from TXT records

**BLE Beacon**:
- Advertise BLE beacon for "fast init"
- Scan for nearby beacons
- Trigger connection when beacon detected

**Android Integration**:
- Use `NsdManager` for mDNS
- Use `BluetoothLeScanner` for BLE
- Handle permissions for Android 12+ (NEARBY_WIFI_DEVICES)

**Reference**: [NearDrop Protocol](https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md)

### Phase 5: Transport Layer (3-4 weeks)
Implement data transfer transports:

**WiFi LAN Transport**:
- TCP socket management
- Connection establishment
- Data framing and chunking
- Connection cleanup

**WiFi Direct Transport**:
- P2P group formation
- IP address negotiation
- Direct socket connection
- Group owner negotiation

**Bluetooth Classic Transport** (Optional fallback):
- RFCOMM socket setup
- Slower transfer mode
- Battery optimization

**Transport Selection Logic**:
- Auto-select best available transport
- Fallback chain: WiFi Direct → WiFi LAN → Bluetooth
- Handle transport switching mid-transfer

### Phase 6: Transfer Management (2-3 weeks)
Implement file transfer coordination:

**Sender Flow**:
1. Discover devices
2. Select target device
3. Initiate UKEY2 handshake
4. Show PIN to user
5. Wait for PIN confirmation
6. Send file metadata
7. Stream file data
8. Confirm completion

**Receiver Flow**:
1. Advertise presence
2. Accept incoming connection
3. Complete UKEY2 handshake
4. Show PIN to user
5. Wait for PIN confirmation
6. Receive file metadata
7. Stream file data
8. Save to storage
9. Notify completion

**UI Integration**:
- System share sheet integration
- Foreground service with notification
- Progress tracking
- Transfer cancellation

### Phase 7: Testing & Validation (2-3 weeks)
**Interop Testing**:
- Test with stock Android Quick Share
- Test with Windows Quick Share
- Test with macOS NearDrop
- Test with other MicroG devices

**Security Testing**:
- Verify encryption end-to-end
- Test PIN validation
- Check for MITM vulnerabilities
- Validate certificate handling

**Performance Testing**:
- Measure transfer speeds
- Test with large files (>1GB)
- Test with multiple concurrent transfers
- Battery usage profiling

### Phase 8: Polish & Documentation (1-2 weeks)
- Add comprehensive error handling
- Implement retry logic
- Add logging for debugging
- Write user documentation
- Create contributor guide

## Architecture

### Module Structure

```
play-services-nearby-share/
├── build.gradle                          # API library
├── core/
│   ├── build.gradle                      # Service implementation
│   ├── src/main/
│   │   ├── AndroidManifest.xml
│   │   ├── kotlin/org/microg/gms/nearby/share/
│   │   │   ├── NearbyShareService.kt    # Main service
│   │   │   ├── TransferService.kt       # Transfer management
│   │   │   ├── DiscoveryService.kt      # Device discovery
│   │   │   ├── crypto/                  # UKEY2 encryption
│   │   │   ├── protocol/                # Protocol buffers
│   │   │   ├── transport/               # Transport implementations
│   │   │   │   ├── WifiLanTransport.kt
│   │   │   │   ├── WifiDirectTransport.kt
│   │   │   │   └── BluetoothTransport.kt
│   │   │   ├── discovery/              # Discovery implementations
│   │   │   │   ├── MdnsDiscovery.kt
│   │   │   │   └── BleDiscovery.kt
│   │   │   └── ui/                      # UI components
│   │   └── proto/                       # Protocol buffer definitions
│   └── package/                         # MicroG UI integration
└── DESIGN.md                             # This document
```

### Component Interaction

```
┌─────────────────┐
│   System Apps   │
│  (Share Sheet)  │
└────────┬────────┘
         │ AIDL
         ▼
┌─────────────────┐
│ NearbyShare     │
│ Service         │
└────────┬────────┘
         │
    ┌────┴────┬─────────┬──────────┐
    ▼         ▼         ▼          ▼
┌──────┐ ┌──────┐ ┌──────┐  ┌─────────┐
│Crypto│ │Disco- │ │Trans-│  │  UI     │
│Manager│ │very  │ │port  │  │Manager  │
└───┬──┘ └───┬──┘ └───┬──┘  └────┬────┘
    │        │        │           │
    │   ┌────┴────┐  │           │
    │   │ mDNS    │  │           │
    │   │ BLE     │  │           │
    │   └─────────┘  │           │
    │                │           │
    │         ┌──────┴──────┐    │
    │         │ WiFi LAN    │    │
    │         │ WiFi Direct │    │
    │         │ Bluetooth   │    │
    │         └─────────────┘    │
    │                           │
    └───────────────────────────┘
```

## Security Considerations

### UKEY2 Encryption
- All transfers must be encrypted end-to-end
- PIN verification prevents MITM attacks
- Certificate validation required
- Key rotation for long sessions

### Privacy
- Device names should be user-configurable
- No tracking or analytics
- Local discovery only (no cloud)
- User must explicitly accept transfers

### Permissions
- BLUETOOTH_ADVERTISE/SCAN/CONNECT for BLE
- NEARBY_WIFI_DEVICES for WiFi discovery (Android 13+)
- ACCESS_FINE_LOCATION legacy (Android 12 and below)
- FOREGROUND_SERVICE for background transfers
- INTERNET for WiFi LAN transfers

## Compatibility

### Target Platforms
- Android 7.0+ (minSdk 24)
- Tested on Android 8-14
- MicroG v0.2.27+

### Interoperability
- Stock Android Quick Share (Pixel, GMS devices)
- Samsung Quick Share (One UI)
- Windows Quick Share
- macOS NearDrop
- Other MicroG devices

### Known Limitations
- BLE requires dual-mode Bluetooth controller
- Some OEMs restrict mDNS on guest networks
- WiFi Direct not supported on all devices
- Battery optimization may kill background service

## Reference Implementations

### Bada (Primary Reference)
- **URL**: https://github.com/kyujin-cho/Bada
- **Language**: Kotlin
- **License**: GPL-3.0
- **Status**: Active development, 501 stars
- **Strengths**: Pure Android implementation, well-structured modules
- **Notes**: Core protocol module is pure Kotlin (no Android deps)

### NearShare
- **URL**: https://github.com/dhiva-labs/nearshare
- **Language**: Python
- **License**: MIT
- **Status**: Active, 3 stars
- **Strengths**: Desktop client, clear crypto implementation
- **Notes**: GTK4 UI, D-Bus integration

### pyquickshare
- **URL**: https://github.com/teaishealthy/pyquickshare
- **Language**: Python
- **License**: MIT
- **Status**: Active, 20 stars
- **Strengths**: Async implementation, good documentation
- **Notes**: Linux-specific, requires BlueZ

### NearDrop
- **URL**: https://github.com/grishka/NearDrop
- **Language**: Objective-C
- **License**: MIT
- **Status**: Reference implementation
- **Strengths**: Protocol documentation (PROTOCOL.md)
- **Notes**: macOS only, protocol spec is invaluable

### Google Nearby
- **URL**: https://github.com/google/nearby-connections
- **Language**: Java/C++
- **License**: Apache-2.0
- **Status**: Official Google library
- **Strengths**: Official implementation
- **Notes**: May not include sharing-specific code

## Testing Strategy

### Unit Tests
- Crypto operations (UKEY2, encryption, HMAC)
- Protocol buffer serialization/deserialization
- Transport framing and chunking
- PIN derivation logic

### Integration Tests
- mDNS discovery flow
- BLE beacon flow
- WiFi connection establishment
- Full transfer pipeline

### Interop Tests
- Connect to stock Android device
- Connect to Windows Quick Share
- Connect to macOS NearDrop
- Transfer various file types and sizes

### Manual Testing Checklist
- [ ] Discover device on same WiFi network
- [ ] Discover device via BLE (different network)
- [ ] Send small file (<1MB)
- [ ] Send large file (>100MB)
- [ ] Send multiple files
- [ ] Send folder
- [ ] Cancel transfer mid-way
- [ ] Verify PIN verification works
- [ ] Test with device offline
- [ ] Test with low battery
- [ ] Test with screen off

## Estimated Timeline

| Phase | Duration | Dependencies |
|-------|----------|--------------|
| Phase 1: Foundation | ✅ Complete | - |
| Phase 2: Cryptography | 2-3 weeks | Foundation |
| Phase 3: Protocol Buffers | 1-2 weeks | Foundation |
| Phase 4: Discovery | 2-3 weeks | Phase 3 |
| Phase 5: Transport | 3-4 weeks | Phase 3 |
| Phase 6: Transfer Management | 2-3 weeks | Phase 4, 5 |
| Phase 7: Testing | 2-3 weeks | Phase 6 |
| Phase 8: Polish | 1-2 weeks | Phase 7 |
| **Total** | **13-20 weeks** | |

**Note**: This assumes 1-2 full-time developers. With more contributors, phases can run in parallel.

## Contributing

### How to Help

1. **Pick a phase** from the roadmap above
2. **Study the reference implementations** (especially Bada)
3. **Implement one component at a time**
4. **Write tests** for your implementation
5. **Submit PR** with clear description

### Areas Needing Help

- **Cryptography**: UKEY2 implementation (highest priority)
- **Protocol Buffers**: Extract and integrate proto files
- **Discovery**: mDNS and BLE integration
- **Transport**: WiFi Direct implementation
- **Testing**: Interop testing with various devices
- **Documentation**: User guides and API docs

### Coding Standards

- Follow MicroG coding conventions
- Use Kotlin for new code
- Java 8 compatibility
- Add comments for complex crypto operations
- Include unit tests for all public APIs

## Open Questions

1. **Module name**: Should this be `play-services-nearby-share` or integrated into existing `play-services-nearby`?
   - **Decision**: Separate module for now, can merge later if needed

2. **API compatibility**: Should we match Google's Nearby Sharing API exactly?
   - **Decision**: Yes, for app compatibility

3. **Default visibility**: Should Nearby Share be enabled by default?
   - **Decision**: No, user opt-in (privacy concern)

4. **Internet relay**: Should we support transfers over internet (like Google)?
   - **Decision**: No, local only (privacy concern)

5. **Transport priorities**: What should be the default transport order?
   - **Decision**: WiFi Direct → WiFi LAN → Bluetooth

## Acknowledgments

This implementation is based on research and code from:
- **Bada** by kyujin-cho (GPL-3.0)
- **NearShare** by Dhiva-Labs (MIT)
- **pyquickshare** by teaishealthy (MIT)
- **NearDrop** by grishka (MIT)
- **Google Nearby** by Google (Apache-2.0)
- **Chromium Nearby Sharing** by Google (BSD-3-Clause)

See individual project licenses for details.

## References

- [Issue #1272](https://github.com/microg/GmsCore/issues/1272) - Original feature request
- [NearDrop Protocol](https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md) - Protocol documentation
- [Google UKEY2](https://github.com/google/ukey2) - Encryption specification
- [Chromium Nearby Sharing](https://source.chromium.org/chromium/chromium/src/+/master:chrome/browser/nearby_sharing/) - Reference implementation
