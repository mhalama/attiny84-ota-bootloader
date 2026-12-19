                       +-\/-+
                 VCC  1|    |14  GND
          STX882 PB0  2|    |13  PA0
             LED PB1  3|    |12  PA1
           RESET PB3  4|    |11  PA2
          IR PRG PB2  5|    |10  PA3 AM2302
             PIR PA7  6|    |9   PA4 SCK
            MOSI PA6  7|    |8   PA5 MISO
                       +----+

## Inputs and messages

| Pin | Function |
|---|---|
| PA7 | PIR (wakes on every change) |
| PA2 | digital input with internal pull-up (e.g. a contact to GND), wakes on change |
| PA3 | DHT22 DATA, **external 4.7–10 kΩ pull-up to VCC** |
| PB2 | IR receiver for uploading through the bootloader |

## Uploading over IR

The first upload goes through the programmer (`make fuses`, `make flash`, which
uploads both the application and the bootloader), later ones through the phone
(`make send`).

A change on PB2 wakes the sensor, which then listens for about 0.5 s to see
whether it is the launch message. If so, it starts the bootloader, otherwise it
goes back to sleep. It can miss the launch message while measuring or
transmitting; in that case just repeat `make send`.

- Interference on IR (remote controls, sunlight, fluorescent lamps) wakes the
  sensor and increases consumption.
- If no program arrives after the launch message, the bootloader waits without
  sleeping and drains the battery until reset.

- A change of PIR or PA2 is sent only after a 50 ms debounce (`DEBOUNCE_MS`).
- Temperature/humidity is measured about once a minute (watchdog 4 s × 15; the
  WDT oscillator is only accurate to ±10 %); after startup it is measured right
  away.
- Battery voltage (VCC) is measured before every transmission with the internal
  1.1 V reference, without external parts, in 20 mV steps. The reference is
  accurate to ±10 %; calibrate it with the `BANDGAP_MV` constant (`vbat.h`).
  Only the chip VCC is measured, so the battery must power the ATtiny directly
  (not through a regulator).
- Every packet contains the state of **all** inputs, temperature, humidity and
  voltage, regardless of what triggered it. The format is in `proto.h`; `event`
  gives the cause (PIR, DIN, timer, startup), `status` the PIR/DIN state and
  temperature validity.
- The DHT22 is on PA3, so it does not collide with the programmer pins (PA4–PA6).
- The DHT22 is powered permanently (draws tens of µA), so the sleep current is
  higher than that of the ATtiny alone.
