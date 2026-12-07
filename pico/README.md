# Pico 2 W: programátor ATtiny84 přes Wi-Fi (ISP i nRF24L01+)

Pico 2 W má dva nezávislé TCP porty:

| Port | Účel | Klient |
|---|---|---|
| **4242** | AVR ISP (STK500v1), kabelem na ISP piny ATtiny | `avrdude -c stk500v1 -P net:<ip>:4242` |
| **4243** | nahrání přes nRF24L01+ do bootloaderu ATtiny84 | `tools/upload.py <ip> firmware.hex` |

ISP je převzatý z projektu `../prgavr` (`isp_pico.c`, `stk500.c`, `isp_server.c`). Přes nRF se
obraz nahrává protokolem z `../attiny/README.md`. Oba servery sdílejí Wi-Fi, takže je připojený
vždy jen jeden klient, druhý port odpoví „zaneprázdněno“. LED svítí, když je klient připojený. Rádiové parametry v `config.h` musí odpovídat `attiny/config.h`.

## Zapojení ISP (SPI0, jako v `../prgavr`)

| Pico | Signál | ATtiny84 |
|---|---|---|
| GP19 | MOSI | PA6, pin 7 |
| GP16 | MISO | PA5, pin 8 |
| GP18 | SCK | PA4, pin 9 |
| GP17 | RESET | PB3, pin 4 |
| 3V3, GND | napájení | pin 1, pin 14 |

Cíl napájej z 3V3. ISP piny jsou mimo programování ve vysoké impedanci.

## Zapojení nRF24L01+ (SPI1)

| nRF24L01+ | Pico 2 W |
|---|---|
| SCK | GP10 |
| MOSI | GP11 |
| MISO | GP12 |
| CSN | GP13 |
| CE | GP14 |
| VCC | 3V3(OUT), blokovací kondenzátor 10 µF+ u modulu |
| GND | GND |

## Překlad a flash

```sh
cp wifi.cmake.example wifi.cmake   # doplň SSID a heslo (soubor není v gitu), nebo make WIFI_SSID=.. WIFI_PASSWORD=..
make                               # build/attiny_flasher.uf2
make flash                         # picotool load -f -x (přepne Pico do BOOTSEL a spustí firmware)
make flash-uf2                     # bez picotool: kopie .uf2 na disk v BOOTSEL (MOUNT=/cesta)
```

`PICO_SDK_PATH` výchozí `~/pico/pico-sdk`. `make reboot` restartuje Pico, `make clean` smaže `build/`.

Po připojení vypíše IP adresu na USB sériový port (LED svítí, když je Wi-Fi připojená).

## Nahrání firmware přes nRF (port 4243)

```sh
tools/upload.py <ip-pico> firmware.hex      # nebo .bin (od adresy 0)
```

ATtiny musí být v bootloaderu: bez platné aplikace poslouchá každou ~1 s, s platnou
aplikací jen 250 ms po resetu. Pico proto posílá `ENTER` až 4 s (`BLP_ENTER_TIMEOUT_MS`),
při nahrávání nové verze tedy ATtiny resetujte (nebo aplikace sama skočí do bootloaderu).

## ISP přes avrdude (port 4242)

```sh
avrdude -c stk500v1 -p t84 -P net:<ip>:4242 -U flash:w:soubor.hex:i
# bootloader a fuse (SELFPRGEN, BOD) přes Pico:
make -C ../attiny flash fuses AVRDUDE_CONN="-c stk500v1 -P net:<ip>:4242"
```

SPI hodiny ISP jsou 100 kHz (`ISP_SPI_HZ` v `isp_pico.c`). **ISP server nemá žádné ověření**,
kdo se dostane na port 4242, cíl přečte i přepíše.

## TCP protokol nahrávání přes nRF (port 4243)

Klient pošle `"BLU1"`, `u32` velikost, `u32` CRC32 (zlib), obraz. Pico odpovídá
3bajtovými zprávami `[typ, a, b]`: `A` hlavička přijata, `P pct` průběh, `D` hotovo,
`E kód detail` chyba (viz `main.c`, `tools/upload.py`; 19 = chyba bootloaderu, detail je jeho kód).

## Šifrování rádiového protokolu

Paket mezi Pico a ATtiny je šifrovaný a ověřený Speckem. Klíč je v `../attiny/key.h`
(společný pro bootloader i Pico, výchozí je jen zástupný, změň ho a překlad obojího zopakuj).
TCP spojení po Wi-Fi šifrované není. `ctr` začíná na náhodné hodnotě z TRNG. Podrobnosti v
`../attiny/README.md`.

## Stav

Nahrání je kvůli Speck pomalejší (~10 ms zpracování paketu na ATtiny). Přeloženo (pico-sdk 2.3, `pico2_w`), **na hardwaru neotestováno**, stejně jako bootloader.
Wi-Fi režim `threadsafe_background` (jako v prgavr). Wi-Fi heslo se vkompiluje do firmware; nahrávání není zabezpečené, jen CRC (jen důvěryhodná síť).
