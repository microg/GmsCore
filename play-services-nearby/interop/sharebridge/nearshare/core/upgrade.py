"""Nearby Connections Wi-Fi LAN bandwidth upgrade over an existing paired link."""
import asyncio
import contextlib
import ipaddress
import ifaddr
from ..proto import offline_wire_formats_pb2 as ow

B = ow.BandwidthUpgradeNegotiationFrame
LAN = B.UpgradePathInfo.WIFI_LAN
BWU = ow.V1Frame.BANDWIDTH_UPGRADE_NEGOTIATION


def interface():
    choices = []
    for adapter in ifaddr.get_adapters():
        name = adapter.nice_name.lower()
        if "virtual" in name or not any(k in name for k in ("wi-fi","wifi","wireless","wlan","802.11")):
            continue
        for ip in adapter.ips:
            if ip.is_IPv4:
                addr = ipaddress.ip_interface(f"{ip.ip}/{ip.network_prefix}")
                if addr.ip.is_private and not addr.ip.is_loopback and not addr.ip.is_link_local:
                    choices.append(addr)
    if len(choices) != 1:
        raise ConnectionError("Need a single active private IPv4 Wi-Fi adapter.")
    return choices[0]


def control(event):
    f = ow.OfflineFrame(version=ow.OfflineFrame.V1)
    f.v1.type = BWU
    f.v1.bandwidth_upgrade_negotiation.event_type = event
    return f


async def plain_read(reader, expected):
    from .connection import read_frame
    f = ow.OfflineFrame.FromString(await read_frame(reader, 8192))
    b = f.v1.bandwidth_upgrade_negotiation
    if f.v1.type != BWU or b.event_type != expected:
        raise ConnectionError("Unexpected Wi-Fi introduction")
    return b


async def plain_write(writer, f):
    from .connection import write_frame
    write_frame(writer, f.SerializeToString())
    await writer.drain()


def allowed(net, ip):
    return (ip in net.network and ip not in (net.network.network_address,net.network.broadcast_address)
            and (ip != net.ip or net.ip.is_loopback))


async def join(c, info):
    """Respond to the authenticated peer's LAN offer on the same subnet."""
    dest = info.wifi_lan_socket
    endpoints = [(a.ip_address,a.port) for a in dest.address_candidates]
    if not endpoints:
        endpoints = [(dest.ip_address,dest.wifi_port)]
    for addr,port in endpoints[:8]:
        if len(addr)!=4 or not 1024 <= port <= 65535:
            continue
        ip = ipaddress.IPv4Address(addr)
        if not allowed(c.wifi,ip):
            continue
        try:
            reader, writer = await asyncio.wait_for(asyncio.open_connection(
                str(ip),port,local_addr=(str(c.wifi.ip),0)),5)
            break
        except OSError:
            continue
    else:
        raise ConnectionError("No reachable Wi-Fi endpoint on this subnet")
    try:
        intro = control(B.CLIENT_INTRODUCTION)
        intro.v1.bandwidth_upgrade_negotiation.client_introduction.endpoint_id = c.endpoint_id
        await plain_write(writer,intro)
        if info.supports_client_introduction_ack:
            await plain_read(reader,B.CLIENT_INTRODUCTION_ACK)
        await switch(c,reader,writer)
    finally:
        if c.writer is not writer:
            writer.close()


async def offer(c):
    """Advertise a one-session TCP listener over the existing encrypted link."""
    ready = asyncio.get_running_loop().create_future()
    async def client(reader,writer):
        try:
            ip = ipaddress.IPv4Address(writer.get_extra_info("peername")[0])
            if not allowed(c.wifi,ip):
                return
            intro = await asyncio.wait_for(plain_read(reader,B.CLIENT_INTRODUCTION),4)
            if intro.client_introduction.endpoint_id == c.remote_id and not ready.done():
                ready.set_result((reader,writer))
                return
        except Exception:
            pass
        writer.close()

    def incoming(reader,writer):
        task = asyncio.create_task(client(reader,writer))
        def cleanup(t):
            if not ready.done() or ready.cancelled() or ready.result()[1] is not writer:
                writer.close()
        task.add_done_callback(cleanup)

    server = await asyncio.start_server(incoming,str(c.wifi.ip),0)
    try:
        try:
            f = control(B.UPGRADE_PATH_AVAILABLE)
            info = f.v1.bandwidth_upgrade_negotiation.upgrade_path_info
            info.medium = LAN
            info.supports_client_introduction_ack = True
            info.wifi_lan_socket.ip_address = c.wifi.ip.packed
            info.wifi_lan_socket.wifi_port = server.sockets[0].getsockname()[1]
            info.wifi_lan_socket.address_candidates.add(
                ip_address=c.wifi.ip.packed,port=info.wifi_lan_socket.wifi_port)
            print("Offering Wi-Fi LAN to the sender...",flush=True)
            await c._send_encrypted(f)
            reader,writer = await ready
        finally:
            server.close()
        ack = control(B.CLIENT_INTRODUCTION_ACK)
        ack.v1.bandwidth_upgrade_negotiation.client_introduction_ack.SetInParent()
        await plain_write(writer,ack)
        await switch(c,reader,writer)
    finally:
        if not ready.done():
            ready.cancel()
        if not ready.cancelled() and ready.result()[1] is not c.writer:
            ready.result()[1].close()


