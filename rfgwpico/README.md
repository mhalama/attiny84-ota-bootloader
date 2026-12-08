# rfgwpico: brana 433 MHz -> MQTT na Pico W (RP2040)

Prijima zpravy senzoru `../pohyb` pres SRX887 a posila je do MQTT, vcetne
discovery pro Home Assistant. Obdoba `../rfgw8266`.

## Zapojeni SRX887

| SRX887 | Pico W                 |
|--------|------------------------|
| 1 ANT  | drat asi 17,3 cm       |
| 2 GND  | GND                    |
| 3 VCC  | 3V3(OUT), pin 36       |
| 4 CS   | GND (nizka = zapnuto)  |
| 5 DATA | GP15, pin 20           |
| 6 GND  | GND                    |

Piny Pica nejsou 5 V tolerantni, modul proto napajej z 3V3.

## Nastaveni a nahrani

    cp wifi.cmake.example wifi.cmake   # doplnit Wi-Fi a MQTT
    make flash
    picocom /dev/ttyACM0               # vypis

Klic je v `../pico/keys.h` a musi odpovidat `../pohyb/main.c`.

## MQTT (vychozi tema `rfgwpico`)

- `rfgwpico/<id>`: data senzoru jako JSON
- `rfgwpico/status`: online/offline (retained)
- `rfgwpico/heartbeat`: `uptime`, `rssi`, `rx` (nove zpravy), `frames`
  (vsechny ramce s platnym CRC vcetne kopii)

Pomer `frames`/`rx` ukazuje, kolik kopii zpravy prumerne dorazi (senzor jich
posila `REPEATS`). Hodi se pri zkouseni anteny a umisteni. Zcela ztracene
zpravy v nem videt nejsou, ty poznas podle mezer v `counter`.

V Home Assistantu je zarizeni "RF senzor <id> (rfgwpico)". Entity jsou oddelene
od `rfgw8266`, takze obe brany mohou bezet zaroven. LED blikne za kazdou
prijatou zpravu.
