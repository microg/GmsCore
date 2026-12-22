# ShareBridge device test

The tester reported successful transfers in both directions between a Windows laptop and a Motorola G24 running Android Quick Share. In Wi-Fi mode, Bluetooth discovers the peer and the encrypted session moves to the local network before file data is sent.

| Check | Result | Evidence |
|---|---|---|
| Bluetooth file transfers in both directions | Passed | Tester confirmed receipt and matching PINs |
| Bluetooth round-trip integrity | Passed | Tester reported that PowerShell returned True for the SHA-256 comparison |
| Wi-Fi transfers in both directions using Bluetooth discovery | Passed | PowerShell screenshot shows LAN channel active and all 8,388,608 bytes sent from Windows. Tester confirmed the reverse transfer |
| Wi-Fi round-trip integrity | Passed | Tester confirmed the SHA-256 match indicator |
| Wi-Fi discovery without Bluetooth | Unresolved | Neither device appeared in the other’s list during the mDNS test |
| Automated checks | 7 passed | Local tests included encrypted channel handoff, transfer integrity and rejection |

## Original test files

| File | Bytes | SHA-256 |
|---|---:|---|
| nearby-test.bin | 1,048,593 | 82076DE0B95E763EC80D2575773EBCA47746D7F933D1A382327A74DBB5E59215 |
| wifi-test.bin | 8,388,608 | 7D212B9C884F5C77896DE960AE17CC341CDA43B14D6A971F34CA29EBD4BADF7F |

The original hashes were checked locally. The returned copies were unavailable at the expected paths during follow-up, so the round-trip results rely on the tester’s observations. These tests cover one device pair and do not establish full protocol compatibility.
