"""Host tests: the real bootloader C code against the reference in protocol.py.

Run:  python3 -m unittest discover -s tests -v
"""
import ctypes as C
import pathlib
import random
import subprocess
import tempfile
import unittest

import nrf24.tests.protocol as P

HERE = pathlib.Path(__file__).resolve().parent
BOOT = HERE.parent / "bootloader"
RX_FN = C.CFUNCTYPE(C.c_uint8, C.c_long, C.POINTER(C.c_uint8))
TX_FN = C.CFUNCTYPE(None, C.c_long, C.c_uint8, C.POINTER(C.c_uint8), C.c_uint8)
EXIT_APP, EXIT_DEADLINE, EXIT_POWER_LOSS = 1, 2, 3
F_CPU = 1000000
TICK_HZ = F_CPU // 1024  # Timer1; one simulated radio poll per tick
ADV_TICKS = TICK_HZ // 10  # ~100 ms between advertisements
SECOND = TICK_HZ


def setUpModule():
    global lib, flash, tmp
    tmp = tempfile.TemporaryDirectory()
    so = pathlib.Path(tmp.name) / "boot.so"
    subprocess.run(
        ["gcc", "-shared", "-fPIC", "-Wall", "-Werror", "-std=gnu11",
         "-I", str(HERE / "mock"), "-I", str(BOOT), "-D__uint24=uint32_t",
         f"-DBOOT_START={P.BOOT_START}u", f"-DF_CPU={F_CPU}UL", "-Dmain=boot_main", "-o", str(so),
         str(BOOT / "main.c"), str(BOOT / "ble.c"), str(BOOT / "flash.c"),
         str(HERE / "mock" / "mock.c")],
        check=True)
    lib = C.CDLL(str(so))
    lib.mock_run.argtypes = [C.c_long, C.c_long, RX_FN, TX_FN]
    flash = (C.c_uint8 * 8192).in_dll(lib, "mock_flash")


def tearDownModule():
    tmp.cleanup()


def chip_erase():
    C.memset(flash, 0xFF, 8192)
    C.c_int.in_dll(lib, "mock_violations").value = 0


def word(addr):
    return flash[addr] | flash[addr + 1] << 8


