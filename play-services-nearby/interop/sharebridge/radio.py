"""Windows Bluetooth Classic transport. Bytes stay on the RFCOMM link."""
import asyncio
import hashlib
import uuid
from winrt.windows.devices.bluetooth.rfcomm import (
    RfcommServiceId, RfcommDeviceService, RfcommServiceProvider)
from winrt.windows.devices.enumeration import DeviceInformation
from winrt.windows.networking.sockets import StreamSocket, StreamSocketListener, SocketProtectionLevel
from winrt.windows.storage.streams import DataReader, DataWriter, InputStreamOptions

# Google Nearby uses Java's nameUUIDFromBytes on the service ID.
SERVICE = RfcommServiceId.from_uuid(uuid.UUID(
    bytes=hashlib.md5(b"NearbySharing", usedforsecurity=False).digest(), version=3))
PROTECTION = SocketProtectionLevel.BLUETOOTH_ENCRYPTION_WITH_AUTHENTICATION


class Link:
    def __init__(self, sock):
        self.socket = sock
        self.source = DataReader(sock.input_stream)
        self.source.input_stream_options = InputStreamOptions.PARTIAL
        self.sink = DataWriter(sock.output_stream)
        self.lock = asyncio.Lock()
        self.pending = bytearray()
        self._eof = False
        self.error = None

    async def readexactly(self, size):
        buf = bytearray()
        while len(buf) < size:
            try:
                count = await self.source.load_async(min(32768, size-len(buf)))
            except OSError as err:
                self.error = err
                raise ConnectionError(str(err)) from err
            if not count:
                self._eof = True
                raise asyncio.IncompleteReadError(bytes(buf), size)
            chunk = bytearray(count)
            self.source.read_bytes(chunk)
            buf.extend(chunk)
        return bytes(buf)

    def exception(self):
        return self.error

    def write(self, data):
        self.pending.extend(data)

    async def drain(self):
        async with self.lock:
            while self.pending:
                chunk = bytes(self.pending[:16384])
                del self.pending[:len(chunk)]
                self.sink.write_bytes(chunk)
                if await self.sink.store_async() != len(chunk):
                    raise ConnectionError("Short RFCOMM write")

    def close(self):
        self.socket.close()

    async def wait_closed(self):
        pass


async def discover():
    selector = RfcommDeviceService.get_device_selector(SERVICE)
    return list(await DeviceInformation.find_all_async_aqs_filter(selector))


from winrt.windows.devices.bluetooth import BluetoothDevice, BluetoothCacheMode


async def paired():
    selector = BluetoothDevice.get_device_selector_from_pairing_state(True)
    return list(await DeviceInformation.find_all_async_aqs_filter(selector))


async def connect_paired(device):
    phone = await BluetoothDevice.from_id_async(device.id)
    if not phone:
        raise ConnectionError("Windows could not open the paired device.")
    try:
        print("Requesting Quick Share Bluetooth service directly...")
        result = await phone.get_rfcomm_services_for_id_with_cache_mode_async(
            SERVICE, BluetoothCacheMode.UNCACHED)
        if result.error.value:
            raise ConnectionError(f"Bluetooth service lookup failed: {result.error.name}")
        if not result.services:
            raise ConnectionError("Phone did not advertise Quick Share over Bluetooth Classic.")
        return await open_service(result.services[0])
    finally:
        phone.close()


async def connect(device):
    svc = await RfcommDeviceService.from_id_async(device.id)
    if not svc:
        raise ConnectionError("Service unavailable. Check Bluetooth pairing and permissions.")
    return await open_service(svc)


async def open_service(svc):
    sock = StreamSocket()
    try:
        await sock.connect_with_protection_level_async(
            svc.connection_host_name, svc.connection_service_name, PROTECTION)
        return Link(sock)
    except BaseException:
        sock.close()
        raise
    finally:
        svc.close()


async def listen(handler):
    loop = asyncio.get_running_loop()
    provider = await RfcommServiceProvider.create_async(SERVICE)
    if not provider:
        raise ConnectionError("No Bluetooth service provider available")
    listener = StreamSocketListener()
    def accepted(sender, args):
        sock = args.socket
        loop.call_soon_threadsafe(begin, sock)
    def begin(sock):
        stream = Link(sock)
        asyncio.create_task(handler(stream, stream))
    token = listener.add_connection_received(accepted)
    try:
        await listener.bind_service_name_with_protection_level_async(
            provider.service_id.as_string(), PROTECTION)
        provider.start_advertising(listener)
        print("RFCOMM ready. On the paired PC choose Bluetooth send.")
        try:
            await asyncio.Future()
        finally:
            provider.stop_advertising()
    finally:
        listener.remove_connection_received(token)
        listener.close()
