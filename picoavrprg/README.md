# picoavrprg

Network AVR ISP programmer for `avrdude` on a Raspberry Pi Pico 2 W.

```
 PC (avrdude) --Wi-Fi/TCP--> Pico 2 W --ISP/SPI--> AVR (ATtiny84/85)
```

| File | Contents |
|---|---|
| `main.c` | Wi-Fi and the programmer TCP server |
| `stk500.c/.h` | STK500v1 protocol (hardware independent) |
| `isp.h`, `isp_pico.c` | AVR ISP over the Pico SPI |
| `lwipopts.h` | lwIP configuration |

## Building and uploading the programmer

You need the Pico SDK (default path `~/pico/pico-sdk`, otherwise the
`PICO_SDK_PATH` variable) and `arm-none-eabi-gcc`.

```bash
cp wifi.cmake.example wifi.cmake     # fill in SSID and password; the file is not in git
make          # build -> build/picoavrprg.uf2
make flash    # uploads with picotool and starts it
```

Other targets: `make flash-uf2` (copy to the drive in BOOTSEL), `make reboot`, `make clean`.

The Wi-Fi password is stored in the resulting firmware, so do not give the `.uf2` to anyone.
The Pico 2 W connects only to a 2.4 GHz network, the code assumes WPA2-PSK.

The programmer prints its IP address to the USB serial port:

```bash
minicom -D /dev/ttyACM0 -b 115200
```

Do not use 1200 baud, it restarts the Pico into the bootloader.

## Wiring to the target chip

| Pico | Signal | ATtiny84 (DIP14) | ATtiny85 (DIP8) |
|---|---|---|---|
| GP19 | MOSI | PA6, pin 7 | PB0, pin 5 |
| GP16 | MISO | PA5, pin 8 | PB1, pin 6 |
| GP18 | SCK | PA4, pin 9 | PB2, pin 7 |
| GP17 | RESET | PB3, pin 4 | PB5, pin 1 |
| 3V3 | VCC | pin 1 | pin 8 |
| GND | GND | pin 14 | pin 4 |

**Power the target from 3V3.** The Pico pins are not meant for 5 V.

## Use with avrdude

```bash
avrdude -c stk500v1 -p t84 -P net:<ip>:4242                         # connection test
avrdude -c stk500v1 -p t84 -P net:<ip>:4242 -U flash:w:file.hex:i
```

- The SPI clock is 100 kHz (`ISP_SPI_HZ` in `isp_pico.c`). It must be lower than
  a quarter of the target clock.
- One client is served; it is disconnected after 30 s of inactivity.
- The LED is lit while a client is connected.
- Outside programming, the pins to the target are in high impedance.

**The server has no authentication.** Anyone who can reach port 4242 can both
read and overwrite the target. Use it only on a trusted network.
