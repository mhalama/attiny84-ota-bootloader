"""Reference model of the phone side and of the BLE link layer.

The whitening and CRC24 here follow the bit-position description in the
Bluetooth Core Specification (Vol 6, Part B, 3.1 and 3.2) literally, so they are
independent of the optimised C code in bootloader/ble.c.
"""

MAGIC = 0xFFFF
IDX_FINAL = 0xFFFF
IDX_ERROR = 0xFFFE
IDX_BOOT = 0xFFFD
ACCESS_ADDRESS = 0x8E89BED6
DEVICE_MAC = bytes([0x01, 0x00, 0x00, 0x4B, 0xF2, 0xC0])   # on-air order
PHONE_MAC = bytes([0x11, 0x22, 0x33, 0x44, 0x55, 0x66])
BOOT_START = 0x1380
APP_MAX = BOOT_START - 2
NRF_CHANNEL = {37: 2, 38: 26, 39: 80}


def crc16(data, crc=0xFFFF):
    for byte in data:
        crc ^= byte << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x1021 if crc & 0x8000 else crc << 1) & 0xFFFF
    return crc


def le16(value):
    return bytes([value & 0xFF, value >> 8])


def manufacturer_payload(index, data):
    """What the app passes to addManufacturerData(MAGIC, ...): 20 bytes."""
    assert len(data) == 16
    body = le16(index) + data
    return body + le16(crc16(le16(MAGIC) + body))


def firmware_frames(image):
    frames = []
    for index in range((len(image) + 15) // 16):
        block = image[index * 16:index * 16 + 16].ljust(16, b"\xff")
        frames.append(manufacturer_payload(index, block))
    final = le16(len(image)) + le16(crc16(image))
    frames.append(manufacturer_payload(IDX_FINAL, final.ljust(16, b"\xff")))
    return frames


def boot_command(device_id):
    return manufacturer_payload(IDX_BOOT, (le16(device_id) + b"BOOT").ljust(16, b"\xff"))


def bits_lsb_first(data):
    return [(byte >> i) & 1 for byte in data for i in range(8)]


def pack_lsb_first(bits):
    return bytes(sum(b << i for i, b in enumerate(bits[n:n + 8]))
                 for n in range(0, len(bits), 8))


def whiten(data, channel):
    reg = [1] + [(channel >> (5 - i)) & 1 for i in range(6)]   # positions 0..6
    out = []
    for bit in bits_lsb_first(data):
        top = reg[6]
        out.append(bit ^ top)
        reg = [top, reg[0], reg[1], reg[2], reg[3] ^ top, reg[4], reg[5]]
    return pack_lsb_first(out)


def crc24(pdu):
    reg = [(0x555555 >> i) & 1 for i in range(24)]             # positions 0..23
    for bit in bits_lsb_first(pdu):
        fb = reg[23] ^ bit
        reg = [fb] + reg[:23]
        for tap in (1, 3, 4, 6, 9, 10):
            reg[tap] ^= fb
    return pack_lsb_first(reg[::-1])                           # position 23 first


def reverse_bits(data):
    return bytes(int(f"{b:08b}"[::-1], 2) for b in data)


def phone_pdu(payload):
    """ADV_NONCONN_IND as the phone's controller builds it, plus CRC."""
    ad = bytes([len(payload) + 3, 0xFF]) + le16(MAGIC) + payload
    body = PHONE_MAC + ad
    pdu = bytes([0x42, len(body)]) + body
    return pdu + crc24(pdu)


def nrf_receive(pdu_with_crc):
    """The 32 bytes the nRF24 delivers for that packet on channel 37."""
    return reverse_bits(whiten(pdu_with_crc, 37))[:32].ljust(32, b"\x00")


def decode_ack(raw, channel):
    """Returns the acknowledged index, or None if a phone would drop it."""
    packet = whiten(reverse_bits(raw), channel)
    pdu, crc = packet[:-3], packet[-3:]
    if crc != crc24(pdu) or pdu[0] != 0x42 or pdu[1] != len(pdu) - 2:
        return None
    if pdu[2:8] != DEVICE_MAC or pdu[8:12] != bytes([5, 0xFF]) + le16(MAGIC):
        return None
    return pdu[12] | pdu[13] << 8


def test_image(size):
    """Deterministic "application": rjmp reset vector followed by a pattern."""
    return bytes([0x10, 0xC0]) + bytes((i * 7 + 3) & 0xFF for i in range(2, size))


def vectors():
    """Golden bytes shared with the Kotlin unit test."""
    image = test_image(40)
    lines = ["image " + image.hex()]
    lines += [f"frame{i} {f.hex()}" for i, f in enumerate(firmware_frames(image))]
    lines.append("boot1234 " + boot_command(0x1234).hex())
    lines.append("crc16check %04x" % crc16(b"123456789"))
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    import pathlib
    pathlib.Path(__file__).with_name("vectors.txt").write_text(vectors())
