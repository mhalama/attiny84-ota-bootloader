"""Speck, events and acknowledgements of bootloader/crypto.c on the PC."""
import ctypes as C
import pathlib
import subprocess
import tempfile
import unittest

BOOT = pathlib.Path(__file__).resolve().parent.parent / "bootloader"
M = 0xFFFFFFFF
KEY = [0x03020100, 0x0B0A0908, 0x13121110, 0x1B1A1918]   # Speck64/128 paper
U32x4 = C.c_uint32 * 4


def ror(v, n): return ((v >> n) | (v << (32 - n))) & M
def rol(v, n): return ((v << n) | (v >> (32 - n))) & M


def speck(key, x, y):
    k, l = key[0], list(key[1:])
    for i in range(27):
        x = ((ror(x, 8) + y) & M) ^ k
        y = rol(y, 3) ^ x
        l.append(((k + ror(l[i], 8)) & M) ^ i)
        k = rol(k, 3) ^ l[-1]
    return x, y


def words(*w): return b"".join(v.to_bytes(4, "little") for v in w)


def setUpModule():
    global lib, tmp
    tmp = tempfile.TemporaryDirectory()
    so = pathlib.Path(tmp.name) / "crypto.so"
    subprocess.run(["gcc", "-shared", "-fPIC", "-Wall", "-Werror", "-I", str(BOOT), "-o", str(so),
                    str(BOOT / "crypto.c")], check=True)
    lib = C.CDLL(str(so))
    lib.ack_check.restype = C.c_int16
    lib.ack_check.argtypes = [U32x4, C.c_char_p, C.c_uint16, C.c_uint32]


def tearDownModule():
    tmp.cleanup()


class Crypto(unittest.TestCase):
    def test_speck_paper_vector(self):
        x, y = C.c_uint32(0x3B726574), C.c_uint32(0x7475432D)
        lib.speck_encrypt(U32x4(*KEY), C.byref(x), C.byref(y))
        self.assertEqual((x.value, y.value), (0x8C6FA548, 0x454E028B))
        self.assertEqual(speck(KEY, 0x3B726574, 0x7475432D), (0x8C6FA548, 0x454E028B))

    def test_event(self):
        out = (C.c_uint8 * 16)()
        lib.event_build(U32x4(*KEY), C.c_uint32(70000), C.c_uint16(0x0101), C.c_uint8(0x04),
                        C.c_uint8(160), C.c_uint16(7), out)
        x1, y1 = 70000, 0x0101 | 0x04 << 16 | 160 << 24
        c1 = speck(KEY, x1, y1)
        c2 = speck(KEY, 7 ^ c1[0], (0xB1E5A55A ^ x1 ^ y1) ^ c1[1])
        self.assertEqual(bytes(out), words(*c1, *c2))

    def frame(self, data, index=0xFFFC):
        return bytes(12) + index.to_bytes(2, "little") + data + bytes(2)

    def ack(self, counter, device=0x0101, flags=1):
        out = (C.c_uint8 * 16)()
        lib.ack_build(U32x4(*KEY), C.c_uint32(counter), C.c_uint16(device), C.c_uint8(flags), out)
        return bytes(out)

    def test_ack_roundtrip(self):
        data = self.ack(123456, flags=0x01)
        x1, y1 = 123456, 0x0101 | 1 << 16
        c1 = speck(KEY, x1, y1)
        c2 = speck(KEY, 0xA5C0DE1B ^ c1[0], (x1 ^ y1) ^ c1[1])
        self.assertEqual(data, bytes([1, 1, 1, 0]) + words(x1, *c2))
        check = lambda f, dev=0x0101, ctr=123456, key=KEY: lib.ack_check(U32x4(*key), f, dev, ctr)
        self.assertEqual(check(self.frame(data)), 1)
        self.assertEqual(check(self.frame(self.ack(5, flags=0)), ctr=5), 0)
        self.assertEqual(check(self.frame(data), ctr=123457), -1)           # another event
        self.assertEqual(check(self.frame(data), dev=0x0102), -1)           # another chip
        self.assertEqual(check(self.frame(data, 0xFFFD)), -1)               # not an ack
        self.assertEqual(check(self.frame(data), key=[1, 2, 3, 4]), -1)     # another key
        for i in range(16):                                                 # any changed bit
            for bit in range(8):
                bad = bytearray(data)
                bad[i] ^= 1 << bit
                self.assertEqual(check(self.frame(bytes(bad))), -1, (i, bit))


if __name__ == "__main__":
    unittest.main()
