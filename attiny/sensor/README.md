                       +-\/-+
                 VCC  1|    |14  GND
          STX882 PB0  2|    |13  PA0
             LED PB1  3|    |12  PA1
           RESET PB3  4|    |11  PA2
          IR PRG PB2  5|    |10  PA3 AM2302
             PIR PA7  6|    |9   PA4 SCK
            MOSI PA6  7|    |8   PA5 MISO
                       +----+

## Vstupy a zprávy

| Pin | Funkce |
|---|---|
| PA7 | PIR (budí při každé změně) |
| PA2 | digitální vstup s vnitřním pull-upem (např. kontakt proti GND), budí při změně |
| PA3 | DHT22 DATA, **externí pull-up 4,7–10 kΩ na VCC** |
| PB2 | IR přijímač pro nahrávání přes bootloader |

## Nahrávání přes IR

První nahrání je přes programátor (`make fuses`, `make flash` – nahraje
aplikaci i bootloader), další přes telefon (`make send`).

Změna na PB2 senzor probudí a ten asi 0,5 s poslouchá, jestli jde o zavaděč.
Pokud ano, spustí bootloader, jinak zase usne. Během měření nebo vysílání
může zavaděč propásnout; pak stačí `make send` zopakovat.

- Rušení na IR (ovladače, slunce, zářivky) senzor budí a zvyšuje spotřebu.
- Když po zavaděči nepřijde program, bootloader čeká bez spánku a vybíjí
  baterii až do resetu.

- Změna PIR nebo PA2 se odesílá až po debounce 50 ms (`DEBOUNCE_MS`).
- Teplota/vlhkost se měří přibližně jednou za minutu (watchdog 4 s × 15; WDT
  oscilátor je nepřesný na ±10 %), po startu se měří hned.
- Napětí baterie (VCC) se měří před každým odesláním vnitřní referencí 1,1 V,
  bez externích součástek, krok 20 mV. Reference má přesnost ±10 %, kalibruje
  se konstantou `BANDGAP_MV` (`vbat.h`). Měří se jen VCC čipu, takže baterie
  musí napájet ATtiny přímo (ne přes stabilizátor).
- Každý paket obsahuje stav **všech** vstupů, teplotu, vlhkost a napětí, bez ohledu na
  to, co ho vyvolalo. Formát je v `proto.h`; `event` říká příčinu (PIR, DIN,
  časovač, start), `status` stav PIR/DIN a platnost teploty.
- DHT22 je na PA3, takže se nekříží s piny programátoru (PA4–PA6).
- DHT22 je napájen trvale (odběr řádově desítky µA), spánkový proud je tedy
  vyšší než u samotného ATtiny.
