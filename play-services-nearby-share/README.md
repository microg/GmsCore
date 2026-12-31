# play-services-nearby-share

MicroG implementation of Google's Nearby Share (now Quick Share) feature.

## Status

**🚧 Work in Progress - Foundation PR**

This module provides the structure and design for implementing Nearby Share in MicroG. The full implementation requires multiple contributors and several months of development.

## What is Nearby Share?

Nearby Share (rebranded as Quick Share by Google) is a peer-to-peer file sharing protocol that allows Android devices to wirelessly share files, similar to Apple's AirDrop.

**Features**:
- End-to-end encrypted file transfers
- Multiple transport support (WiFi, Bluetooth)
- 4-digit PIN verification
- Automatic transport selection
- Interoperability with stock Android, Windows, and macOS

## Current Implementation

This PR includes:
- ✅ Module structure (`play-services-nearby-share`)
- ✅ Build configuration
- ✅ Service interfaces (placeholder)
- ✅ Design documentation ([DESIGN.md](DESIGN.md))
- ✅ Contributor guide ([CONTRIBUTING.md](CONTRIBUTING.md))

## What Still Needs to Be Done

See [DESIGN.md](DESIGN.md) for the complete implementation roadmap:

- [ ] UKEY2 encryption implementation
- [ ] Protocol buffer integration
- [ ] mDNS discovery
- [ ] BLE beacon support
- [ ] WiFi LAN transport
- [ ] WiFi Direct transport
- [ ] Transfer management
- [ ] UI integration
- [ ] Testing and validation

**Estimated effort**: 13-20 weeks with 1-2 full-time developers.

## How to Contribute

We need help implementing this feature! See [CONTRIBUTING.md](CONTRIBUTING.md) for details.

**Priority areas**:
1. Cryptography (UKEY2) - Most critical
2. Protocol Buffers - Foundation for everything
3. Discovery (mDNS/BLE) - Required for device finding
4. Transport (WiFi) - Required for data transfer

## Reference Implementations

We're building on the work of several open-source projects:

- [Bada](https://github.com/kyujin-cho/Bada) - Pure Android implementation (Kotlin, GPL-3.0)
- [NearShare](https://github.com/dhiva-labs/nearshare) - Linux desktop client (Python, MIT)
- [pyquickshare](https://github.com/teaishealthy/pyquickshare) - Async Python implementation (MIT)
- [NearDrop](https://github.com/grishka/NearDrop) - macOS client with protocol docs (MIT)

See [DESIGN.md](DESIGN.md#reference-implementations) for details.

## Documentation

- [DESIGN.md](DESIGN.md) - Complete design and implementation plan
- [CONTRIBUTING.md](CONTRIBUTING.md) - Contributor guide and setup instructions
- [Original Issue](https://github.com/microg/GmsCore/issues/1272) - Feature request

## Building

Enable the module in `local.properties`:
```properties
modules.nearby-share=true
```

Then build:
```bash
./gradlew :play-services-nearby-share:assembleDebug
./gradlew :play-services-nearby-share-core:assembleDebug
```

## License

Apache-2.0

When incorporating code from reference implementations, please respect their licenses:
- Bada: GPL-3.0 (study logic, don't copy code)
- NearShare/pyquickshare: MIT (adapt with attribution)
- Google UKEY2: Apache-2.0 (can use directly)

## Acknowledgments

This implementation is based on research and code from:
- Bada by kyujin-cho
- NearShare by Dhiva-Labs
- pyquickshare by teaishealthy
- NearDrop by grishka
- Google Nearby by Google
- Chromium Nearby Sharing by Google

See individual project licenses for details.
