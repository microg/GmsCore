# ShareBridge for Windows

Experimental standalone file client for the Nearby Share / Quick Share protocol. This is a Windows command-line application. It does not install Google services or modify microG. It sends files over TCP on a shared network or directly over an authenticated Bluetooth Classic RFCOMM socket. Neither transport falls back to the other.

## What has been tested

Windows 64-bit Python 3.14 passed seven local tests covering bidirectional Windows stream integration, encrypted multi-file transfer, preservation of an existing file, matching PINs, both decline paths and local mDNS discovery. Windows also bound a Bluetooth listener. The Moto G24 tester reported successful Bluetooth and Wi-Fi round trips with matching hashes. Wi-Fi mode used Bluetooth discovery. See TEST-RESULTS.md for scope and limitations. This is not a claim of full Quick Share compatibility.

This release supports nonempty regular files. The --android send option adds a temporary BLE discovery beacon during a 30-second LAN search. It has no Android Bluetooth discovery name encoding, Wi-Fi Direct negotiation, contact verification, background receive service or automatic acceptance. A stock phone may never display this client, especially over Bluetooth. A Windows-to-Windows result alone cannot demonstrate the bounty requirement. The client is unaudited. Use trusted devices, a private network and the sample file only for first tests. Receiver mode listens on all IPv4 interfaces for LAN. Stop with Ctrl+C when done.

## Generate test files

From PowerShell in this directory run the following once before the transfer examples. The fixtures stay local. The first command uses the bundled script to generate a deterministic binary file.

    .\Check-Transfer.ps1
    python -c "from pathlib import Path; Path('wifi-test.bin').write_bytes(bytes(range(256))*32768)"

## Moto G24 test with Bluetooth discovery and Wi-Fi file data

Leave both radios on. Use the same private Wi-Fi on both devices. The new --wifi mode requires a LAN switch before moving file data. Direct mDNS-only discovery is unchanged.

1. Open Quick Share Receive on Android and run .\bridge.cmd send wifi-test.bin --wifi on Windows.
2. Choose NearbySharing for your phone. Compare PINs before approving on both devices. Watch for LAN channel active with two LAN addresses, followed by transfer completion.
3. Run .\bridge.cmd receive --wifi on Windows. On the phone share that exact 8 MiB file via Quick Share back to the laptop. Verify PINs again.
4. Check for LAN channel active in both directions and Wi-Fi sample SHA-256 MATCH on return. Stop with Ctrl+C. A timeout is a failed test. The test file is generated from the byte sequence 0 through 255 repeated 32,768 times.

## 1. Install and check

1. Open play-services-nearby/interop/sharebridge in a writable checkout. This tool is separate from the Android build.
2. On Windows 11 use 64-bit Python 3.14 from python.org. Open this folder in File Explorer, type powershell into the address bar and press Enter.
3. Run the following command. The first launch creates a private .venv here, downloads Python packages from PyPI and generates local protocol bindings. No administrator shell is required.

    .\bridge.cmd test

Expect seven PASS lines. This test uses only loopback after setup. If the launcher says Python is missing, check python --version. If installation failed, check internet access and retry. If only discovery fails, record the error and try the direct LAN test.

## 2. Test Windows to Windows over Wi-Fi

1. Set up both PCs as above. Connect to the same trusted Wi-Fi with no client isolation. Disconnect Ethernet for an unambiguous Wi-Fi test. Avoid guest networks and VPNs. If Windows asks about network access, limit it to private networks.
2. On PC B, run the receiver. Keep this window open.

    .\bridge.cmd receive --name BridgeB

3. On PC A run the sender. After eight seconds enter the number beside BridgeB.

    .\bridge.cmd send nearby-test.bin

4. If discovery fails, use the Wi-Fi IPv4 address of PC B from ipconfig in place of 192.168.1.20 below. The default port is TCP 46731. This bypasses discovery only.

    .\bridge.cmd send nearby-test.bin --host 192.168.1.20