class Phone:
    """Stop-and-wait sender with optional packet loss."""

    def __init__(self, frames, loss=0.0, seed=1, start=100):
        self.frames = frames
        self.position = 0
        self.loss = loss
        self.random = random.Random(seed)
        self.next_adv = start
        self.acks = []
        self.channels = set()
        self.result = None

    def rx(self, now, buf):
        if self.position >= len(self.frames) or now < self.next_adv:
            return 0
        self.next_adv = now + ADV_TICKS + self.random.randrange(ADV_TICKS // 10)
        if self.random.random() < self.loss:
            return 0
        raw = P.nrf_receive(P.phone_pdu(self.frames[self.position]))
        C.memmove(buf, raw, 32)
        return 1

    def tx(self, now, rf_ch, data, length):
        channel = {v: k for k, v in P.NRF_CHANNEL.items()}[rf_ch]
        index = P.decode_ack(bytes(data[:length]), channel)
        assert index is not None, "device sent a malformed ACK"
        if self.random.random() < self.loss:
            return
        self.acks.append((now, index))
        self.channels.add(channel)
        if self.position >= len(self.frames):
            return
        wanted = self.frames[self.position]
        if index == wanted[0] | wanted[1] << 8:
            self.position += 1
        elif wanted[:2] == b"\xff\xff" and index == P.IDX_ERROR:
            self.result = "error"
            self.position = len(self.frames)

    def boot(self, ticks=600 * SECOND, ops=-1):
        return lib.mock_run(ticks, ops, RX_FN(self.rx), TX_FN(self.tx))


class Base(unittest.TestCase):
    def setUp(self):
        chip_erase()

    def assert_installed(self, image):
        boot_rjmp = 0xC000 | (P.BOOT_START // 2 - 1)
        self.assertEqual(word(0), boot_rjmp)
        self.assertEqual(bytes(flash[2:len(image)]), image[2:])
        original = ((image[0] | image[1] << 8) & 0xFFF) + 1
        trampoline = word(P.APP_MAX)
        self.assertEqual(trampoline & 0xF000, 0xC000)
        self.assertEqual((P.APP_MAX // 2 + 1 + (trampoline & 0xFFF)) % 4096, original)
        self.assertEqual(C.c_int.in_dll(lib, "mock_violations").value, 0)

    def upload(self, image, **kw):
        phone = Phone(P.firmware_frames(image), **kw)
        self.assertEqual(phone.boot(), EXIT_APP)
        return phone


class Encoding(unittest.TestCase):
    def test_known_crc16(self):
        self.assertEqual(P.crc16(b"123456789"), 0x29B1)

    def test_c_whitening_and_crc24_match_specification(self):
        rng = random.Random(7)
        for channel in (37, 38, 39):
            for length in (1, 14, 17, 32):
                data = rng.randbytes(length)
                buf = C.create_string_buffer(data, length)
                lib.ble_whiten(buf, length, channel)
                self.assertEqual(buf.raw, P.whiten(data, channel))
                out = C.create_string_buffer(3)
                lib.ble_crc24(data, length, out)
                self.assertEqual(out.raw, P.crc24(data))

    def test_c_decodes_exactly_what_the_phone_sends(self):
        for frame in P.firmware_frames(P.test_image(100)):
            pdu = P.phone_pdu(frame)
            self.assertEqual(len(pdu), 35)              # 32 received + 3 CRC
            buf = C.create_string_buffer(P.nrf_receive(pdu), 32)
            self.assertEqual(lib.ble_decode_frame(buf), 1)
            self.assertEqual(buf.raw[12:32], frame)

    def test_c_early_reject_byte_matches_the_frame_length(self):
        frame = P.firmware_frames(P.test_image(32))[0]
        self.assertEqual(P.nrf_receive(P.phone_pdu(frame))[1], 0x33)

    def test_c_rejects_corruption(self):
        raw = bytearray(P.nrf_receive(P.phone_pdu(P.firmware_frames(P.test_image(32))[0])))
        for position in range(10, 32):
            bad = bytearray(raw)
            bad[position] ^= 0x10
            self.assertEqual(lib.ble_decode_frame(C.create_string_buffer(bytes(bad), 32)), 0)

    def test_c_ack_is_accepted_on_all_channels(self):
        for channel in (37, 38, 39):
            for index in (0, 1, 387, P.IDX_ERROR, P.IDX_FINAL):
                out = C.create_string_buffer(32)
                length = lib.ble_build_adv(out, P.le16(index), 2, channel)
                self.assertEqual(P.decode_ack(out.raw[:length], channel), index)

    def test_c_advertisement_of_any_length(self):
        for length in range(18):
            data = bytes(range(1, length + 1))
            out = C.create_string_buffer(32)
            total = lib.ble_build_adv(out, data, length, 38)
            self.assertEqual(total, 15 + length)
            packet = P.whiten(P.reverse_bits(out.raw[:total]), 38)
            pdu = packet[:-3]
            self.assertEqual(packet[-3:], P.crc24(pdu))
            self.assertEqual(pdu[1], len(pdu) - 2)
            self.assertEqual(pdu[8:], bytes([3 + length, 0xFF, 0xFF, 0xFF]) + data)

    def test_vectors_are_current(self):
        self.assertEqual((HERE / "vectors.txt").read_text(), P.vectors())


class Upload(Base):
    def test_sizes_up_to_the_maximum(self):
        for size in (2, 16, 17, 64, 82, 1000, P.APP_MAX - 1, P.APP_MAX):
            with self.subTest(size=size):
                chip_erase()
                phone = self.upload(P.test_image(size))
                self.assert_installed(P.test_image(size))
                self.assertEqual(phone.acks[-1][1], P.IDX_FINAL)
                self.assertEqual(phone.channels, {37, 38, 39})

    def test_blink(self):
        image = (HERE.parent / "blink" / "blink.bin")
        if not image.exists():
            self.skipTest("run make in blink/ first")
        self.upload(image.read_bytes())
        self.assert_installed(image.read_bytes())

    def test_lossy_link(self):
        for seed in range(5):
            with self.subTest(seed=seed):
                chip_erase()
                image = P.test_image(700)
                self.upload(image, loss=0.5, seed=seed)
                self.assert_installed(image)

    def test_replace_existing_application(self):
        self.upload(P.test_image(3000))
        self.upload(bytes([0x20, 0xC0]) + bytes(98))
        self.assert_installed(bytes([0x20, 0xC0]) + bytes(98))
        self.assertEqual(set(flash[128:P.APP_MAX]), {0xFF})

    def test_restart_after_abandoned_upload(self):
        frames = P.firmware_frames(P.test_image(2000))
        phone = Phone(frames[:20])
        self.assertEqual(phone.boot(ticks=60 * SECOND), EXIT_DEADLINE)
        image = bytes([0x20, 0xC0]) + bytes(range(100))
        second = Phone(P.firmware_frames(image))
        self.assertEqual(second.boot(), EXIT_APP)
        self.assert_installed(image)

    def test_wrong_firmware_crc_is_reported_and_not_started(self):
        frames = P.firmware_frames(P.test_image(200))
        bad = P.le16(200) + P.le16(P.crc16(P.test_image(200)) ^ 1)
        frames[-1] = P.manufacturer_payload(P.IDX_FINAL, bad.ljust(16, b"\xff"))
        phone = Phone(frames)
        self.assertEqual(phone.boot(ticks=60 * SECOND), EXIT_DEADLINE)
        self.assertEqual(phone.result, "error")
        self.assertEqual(word(P.APP_MAX), 0xFFFF)

    def test_image_without_reset_rjmp_erases_nothing(self):
        self.upload(P.test_image(200))
        before = bytes(flash)
        phone = Phone(P.firmware_frames(b"\x00\x00" + bytes(30)))
        phone.boot(ticks=10 * SECOND)
        self.assertEqual(bytes(flash), before)


class Boot(Base):
    def test_no_application_waits_forever(self):
        self.assertEqual(Phone([]).boot(ticks=60 * SECOND), EXIT_DEADLINE)

    def test_boot_command_is_not_the_bootloaders_business(self):
        # it is for the running application: no ACK, no flash access, no delay
        phone = Phone([P.boot_command(1)])
        self.upload(P.test_image(100))
        before = bytes(flash)
        self.assertEqual(phone.boot(), EXIT_APP)
        self.assertEqual(phone.acks, [])
        self.assertEqual(bytes(flash), before)
        self.assertAlmostEqual(lib.mock_now() / TICK_HZ, 3.0, delta=0.05)

    def test_application_starts_after_three_seconds(self):
        self.upload(P.test_image(100))
        self.assertEqual(Phone([]).boot(), EXIT_APP)
        self.assertAlmostEqual(lib.mock_now() / TICK_HZ, 3.0, delta=0.05)

    def test_power_loss_at_any_flash_operation_is_recoverable(self):
        old, new = P.test_image(1500), bytes([0x20, 0xC0]) + bytes(range(200))
        self.upload(old)
        snapshot = bytes(flash)
        frames = P.firmware_frames(new)
        for ops in range(0, 200):
            C.memmove(flash, snapshot, 8192)
            if Phone(frames).boot(ops=ops) != EXIT_POWER_LOSS:
                break
            untouched = bytes(flash) == snapshot
            if not untouched:
                self.assertEqual(word(P.APP_MAX), 0xFFFF, ops)
                # reset either jumps to the bootloader or slides into it
                if word(0) != (0xC000 | (P.BOOT_START // 2 - 1)):
                    self.assertEqual(set(flash[:P.BOOT_START]), {0xFF}, ops)
            phone = Phone(frames)
            self.assertEqual(phone.boot(), EXIT_APP, ops)
            self.assert_installed(new)
        self.assertGreater(ops, P.APP_MAX // 64)   # at least one flash operation per page


if __name__ == "__main__":
    unittest.main()
