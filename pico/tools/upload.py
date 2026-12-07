#!/usr/bin/env python3
"""Nahraje firmware do ATtiny84 přes Pico 2 W:  upload.py HOST firmware.hex|.bin [-p PORT]"""
import argparse, socket, struct, sys, zlib

ERR = {1: "špatná hlavička", 2: "špatná velikost obrazu", 3: "CRC nesouhlasí",
       4: "Pico je zaneprázdněné", 5: "vypršel čas příjmu", 6: "obraz nezačíná rjmp",
       17: "bootloader neodpovídá (ATtiny nevstoupil do bootloaderu, zkus reset)",
       18: "přerušené rádiové spojení", 20: "obraz se nevejde / je neplatný"}
TARGET = {1: "neznámý příkaz", 2: "špatný argument", 3: "chybí ENTER", 4: "neúplný buffer",
          5: "zápis do flash neověřen", 6: "nízké napětí baterie", 7: "stránka 0 nezačíná rjmp",
          8: "COMMIT bez zápisu stránky 0", 255: "aplikace po COMMIT není platná"}

def load(path):
    if not path.lower().endswith((".hex", ".ihx")):
        return open(path, "rb").read()
    mem, base = {}, 0
    for ln, line in enumerate(open(path), 1):
        line = line.strip()
        if not line: continue
        if line[0] != ":": sys.exit(f"{path}:{ln}: není Intel HEX")
        b = bytes.fromhex(line[1:])
        if sum(b) & 0xFF: sys.exit(f"{path}:{ln}: špatný kontrolní součet")
        n, addr, typ = b[0], (b[1] << 8) | b[2], b[3]
        if typ == 0:
            for i in range(n): mem[base + addr + i] = b[4 + i]
        elif typ == 2: base = ((b[4] << 8) | b[5]) << 4
        elif typ == 4: base = ((b[4] << 8) | b[5]) << 16
        elif typ == 1: break
    if not mem: sys.exit("prázdný HEX")
    img = bytearray(b"\xff" * (max(mem) + 1))
    for a, v in mem.items(): img[a] = v
    return bytes(img)

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("host"); ap.add_argument("firmware")
    ap.add_argument("-p", "--port", type=int, default=4243)
    a = ap.parse_args()
    img = load(a.firmware)
    print(f"{a.firmware}: {len(img)} B")
    s = socket.create_connection((a.host, a.port), timeout=10)
    s.sendall(b"BLU1" + struct.pack("<II", len(img), zlib.crc32(img)) + img)
    s.settimeout(30)
    buf = b""
    while True:
        while len(buf) < 3:
            d = s.recv(64)
            if not d: sys.exit("spojení zavřeno bez výsledku")
            buf += d
        t, x, y = chr(buf[0]), buf[1], buf[2]; buf = buf[3:]
        if t == "A": print("hlavička přijata, nahrávám...")
        elif t == "P": print(f"\r{x:3d} %", end="", flush=True)
        elif t == "D": print("\r100 % – hotovo, aplikace spuštěna"); return
        elif t == "E":
            msg = ERR.get(x, f"kód {x}")
            if x == 19: msg = "bootloader hlásí: " + TARGET.get(y, f"kód {y}")
            sys.exit(f"\nCHYBA: {msg}")

if __name__ == "__main__":
    main()
