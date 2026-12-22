"""Short-lived Nearby Fast Initiation beacon while browsing for a receiver."""
from winrt.windows.devices.bluetooth.advertisement import (
    BluetoothLEAdvertisementPublisher, BluetoothLEAdvertisementDataSection)
from winrt.windows.storage.streams import DataWriter


def make_publisher():
    # Nearby Fast Initiation v1, silent, no UWB or sender certificate.
    # Service Data AD type 0x16 encodes the 16-bit service ID little-endian.
    data = bytes.fromhex("2c fe fc 12 8e 04 42") + bytes(19)
    w = DataWriter()
    w.write_bytes(data)
    section = BluetoothLEAdvertisementDataSection(0x16, w.detach_buffer())
    publisher = BluetoothLEAdvertisementPublisher()
    publisher.advertisement.data_sections.append(section)
    return publisher
