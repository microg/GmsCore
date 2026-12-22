"""ShareBridge Windows command line."""
import argparse
import asyncio
import hashlib
import sys
from pathlib import Path
from nearshare.core.connection import Events, InboundConnection, OutboundConnection, random_endpoint_id
from nearshare.core.mdns import Browser, Advertiser, _local_ipv4s


def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


async def prompt(message):
    if not sys.stdin.isatty():
        return (await asyncio.to_thread(input, message)).strip()
    # A timed-out transfer must not leave a worker consuming the next PIN.
    import msvcrt
    print(message, end="", flush=True)
    result = ""
    while True:
        if not msvcrt.kbhit():
            await asyncio.sleep(0.04)
            continue
        ch = msvcrt.getwch()
        if ch in ("\r", "\n"):
            print()
            return result
        if ch in ("\x00", "\xe0"):
            msvcrt.getwch()
        elif ch == "\b" and result:
            result = result[:-1]
            print("\b \b", end="", flush=True)
        elif ch in "0123456789" and len(result) < 8:
            result += ch
            print(ch, end="", flush=True)


async def confirm(pin):
    print("Compare this PIN on BOTH screens:", pin)
    return await prompt("Type the matching PIN to continue, or Enter to reject: ") == pin


async def offer(req):
    print("Incoming from", ascii(req.device_name))
    if not req.files or len(req.files) > 100 or len({f.payload_id for f in req.files}) != len(req.files):
        print("Declining unsupported offer")
        return False
    for f in req.files:
        print(f"  {ascii(f.name)}  {f.size:,} bytes")
    return await confirm(req.pin)


def progress(peer, done, total):
    print(f"\r{done:,} / {total:,} bytes", end="", flush=True)


def complete(peer, paths):
    print("\nTransfer finished locally. Verify the hashes at both ends.")
    for path in paths:
        checksum = digest(path)
        print(checksum, ascii(str(path)))
        sample = Path(__file__).with_name("wifi-test.bin")
        if path.name.startswith("wifi-test") and sample.exists() and not path.samefile(sample):
            print("Wi-Fi sample SHA-256:", "MATCH" if checksum == digest(sample) else "MISMATCH")


async def receive(args):
    dest = args.folder.resolve()
    dest.mkdir(exist_ok=True, parents=True)
    print("Destination:", dest, flush=True)
    busy = asyncio.Lock()
    async def handle(reader, writer):
        if busy.locked():
            writer.close()
            return
        async with busy:
            try:
                events = Events(on_transfer_request=offer, on_progress=progress, on_complete=complete,
                                on_error=lambda name, msg: print("Stopped:", ascii(msg)))
                conn = InboundConnection(reader, writer, events, args.name, dest)
                conn.wifi = getattr(args, "wifi", None)
                await conn.run()
            except Exception as e:
                print("Transfer interrupted:", ascii(str(e)))
            finally:
                writer.close()
                print("Ready again. Ctrl+C to stop.")
    if args.bluetooth:
        import radio
        await radio.listen(handle)
    else:
        server = await asyncio.start_server(handle, '0.0.0.0', args.port)
        port = server.sockets[0].getsockname()[1]
        ad = Advertiser(args.name, random_endpoint_id(), port)
        async with server:
            try:
                await ad.start()
                print("LAN receiver:", args.name, "port", port, "Ctrl+C to stop.")
                print("Local IPv4:", ' '.join(sorted(_local_ipv4s()-{'127.0.0.1'})))
                await server.serve_forever()
            finally:
                await ad.stop()


async def choose(items, label):
    if not items:
        raise RuntimeError("No receivers found. Open Receive on the other device or use --host for LAN.")
    for i, item in enumerate(items, 1):
        print(i, ascii(label(item)))
    n = int(await prompt("Receiver number: "))
    if not 1 <= n <= len(items):
        raise ValueError("Invalid choice")
    return items[n-1]