5. Compare the four digits on both screens. Only if they match, type that PIN into each terminal and press Enter within 60 seconds. A blank line declines. Never approve an unexpected request.
6. Check the destination in Downloads\ShareBridge on B. If there is already a file with that name, use the new numbered file. Run this command with the actual filename.

    Get-FileHash "$HOME\Downloads\ShareBridge\nearby-test.bin" -Algorithm SHA256

Expected size is 1,048,593 bytes. The expected SHA-256, ignoring case, is

    82076DE0B95E763EC80D2575773EBCA47746D7F933D1A382327A74DBB5E59215

7. Press Ctrl+C to stop the receiver. Swap PCs and repeat. Repeat once with a blank PIN and confirm that no new file appears.

## 3. Test Bluetooth separately

1. Run the setup once on both PCs while online. Pair the PCs in Windows Settings > Bluetooth & devices. Keep Bluetooth enabled and disable Wi-Fi and unplug Ethernet for this test.
2. On B start the following command and wait for RFCOMM ready.

    .\bridge.cmd receive --bluetooth

3. On A run the following command. Select the paired PC by number. Windows may show its system name.

    .\bridge.cmd send nearby-test.bin --bluetooth

4. Compare and enter the PINs, verify the hash and reverse direction. If no receiver appears, confirm both PCs support Bluetooth Classic and the receiver started before the sender. Record any Windows permission or service error. Do not count pairing alone as a successful transfer.

## 4. Test against stock Android Quick Share

1. For the Wi-Fi trial put the PC and phone on the same private Wi-Fi, enable Bluetooth on the phone and unlock it. Open Quick Share on Android and select Receive or Everyone for 10 minutes if available. Keep that screen open.
2. On Windows run .\bridge.cmd send nearby-test.bin --android and select the phone. Compare PINs before accepting on the phone and entering the PIN on Windows. If Android does not display a PIN, do not approve blindly. Check the phone's Downloads or Quick Share folder. Copy the file back via USB into a separate folder and compare its SHA-256 with the value above.
3. For the reverse trial run .\bridge.cmd receive on the PC. In Android Files select the sample, tap Share > Quick Share, then look for ShareBridge. Check the PIN and hash as before. If needed, put the sample on the phone first by USB.
4. For Bluetooth, pair the phone and PC, disconnect the PC from all networks and repeat using --bluetooth on both Windows commands. The phone must expose or discover a compatible RFCOMM service. Do not use Android's ordinary Bluetooth file sharing option. Record a missing device as a discovery failure. Do not count discovery or a Windows-to-Windows transfer as proof of Android compatibility.
5. Stop the listener and restore your previous visibility and network settings.

## Test notes

Record models, OS versions and Quick Share version. For each row record discovery, PIN match, received byte count, hash and first error. Do not publish PINs, addresses or private filenames.

| Sender | Receiver | Link | Discovery | PIN match | Size and hash | First failure |
|---|---|---|---|---|---|---|
| PC | PC | Wi-Fi | | | | |
| PC | PC | Bluetooth | | | | |
| PC | Android | Wi-Fi | | | | |
| Android | PC | Wi-Fi | | | | |
| PC | Android | Bluetooth | | | | |
| Android | PC | Bluetooth | | | | |

## Source and attribution

Based on Dhiva Labs NearShare, MIT, https://github.com/Dhiva-Labs/NearShare/tree/64de0e2b9feced2cd936279a08913e2e2fb05c75 . See LICENSE. The nearshare/core directory uses its crypto module and adapts connection and mdns for Windows, including file validation, transfer confirmation and transport injection. Google protocol definitions in protos and generated bindings in nearshare/proto retain their upstream terms. See LICENSE-Apache. New launcher, CLI, Windows transport and tests are provided under the MIT terms in LICENSE. Codex generated the Windows adaptation and tests. The contributor conducted the physical Moto G24 tests and reported failures that led to the Bluetooth pairing and Wi-Fi handoff changes. It is not an official Google or microG release. Preserve credits and accurately disclose authorship if contributing.
