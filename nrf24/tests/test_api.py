"""Static checks of the jump table in the built AVR bootloader.

Run `make -C bootloader` first.
"""
import pathlib
import re
import subprocess
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
ELF = ROOT / "bootloader" / "bootloader.elf"
HEADER = ROOT / "bootloader" / "bootloader_api.h"
API_ADDR = 0x1FE0

# slot order is the public interface: append only
SLOTS = ["nrf24_init", "nrf24_receive", "nrf24_send", "nrf24_off",
         "ble_advertise", "ble_decode_frame", "ble_crc16_update",
         "ble_crc24", "ble_whiten", "ble_reverse_bits",
         "speck_encrypt", "event_build", "ack_build", "ack_check"]


def tool(*args):
    return subprocess.run(args, check=True, capture_output=True, text=True).stdout


@unittest.skipUnless(ELF.exists(), "run make in bootloader/ first")
class JumpTable(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.code = {}       # address -> (mnemonic, operands, target)
        cls.symbols = {}    # function name -> address
        for line in tool("avr-objdump", "-d", str(ELF)).splitlines():
            label = re.match(r"([0-9a-f]+) <(\w+)>:", line)
            if label:
                cls.symbols[label[2]] = int(label[1], 16)
            ins = re.match(r"\s*([0-9a-f]+):\t[0-9a-f ]+\t(\S+)\s*(.*)", line)
            if ins:
                target = re.search(r";\s+0x([0-9a-f]+)", ins[3])
                cls.code[int(ins[1], 16)] = (
                    ins[2], ins[3], int(target[1], 16) if target else None)

    def test_slots_jump_to_the_documented_functions(self):
        for slot, name in enumerate(SLOTS):
            mnemonic, _, target = self.code[API_ADDR + 2 * slot]
            self.assertEqual((mnemonic, target), ("rjmp", self.symbols[name]), name)
        for slot in range(len(SLOTS), 14):
            self.assertEqual(self.code[API_ADDR + 2 * slot][0], "ret")

    def test_device_id_and_version(self):
        table = ELF.with_suffix(".bin").read_bytes()[-32:]
        wanted = int((ELF.parent / ".device_id").read_text(), 0)
        self.assertEqual(int.from_bytes(table[28:30], "little"), wanted)
        self.assertEqual(table[30:], bytes([0x03, 0xB1]))

    def test_header_matches(self):
        text = HEADER.read_text()
        self.assertIn(f"0x{API_ADDR:04X}u", text)
        makefile = (HEADER.parent / "Makefile").read_text()
        boot_start = re.search(r"^BOOT_START = (0x\w+)", makefile, re.M)[1]
        self.assertIn(f"BL_BOOT_START   {boot_start}u", text)
        found = re.findall(r"#define bl_(\w+)\s+BL_FN\(.*?, (\d+)\)\n", text, re.S)
        self.assertEqual([("bl_" + n, int(s)) for n, s in found],
                         [("bl_" + n, i) for i, n in enumerate(SLOTS)])

    def test_exported_code_needs_no_static_ram(self):
        sizes = tool("avr-size", "-A", str(ELF))
        self.assertNotRegex(sizes, r"\.data\s+[1-9]")
        seen, todo = set(), [self.symbols[name] for name in SLOTS]
        while todo:                      # follow every path from the entry points
            address = todo.pop()
            if address in seen:
                continue
            seen.add(address)
            mnemonic, operands, target = self.code[address]
            self.assertNotIn(mnemonic, ("lds", "sts", "icall", "ijmp"), hex(address))
            size = 4 if mnemonic in ("jmp", "call") else 2
            if mnemonic in ("ret", "reti"):
                continue
            if mnemonic in ("rjmp", "jmp"):
                todo.append(target)
                continue
            if target is not None and (mnemonic.startswith("br") or "call" in mnemonic):
                todo.append(target)
            todo.append(address + size)
            if mnemonic in ("sbrc", "sbrs", "sbic", "sbis", "cpse"):
                todo.append(address + 4)
        self.assertNotIn(self.symbols["main"], seen)
        self.assertGreater(len(seen), 200)


if __name__ == "__main__":
    unittest.main()
