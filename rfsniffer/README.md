# rfsniffer: 433 MHz sniffer on a Pico W (RP2040)

Listens on 433 MHz with an SRX887, prints every transmission it finds to the USB console
and sends it to MQTT as the device `sniffer`, including discovery for Home Assistant.

## SRX887 wiring

| SRX887 | Pico W                 |
|--------|------------------------|
| 1 ANT  | wire about 17.3 cm     |
| 2 GND  | GND                    |
| 3 VCC  | 3V3(OUT), pin 36       |
| 4 CS   | GND (low = enabled)    |
| 5 DATA | GP15, pin 20           |
| 6 GND  | GND                    |

The Pico pins are not 5 V tolerant, so power the module from 3V3.

## Configuration and upload

    cp wifi.cmake.example wifi.cmake   # fill in Wi-Fi and MQTT
    make flash
    picocom /dev/ttyACM0               # found communication
    make test                          # detector tests on the PC

## What is detected

Only OOK/ASK modulation can be received (not FSK or LoRa).

| `proto`     | Coding                                  | Typical transmitter                    |
|-------------|-----------------------------------------|----------------------------------------|
| `pwm`       | bit given by the width of the pulse     | remotes and sockets (EV1527, PT2262)   |
| `ppm`       | constant pulse, bit given by the pause  | weather sensors                        |
| `raw`       | two pulse widths, unknown coding        | anything else                          |
| `radiohead` | RH_ASK 2000 bps with a valid CRC        | `../attiny/sensor`, Arduino RadioHead  |

`data` is the bits as received, MSB first, in hex. PT2262 tri-state symbols show as pairs
of bits. The payload of the `../attiny/sensor` messages stays encrypted.

The receiver puts out random noise when nothing transmits, so:

- except for `radiohead`, a signal is reported only if it arrives at least twice,
- copies less than 300 ms apart are one event, `repeats` counts them; a continuous
  transmission is reported every 2 s,
- frames have at least 12 bits and end with a pause of 3.5 ms or more.

Signals outside these limits are not reported. The limits are at the top of `detect.h`.

Console output looks like this:

    433: [125 s] pwm 24 bit 0x5A3C91 x8, pulses 348/1054 us, gap 10850 us

## MQTT (default topic `sniffer`)

- `sniffer/rx`: one JSON per event, e.g.
  `{"proto":"pwm","repeats":8,"bits":24,"data":"5A3C91","short_us":348,"long_us":1054,"gap_us":10850}`.
  `radiohead` has `to`, `from`, `id`, `flags` and `data` (payload); `raw` has `pulses` and
  `timings` (first 64 widths in us, starting with a high pulse).
- `sniffer/status`: online/offline (retained)
- `sniffer/heartbeat`: `uptime`, `rssi`, `rx` (reported events), `noise` (rejected frames)

In Home Assistant the device is "sniffer" with the entities Last reception (all JSON
fields as attributes), Receptions and Wi-Fi signal. The LED blinks for every event.
