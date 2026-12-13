# rfgwpico: 433 MHz -> MQTT gateway on a Pico W (RP2040)

Receives messages from the `../attiny/sensor` sensor via an SRX887 and sends them to MQTT,
including discovery for Home Assistant.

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
    picocom /dev/ttyACM0               # log output

The key is in `keys.h` (not in git) and must match `../attiny/sensor/main.c`;
create it with `cp keys.h.example keys.h` and fill in your key.
`make test` runs the decoder test on the host.

## MQTT (default topic `rfgwpico`)

- `rfgwpico/<id>`: sensor data as JSON
- `rfgwpico/status`: online/offline (retained)
- `rfgwpico/heartbeat`: `uptime`, `rssi`, `rx` (new messages), `frames`
  (all frames with a valid CRC including copies)

The `frames`/`rx` ratio shows how many copies of a message arrive on average (the sensor
sends `REPEATS` of them). It is useful when trying out antennas and placement. Completely
lost messages do not show in it; you can spot those by gaps in `counter`.

In Home Assistant the device is "RF sensor <id> (rfgwpico)". Its entities are separate
from those of `rfgw8266`, so both gateways can run at the same time. The LED blinks for
every received message.