async def send(args):
    for f in args.files:
        if not f.is_file() or not f.stat().st_size:
            raise ValueError(f"Choose a regular nonempty file: {f}")
    host, port, peer = args.host, args.port, args.host
    if args.bluetooth:
        import radio
        devices = await radio.discover()
        if devices:
            device = await choose(devices, lambda d: d.name)
            connector = radio.connect
        else:
            devices = await radio.paired()
            if not devices:
                raise ConnectionError("Pair your phone in Windows Bluetooth settings first.")
            print("No cached service. Choose only your paired phone, or Ctrl+C to cancel.")
            device = await choose(devices, lambda d: d.name)
            connector = radio.connect_paired
        peer = device.name
    elif not host:
        browser = Browser(lambda peers: None)
        publisher = None
        try:
            await browser.start()
            if args.android:
                try:
                    from beacon import make_publisher
                    publisher = make_publisher()
                    publisher.start()
                except Exception as exc:
                    print("BLE signal unavailable:", ascii(str(exc)))
                    publisher = None
            print("Looking for Quick Share receivers. Keep the phone unlocked on Receive.")
            try:
                for seconds in range(1, (31 if args.android else 9)):
                    await asyncio.sleep(1)
                    if seconds in (2, 10, 20, 30):
                        status = publisher.status.name if publisher else "off"
                        print(f"{seconds}s | BLE signal {status} | LAN receivers {len(browser.peers)}")
                    if browser.peers and seconds >= 4:
                        break
            finally:
                if publisher:
                    publisher.stop()
            if not browser.peers:
                raise RuntimeError("No Quick Share LAN receiver advertised. Check same Wi-Fi and try the reverse direction.")
            picked = await choose(list(browser.peers.values()), lambda p: f"{p.device_name} ({p.host}:{p.port})")
            host, port, peer = picked.host, picked.port, picked.device_name
        finally:
            await browser.stop()
    print("To", ascii(peer), "via", "Bluetooth discovery, then Wi-Fi" if args.wifi else "Bluetooth RFCOMM" if args.bluetooth else f"LAN {host}:{port}")
    events = Events(on_progress=progress, on_complete=complete)
    conn = OutboundConnection(host, port, events, args.name, args.files, peer_name=peer)
    conn.confirm = confirm
    conn.wifi = args.wifi
    if args.bluetooth:
        link = await asyncio.wait_for(connector(device), 45)
        await conn.run_stream(link, link, bluetooth=True)
    else:
        await conn.run()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['send','receive'])
    parser.add_argument('files', nargs='*', type=Path)
    parser.add_argument('--folder', type=Path, default=Path.home()/'Downloads'/'ShareBridge')
    parser.add_argument('--name', default='ShareBridge')
    parser.add_argument('--port', type=int, default=46731)
    group = parser.add_mutually_exclusive_group()
    group.add_argument('--wifi', action='store_true', help='Discover over Bluetooth, require Wi-Fi for files')
    group.add_argument('--bluetooth', action='store_true')
    group.add_argument('--host')
    group.add_argument('--android', action='store_true', help='Send a temporary BLE discovery signal and browse LAN for up to 30 seconds')
    a = parser.parse_intermixed_args()
    if a.wifi:
        from nearshare.core.upgrade import interface
        a.wifi = interface()
        print("Wi-Fi required for files. Local adapter:",a.wifi.ip)
        a.bluetooth = True
    if a.mode == 'send' and not a.files:
        parser.error('Choose at least one file')
    if a.mode == 'receive' and (a.files or a.host or a.android):
        parser.error('Receive takes no files or host')
    asyncio.run(send(a) if a.mode == 'send' else receive(a))


if __name__ == '__main__':
    try:
        main()
    except KeyboardInterrupt:
        print("Stopped.")
    except Exception as exc:
        sys.exit(f"Transfer failed ({type(exc).__name__}): {ascii(str(exc))}")
