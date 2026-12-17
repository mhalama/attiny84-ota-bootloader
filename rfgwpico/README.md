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

## BLE: ATtiny84 chips

The CYW43439 of the Pico W also scans BLE, next to Wi-Fi, so it needs no extra hardware.
It receives the messages of the applications from `../bootloaderf24` (`blink_sleep`):
advertisements from address `C0:F2:4B:00:00:01`, manufacturer data `0xFFFF`. Chip IDs
start at `0x0100`; lower ones belong to the 433 MHz sensors.

- `'S'` + 16 B: **event**, Speck64/128 in CBC mode with the key `BLE_KEY` from `keys.h`
  (it must be the same as in `../bootloaderf24/blink_sleep/keys.h`). It carries a counter,
  the chip ID, the event, the supply voltage and the number of wake-ups. A wrong key or
  any changed bit is rejected, so is a counter that is not newer than the last one seen
  (`ble_bad` in the heartbeat). The counter table lives in RAM: after a restart of the gateway
  the first message of each chip is accepted again.
- `'L'`, chip ID, up to 14 characters: **log**, not authenticated, for debugging.

The chip sends an event several times until it is acknowledged; the copies are dropped
(`ble_msg.c`, tested by `make test` together with the encoder of the chip).

**Acknowledgement.** For every valid event, a copy included, the gateway advertises for 150 ms
(on channel 37, the only one the chip listens on) a frame with index `0xFFFC`: chip ID, flags,
the counter of the event and a Speck tag with `BLE_KEY` (`ble_tx.c`; the format is in
`../../bootloaderf24/blink_sleep/event.h`). The first acknowledgement lets the chip sleep.
`make test` checks it with the chip's own code and the receiver of its bootloader. If two chips
send at the same moment the later acknowledgement wins and the other chip repeats.
`ble_tx_stay_awake(id, true)` (id 0xFFFF = all) sets the flag that keeps the chip awake and
listening for 15 s; nothing calls it yet.

`ble_scan.c` (target `ble_scan`) is a stand-alone experiment that prints what the Pico hears and
every minute how many messages it missed. Measured at close range (RSSI about -33 dBm) with
Wi-Fi up: 96 % of the wake-ups heard before the events got 4 of 6 slots; after that 30 of
30 events and 25 of 30 logs.

## MQTT (default topic `rfgwpico`)

- `rfgwpico/<id>`: sensor data as JSON
- `rfgwpico/ble/<id>`: event of a BLE chip, `{"counter":7,"event":4,"wakes":8,"vbat":3.26,"rssi":-34}`;
  the ID is 4 hex digits (`rfgwpico/ble/0100`); `event`: 4 = timer, 128 = reset
- `rfgwpico/ble/<id>/log`: its log message, `{"text":"wake 7","rssi":-62}` (not authenticated)
- `rfgwpico/status`: online/offline (retained)
- `rfgwpico/heartbeat`: `uptime`, `rssi`, `rx` (new messages), `frames`
  (all frames with a valid CRC including copies); `ble` and `ble_frames` are the same for
  the BLE chips, `ble_bad` counts rejected events

The `frames`/`rx` ratio shows how many copies of a message arrive on average (the sensor
sends `REPEATS` of them). It is useful when trying out antennas and placement. Completely
lost messages do not show in it; you can spot those by gaps in `counter`.

In Home Assistant the device is "RF sensor <id> (rfgwpico)"; a BLE chip appears as
"BLE chip <id> (rfgwpico)" with the battery voltage, signal and wake-up count. Its entities are separate
from those of `rfgw8266`, so both gateways can run at the same time. The LED blinks for
every received message.
