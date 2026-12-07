# prgavr

Síťový AVR ISP programátor na Raspberry Pi Pico 2 W a ukázkový firmware pro
ATtiny84, který posílá šifrovaná měření jako BLE beacon přes nRF24L01+.

```
 PC (avrdude) --Wi-Fi/TCP--> Pico 2 W --ISP/SPI--> ATtiny84 --SPI--> nRF24L01+ ))) BLE
```

| Adresář / soubor | Obsah |
|---|---|
| `main.c` | Wi-Fi a TCP server programátoru |
| `stk500.c/.h` | protokol STK500v1 (nezávislý na hardwaru) |
| `isp.h`, `isp_pico.c` | AVR ISP přes SPI Pico |
| `lwipopts.h` | konfigurace lwIP |
| [`avr/`](avr/README.md) | firmware pro ATtiny84 a nástroje přijímače |

## Překlad a nahrání programátoru

Potřebuješ Pico SDK (výchozí cesta `~/pico/pico-sdk`, jinak proměnná
`PICO_SDK_PATH`) a `arm-none-eabi-gcc`.

```bash
cp wifi.cmake.example wifi.cmake     # doplň SSID a heslo; soubor není v gitu
cmake -S . -B build
cmake --build build -j
picotool load -f -x build/helloworld.uf2
```

Heslo k Wi-Fi je uložené ve výsledném firmwaru, `.uf2` proto nikomu nepředávej.
Pico 2 W se připojuje jen k síti 2,4 GHz, kód předpokládá WPA2-PSK.

IP adresu vypisuje programátor na USB sériový port:

```bash
minicom -D /dev/ttyACM0 -b 115200
```

Rychlost 1200 baud nepoužívej, restartuje Pico do bootloaderu.

## Zapojení k cílovému čipu

| Pico | Signál | ATtiny84 (DIP14) | ATtiny85 (DIP8) |
|---|---|---|---|
| GP19 | MOSI | PA6, pin 7 | PB0, pin 5 |
| GP16 | MISO | PA5, pin 8 | PB1, pin 6 |
| GP18 | SCK | PA4, pin 9 | PB2, pin 7 |
| GP17 | RESET | PB3, pin 4 | PB5, pin 1 |
| 3V3 | VCC | pin 1 | pin 8 |
| GND | GND | pin 14 | pin 4 |

**Cíl napájej z 3V3.** Piny Pico nejsou určené pro 5 V.

## Použití s avrdude

```bash
avrdude -c stk500v1 -p t84 -P net:<ip>:4242                         # test spojení
avrdude -c stk500v1 -p t84 -P net:<ip>:4242 -U flash:w:soubor.hex:i
```

- SPI hodiny jsou 100 kHz (`ISP_SPI_HZ` v `isp_pico.c`). Musí být nižší než
  čtvrtina hodin cíle.
- Obsluhuje se jeden klient, po 30 s nečinnosti se odpojí.
- LED svítí, když je klient připojený.
- Mimo programování jsou piny k cíli ve vysoké impedanci.

**Server nemá žádné ověření.** Kdokoli, kdo se dostane na port 4242, může cíl
přečíst i přepsat. Používej jen v důvěryhodné síti.