async def switch(c,reader,writer):
    """Finish encrypted control traffic on the old channel before moving the cipher."""
    c.switching = True
    try:
        await c._send_encrypted(control(B.LAST_WRITE_TO_PRIOR_CHANNEL))
        for expected in (B.LAST_WRITE_TO_PRIOR_CHANNEL,B.SAFE_TO_CLOSE_PRIOR_CHANNEL):
            while True:
                f = await c._read_wire()
                if f.v1.type == ow.V1Frame.KEEP_ALIVE:
                    continue
                if f.v1.type == ow.V1Frame.PAYLOAD_TRANSFER and expected == B.LAST_WRITE_TO_PRIOR_CHANNEL:
                    pt = f.v1.payload_transfer
                    if pt.payload_header.type == ow.PayloadTransferFrame.PayloadHeader.FILE or len(c.pending_frames)>=16:
                        raise ConnectionError("Unexpected payload on prior channel")
                    c.pending_frames.append(f)
                    continue
                if f.v1.type != BWU or f.v1.bandwidth_upgrade_negotiation.event_type != expected:
                    raise ConnectionError("Peer did not confirm Wi-Fi handoff")
                break
            if expected == B.LAST_WRITE_TO_PRIOR_CHANNEL:
                await c._send_encrypted(control(B.SAFE_TO_CLOSE_PRIOR_CHANNEL))
        old = c.writer
        c.reader,c.writer = reader,writer
        c.upgraded = True
        bye = ow.OfflineFrame(version=ow.OfflineFrame.V1)
        bye.v1.type = ow.V1Frame.DISCONNECTION
        bye.v1.disconnection.SetInParent()
        with contextlib.suppress(Exception):
            await asyncio.wait_for(plain_write(old,bye),1)
        with contextlib.suppress(OSError):
            old.close()
        print("LAN channel active:",writer.get_extra_info("sockname"),"->",writer.get_extra_info("peername"),flush=True)
    finally:
        c.switching = False


async def wait_for_offer(c):
    request = control(B.UPGRADE_PATH_REQUEST)
    info = request.v1.bandwidth_upgrade_negotiation.upgrade_path_info
    info.medium = LAN
    info.upgrade_path_request.mediums.append(LAN)
    print("Requesting Wi-Fi LAN. No Bluetooth file fallback.",flush=True)
    await c._send_encrypted(request)
    while not c.upgraded:
        f = await c._read_wire()
        if f.v1.type == BWU:
            await handle(c,f.v1.bandwidth_upgrade_negotiation)
        elif f.v1.type == ow.V1Frame.KEEP_ALIVE and not f.v1.keep_alive.ack:
            f.v1.keep_alive.ack = True
            await c._send_encrypted(f)
        elif f.v1.type == ow.V1Frame.DISCONNECTION:
            raise ConnectionError("Phone closed the connection before upgrade")


async def handle(c,b):
    if b.event_type == B.UPGRADE_FAILURE:
        raise ConnectionError("Peer rejected the Wi-Fi upgrade")
    if b.event_type != B.UPGRADE_PATH_AVAILABLE:
        return
    info = b.upgrade_path_info
    if info.medium != LAN or not hasattr(c,"endpoint_id"):
        reject = control(B.UPGRADE_FAILURE)
        reject.v1.bandwidth_upgrade_negotiation.upgrade_path_info.CopyFrom(info)
        await c._send_encrypted(reject)
        return
    print("Received Wi-Fi LAN offer.",flush=True)
    await asyncio.wait_for(join(c,info),14)
