"""Offline test. Only loopback addresses are used. No radios needed."""
import asyncio
import os
import tempfile
from pathlib import Path
from share import Events, InboundConnection, OutboundConnection, digest
from nearshare.core.connection import safe_filename, HandshakeError
from nearshare.core.mdns import encode_instance_name
import radio
from winrt.windows.networking import HostName


async def trial(folder, winrt=False, accept=True, sender_accept=True, wifi=False):
    dest = folder / "received"
    dest.mkdir()
    files = [folder/"data.bin", folder/"notes.txt"]
    files[0].write_bytes(os.urandom(1048593))
    files[1].write_bytes(b"small file\n")
    original = dest/"notes.txt"
    original.write_bytes(b"previous")
    pins, saved = [], []
    async def decision(req):
        pins.append(req.pin)
        assert req.total_size == sum(f.stat().st_size for f in files)
        return accept
    async def approve(pin):
        pins.append(pin)
        return sender_accept
    finished = asyncio.get_running_loop().create_future()
    async def inbound(r,w):
        try:
            events = Events(on_transfer_request=decision, on_complete=lambda _,paths:saved.extend(paths))
            receiver = InboundConnection(r,w,events,"Receiver",dest)
            if wifi:
                receiver.wifi = net
            await receiver.run()
            if wifi:
                assert receiver.upgraded
            finished.set_result(True)
        except Exception as exc:
            finished.set_exception(exc)
    server = await asyncio.start_server(inbound,"127.0.0.1",0)
    async with server:
        port = server.sockets[0].getsockname()[1]
        conn = OutboundConnection("127.0.0.1",port,Events(),"Sender",files)
        conn.confirm = approve
        if wifi:
            import ipaddress
            net = ipaddress.ip_interface("127.0.0.1/8")
            conn.wifi = net
        try:
            if winrt:
                sock = radio.StreamSocket()
                await sock.connect_async(HostName("127.0.0.1"),str(port))
                link = radio.Link(sock)
                await conn.run_stream(link,link,bluetooth=True)
            else:
                await conn.run()
            if wifi:
                assert conn.upgraded
            assert accept and sender_accept
        except (HandshakeError,ConnectionAbortedError):
            assert not (accept and sender_accept)
        await finished
        assert original.read_bytes() == b"previous"
        if accept and sender_accept:
            assert len(pins) == 2 and pins[0] == pins[1]
            assert sorted(map(digest,saved)) == sorted(map(digest,files))
        else:
            assert not saved and list(dest.iterdir()) == [original]


async def native_receiver():
    # Exercise the exact callback/thread bridge used by the RFCOMM listener
    # with a local WinRT TCP endpoint. This does not exercise the radio.
    with tempfile.TemporaryDirectory() as directory:
        folder = Path(directory)
        src = folder / "source.bin"
        src.write_bytes(os.urandom(1048593))
        destination = folder / "inbox"
        destination.mkdir()
        loop = asyncio.get_running_loop()
        done = loop.create_future()
        listener = radio.StreamSocketListener()
        async def accept(req):
            return True
        async def receive(sock):
            link = radio.Link(sock)
            try:
                await InboundConnection(link, link, Events(on_transfer_request=accept),
                                        "Native", destination).run()
                done.set_result(True)
            except Exception as exc:
                done.set_exception(exc)
        def begin(sock):
            asyncio.create_task(receive(sock))
        def connected(sender, args):
            loop.call_soon_threadsafe(begin, args.socket)
        token = listener.add_connection_received(connected)
        try:
            await listener.bind_endpoint_async(HostName("127.0.0.1"), "0")
            sender = OutboundConnection("127.0.0.1",int(listener.information.local_port),Events(),"Sender",[src])
            await sender.run()
            await done
            assert digest(src) == digest(destination/src.name)
        finally:
            listener.remove_connection_received(token)
            listener.close()


async def discovery():
    from unittest.mock import patch
    from nearshare.core import mdns
    from zeroconf.asyncio import AsyncZeroconf
    import socket
    found = asyncio.Event()
    service = mdns.Advertiser("TestPeer", "ABCD", 46731)
    browser = mdns.Browser(lambda peers: found.set() if any(p.device_name=="TestPeer" and p.port==46731 for p in peers.values()) else None, include_self=True)
    def local(**kwargs):
        return AsyncZeroconf(interfaces=["127.0.0.1"], **kwargs)
    with patch.object(mdns, "AsyncZeroconf", local), patch.object(
        mdns, "_local_addresses", lambda: [socket.inet_aton("127.0.0.1")]):
        try:
            await browser.start()
            await service.start()
            await asyncio.wait_for(found.wait(), 5)
            assert any(p.device_name=="TestPeer" and p.port==46731 for p in browser.peers.values())
        finally:
            await browser.stop()
            await service.stop()


async def main():
    assert safe_filename("../NUL.txt") == "_NUL.txt"
    assert safe_filename("file:stream") == "file_stream"
    assert encode_instance_name("ABCD")
    for name, opts in [("TCP and duplicate names",{}),("WinRT over loopback",dict(winrt=True)),
                       ("encrypted LAN handoff",dict(wifi=True,winrt=True)), ("receiver decline",dict(accept=False)),("sender decline",dict(sender_accept=False))]:
        with tempfile.TemporaryDirectory() as tmp:
            await asyncio.wait_for(trial(Path(tmp),**opts), 40)
            print("PASS", name)


    await asyncio.wait_for(native_receiver(), 30)
    print("PASS WinRT receiver over loopback")
    await discovery()
    print("PASS mDNS discovery on loopback")


if __name__ == "__main__":
    asyncio.run(main())
