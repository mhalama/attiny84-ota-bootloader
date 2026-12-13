                       +-\/-+
                 VCC  1|    |14  GND
          STX882 PB0  2|    |13  PA0
             LED PB1  3|    |12  PA1 PIR
           RESET PB3  4|    |11  PA2 RCWL
          IR PRG PB2  5|    |10  PA3 
                 PA7  6|    |9   PA4 
                 PA6  7|    |8   PA5 AM2302
                       +----+

## Inputs and messages

| Pin | Function |
|---|---|
| PA1 | PIR output (wakes on every change) |
| PA2 | RCWL radar output (wakes on every change) |
| PA5 | AM2302 (DHT22) DATA, **external 4.7–10 kΩ pull-up to VCC** |
| PB0 | STX882 DATA (433 MHz transmitter) |
| PB1 | LED, lit while transmitting |
| PB2 | IR receiver for uploading through the bootloader |
| PB3 | RESET (programmer) |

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

- A change of PIR or RCWL is sent only after a 50 ms debounce (`DEBOUNCE_MS`).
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
  temperature validity. DIN is the RCWL radar.
- The AM2302 is on PA5, which is also the programmer's MISO (programmer pins are
  PA4–PA6). If `make fuses` or `make flash` fails, disconnect the sensor's DATA
  wire while programming.
- The AM2302 and the RCWL radar are powered permanently (the sensor draws tens of
  µA, the radar module milliamps), so the sleep current is much higher than that
  of the ATtiny alone.
