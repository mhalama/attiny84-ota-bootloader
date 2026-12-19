# BLE OTA bootloader: ATtiny84 + nRF24L01+ ↔ Android

Druhý bootloader tohoto projektu: místo IR (`../bootloader/`) nahrává program rádiem nRF24L01+,
které poslouchá BLE inzeráty z telefonu. Nahrává se aplikací **IRSendHex** (`../IRSendHex/`),
v záložce Programování se vybere IR, nebo NRF24L01+. Zprávy běžících programů ukazuje záložka Log.

| Adresář | Obsah |
|---|---|
| `bootloader/` | bootloader (C, avr-gcc), 3074 B z 3168 B, plus tabulka skoků 32 B |
| `blink/` | testovací aplikace, LED na PB0 |
| `blink_sleep/` | totéž, ale čip většinu času spí |
| `api_demo/` | aplikace, která vysílá a přijímá funkcemi z bootloaderu |
| `tests/` | testy protokolu a bootloaderu na PC |

## Zapojení

```
                       +-\/-+
                 VCC  1|    |14  GND
             LED PB0  2|    |13  PA0 nRF CE
                 PB1  3|    |12  PA1 nRF CSN
           RESET PB3  4|    |11  PA2 nRF SCK
                 PB2  5|    |10  PA3 nRF MOSI
        nRF MISO PA7  6|    |9   PA4 ISP SCK
        ISP MOSI PA6  7|    |8   PA5 ISP MISO
                       +----+
                      ATtiny84 (DIP14)
```

nRF24L01+ má kromě signálů z obrázku ještě VCC a GND; jeho pin IRQ zůstává nezapojený.

- **Napájení 1,9–3,6 V** (3,3 V nebo dva NiMH články). nRF24L01+ 5 V na VCC nesnese.
  Těsně u modulu dej 10–100 µF, u ATtiny 100 nF.
- **ISP** (PA4, PA5, PA6, PB3): rádio tyto piny nepoužívá.
- **RESET:** pull-up 10 kΩ na VCC a tlačítko na GND.
- **Testovací LED:** PB0 → rezistor 330 Ω až 1 kΩ → červená LED → GND.
- **PB1 a PB2** jsou volné pro aplikaci.

## Pojistky a nahrání bootloaderu (jednorázově přes ISP)

| Pojistka | Hodnota | Význam |
|---|---|---|
| lfuse | `0x62` | interní 8 MHz s děličkou `CKDIV8`, tedy **1 MHz** |
| hfuse | `0xDE` | SPI programování povoleno, brown-out 1,8 V |
| efuse | `0xFE` | `SELFPRGEN`: bez ní bootloader nezapíše Flash |

Programátorem je Raspberry Pi Pico s `picoavrprg` po síti
(`../picoavrprg`). Zapojení Pica: GP19 → PA6 (MOSI), GP16 → PA5 (MISO),
GP18 → PA4 (SCK), GP17 → PB3 (RESET), 3V3 → VCC, GND → GND.

```sh
cd bootloader
make
make fuses PICO_IP=192.168.x.y    # bez PICO_IP platí adresa z Makefile
make flash PICO_IP=192.168.x.y ID=0x0101
```

`ID` (`0x0100` až `0xFFFE`) dej každému čipu jiné. Bez něj dostane čip `0x0100`.
ID pod 256 jsou vyhrazená pro senzory na 433 MHz (brána `rfgwpico`), takže se
nikdy nesrazí s ID čipu.

Jiný programátor: `make flash PROGRAMMER=usbasp PORT=usb`.

## Napájení ze dvou NiMH článků

Takt 1 MHz a brown-out 1,8 V dovolí běh i na vybité články (asi 2,0 V; rádio
potřebuje aspoň 1,9 V). Platí to pro **ATtiny84A nebo ATtiny84V**. Starší
ATtiny84 bez písmene je specifikovaný až od 2,7 V.

## Použití

1. `make -C blink` a zkopíruj `blink/blink.hex` do telefonu.
2. Aplikaci sestav v `../IRSendHex/` příkazem `./gradlew assembleDebug`
   (APK je v `app/build/outputs/apk/debug/`; minSdk 26).
3. V záložce Programování vyber soubor, přepni **Programování přes** na NRF24L01+,
   stiskni **Odeslat** (Send) a potom resetuj ATtiny84. S vyplněným ID čipu reset není potřeba.

Bez platné aplikace čeká bootloader neomezeně. S platnou aplikací poslouchá
3 s po resetu a pak ji spustí.

## Přehrání běžícího programu bez resetu

Aplikace v čipu může poslouchat příkaz „přepni do bootloaderu“ určený pro ID
jejího čipu. Ukazuje to `blink/`:

```sh
make -C blink send ID=0x0100      # výchozí ID je 0x0100
```

V aplikaci na telefonu je pro totéž pole **Device ID**. Telefon nejdřív vysílá
příkaz, dokud se čip neozve (nejdéle 5 s), a potom posílá firmware. Čip smaže
startovací adresu aplikace a restartuje se, takže v bootloaderu zůstane i po
vypnutí napájení, dokud nedostane nový program. Starý program už spustit nejde.

- Přepne se jen čip, jehož aplikace příkaz poslouchá. Když nově nahraný program
  příkaz neobsahuje, další nahrání vyžaduje reset.
- Poslouchající rádio odebírá asi 13 mA.
- Samotný firmware ID nenese. Čekají-li v bootloaderu dva čipy v dosahu, nahraje
  se do obou.

Do vlastního programu:

```c
#include "bootloader_api.h"

uint8_t frame[BL_FRAME_LEN];
uint16_t id = bl_device_id();
bl_nrf24_init();
for (;;) {
    if (bl_nrf24_receive(frame) && bl_ble_decode_frame(frame) &&
        bl_is_boot_command(frame, id))
        bl_enter_bootloader();
    /* vlastní práce; nesmí dlouho blokovat */
}
```

### Se spánkem

`blink_sleep/` spí v režimu power-down s vypnutým rádiem. Každých 8 s ho probudí
watchdog, krátce blikne LED, změří napájecí napětí, odešle událost a poslouchá příkaz k přepnutí.
Aplikace v telefonu proto na odpověď čeká 12 s. Nahrává se stejně: `make -C blink_sleep send`.
IRQ rádia se nepoužívá.

Při každém probuzení čip vysílá dvě zprávy a poslouchá potvrzení:

- **Událost `'S'`**: `'S'` a 16 B, dva bloky Speck64/128 v režimu CBC, formát
  v `bootloader/event.h`. Obsahuje počítadlo, ID čipu, událost (`EV_BOOT` po resetu,
  `EV_TIMER` jinak), napětí po 20 mV a počet probuzení. Čte ji brána `rfgwpico`
  (`../rfgwpico`) a posílá do MQTT. Druhý blok závisí na celém prvním
  (`P2.y = MAGIC ^ P1.x ^ P1.y`), takže změna jakéhokoli bitu se pozná.
- **Log `'L'`**: `'L'`, ID čipu (2 B), až 14 znaků ASCII textu, například `wake 7 a2`
  (`aK` = kolikrát musel čip při minulém probuzení vyslat událost, než dostal potvrzení;
  0 = nedostal). Není ověřený a slouží k ladění; aplikace ho zapíše do logu, když je
  zapnutý přepínač **Device log**. Brána ho při svém vysílání slyší hůř.

**Potvrzení.** Událost čip vysílá a po každém vysílání (asi 30 ms) 50 ms poslouchá
(`GAP_MS`), nejvýš `MAX_TX` = 6 vysíláními včetně logu. Brána každou platnou událost, i její
kopii, potvrdí krátkým inzerátem na kanálu 37 (150 ms). Po prvním potvrzení čip ještě
`ACK_LISTEN_MS` = 50 ms poslouchá na příkaz k přepnutí do bootloaderu a usne. Bez brány je
vzhůru nejvýš asi 0,5 s. Potvrzení (`event.h`) je 16 B s indexem `0xFFFC`: ID čipu, příznaky,
počítadlo události a značka ze Speck stejným klíčem. Platí jen pro tu jednu událost, takže
zachycené ani pozměněné potvrzení nepomůže. Změřeno: 25 z 25 událostí, brána slyšela
v průměru 1,3 vysílání na událost.

**Příznak „zůstaň vzhůru“** (`ACK_STAY_AWAKE`): potvrzení s ním drží čip vzhůru a poslouchající
`STAY_AWAKE_MS` = 15 s (probuzení se pak opakují po asi 25 s; příkaz z aplikace projde
hned). Brána ho zatím nepoužívá, zapíná se voláním `ble_tx_stay_awake()` (`rfgwpico/ble_tx.h`).
Ověřeno na čipu: i v tomto režimu projde `make send`.

Klíč (`BLE_KEY`, 128 bitů) je v `blink_sleep/keys.h` (není v gitu, vzor je `keys.h.example`)
a musí být stejný jako v `rfgwpico/keys.h`. Bez `keys.h` se `blink_sleep` nepřeloží.

Počítadlo událostí se po resetu nesmí opakovat, jinak by brána nové zprávy zahazovala.
Čip proto drží v EEPROM horní mez a zapisuje ji jednou za 1024 událostí (asi po 2,7 h);
po resetu počítadlo skočí na ni. Přežije i nahrání nového firmwaru po vzduchu. Smazání čipu
přes ISP (`make flash`) smaže i EEPROM, počítadlo začne znovu od nuly a brána ho bude
odmítat jako starou, dokud ji nerestartuješ. Pojistka `EESAVE` (hfuse `0xD6`) tomu zabrání.

## Mapa Flash

```
0x0000          aplikace (reset vektor přepsaný na rjmp bootloader)
0x137E          trampolína: rjmp na původní start aplikace
0x1380..0x1FDF  bootloader
0x1FE0..0x1FFF  tabulka skoků API
```

Aplikace může mít nejvýše **4990 B** a překládá se normálně (od adresy 0).

## Nahrání po síti

Aplikace IRSendHex má TCP server (Ktor, výchozí port 5555) a ukáže jeho adresy. Klient pošle
Intel HEX (`make` ho v `blink/` a `blink_sleep/` vyrobí) a čeká na odpověď. Server se řídí tím, co je
v aplikaci vybráno (IR, nebo NRF24L01+). První řádek `RF24ID:` vybere NRF24L01+ bez ohledu na výběr:

```sh
(echo RF24ID:0x0100; cat blink/blink.hex) | nc 192.168.1.20 5555
make -C blink send PHONE_IP=192.168.1.20      # totéž včetně překladu
```

- `RF24ID:0x0100` přepne před nahráváním čip s tímto ID do bootloaderu (viz výše) a reset není
  potřeba. `RF24ID:` bez ID nahrává bez přepnutí, takže ATtiny84 resetuješ ručně. Bez prvního řádku platí
  ID vyplněné v aplikaci. `make send ID=` (prázdné) je totéž co `RF24ID:`.
- Telefon odpovídá po řádcích: `OK: Received …` po přijetí souboru a po nahrání `OK: Sent over NRF24, …`
  nebo `ERROR: …`. Úspěch znamená, že čip ověřil CRC celého programu.
- Nahrávat se začne až po konci dat (záznam EOF), takže přerušené spojení nezapíše půlku
  programu. Bez konce dat server po 15 s ticha vrátí chybu.
- Běží jen jedno nahrávání naráz.
- Program z HEX se vezme od adresy 0 po poslední bajt, který není 0xFF. Musí začínat `rjmp`
  a mít nejvýše 4990 B.
- `blink` a `blink_sleep` mají popis `APPINFO1` (`nrf24 blink`, `nrf24 sleep`), takže je aplikace
  uloží do své databáze programů.
- `adb forward` nefunguje, protože nepřenese zavření jedné strany spojení.
- **Server nemá žádné přihlášení.** Kdokoli ve stejné síti může do ATtiny nahrát
  program, takže ho zapínej jen v síti, které věříš.

## API pro aplikaci

Aplikace volá rádiový kód, který už v čipu je. Stačí jí hlavička
[`bootloader/bootloader_api.h`](bootloader/bootloader_api.h), zdrojáky bootloaderu
se nepřekládají. Ukázka je v `api_demo/`.

```c
#include "bootloader_api.h"

if (bl_api_present()) {
    bl_nrf24_init();
    bl_ble_advertise((const uint8_t *)"abc", 3);
}
```

| Slot | Funkce | Účel |
|---|---|---|
| 0 | `bl_nrf24_init` | nastaví rádio a začne poslouchat (asi 105 ms) |
| 1 | `bl_nrf24_receive` | přečte surový 32B paket |
| 2 | `bl_nrf24_send` | odvysílá surová data |
| 3 | `bl_nrf24_off` | vypne rádio a uvolní piny |
| 4 | `bl_ble_advertise` | až 17 B manufacturer dat na kanálech 37, 38, 39 |
| 5 | `bl_ble_decode_frame` | dekóduje rámec z telefonu |
| 6–9 | `bl_ble_crc16_update`, `bl_ble_crc24`, `bl_ble_whiten`, `bl_ble_reverse_bits` | pomocné funkce |
| 10 | `bl_speck_encrypt` | Speck64/128, jeden blok na místě (od verze 3) |
| 11 | `bl_event_build` | 16 B šifrované události (formát v `bootloader/event.h`) |
| 12 | `bl_ack_build` | 16 B potvrzení události, tedy to, co vysílá brána |
| 13 | `bl_ack_check` | ověří potvrzení: vrátí příznaky, nebo −1 |
| 14 | `bl_device_id` | není to funkce, na slotu leží ID čipu (od verze 2) |

Pravidla:

- Sloty se jen přidávají, nikdy nepřečíslují. Tabulka je teď plná; další funkce by
  potřebovala zvětšit tabulku (nová `API_ADDR`, aplikace se musí přeložit znovu).
- Šifrování ve verzi 3: klíč (128 bitů, 4 slova v RAM) předává aplikace, bootloader žádný nemá.
  `bl_api_version()` vrací verzi; starší bootloader šifrování nemá. K hlavičce patří `event.h`.
- Nepoužité sloty obsahují `ret`, na `0x1FFE`
  je značka `0xB1` a verze API.
- Funkce nepoužívají statickou RAM, jen registry a zásobník (nejhůř asi 60 B u `bl_ble_advertise`, odhadem 100 B u `bl_ack_check`).
- Aplikace musí běžet na 1 MHz (`F_CPU=1000000UL`), na ten jsou přeložené prodlevy. PA0–PA3 a PA7 patří rádiu. Ostatní piny portu A
  zůstávají, ale `init` a `off` nevolej souběžně s přerušením, které zapisuje do
  `PORTA` nebo `DDRA`.
- Funkce nejsou reentrantní, nevolej je z přerušení.
- Data z telefonu pro aplikaci nesmí mít index 0: během 3 s po resetu by je
  bootloader vzal jako začátek nahrávání. Vlastní zprávy delší i kratší než 2 B
  si telefon nesplete s ACK.
- Záložka Log v IRSendHex z přijatých zpráv ukazuje jen logy začínající `'L'` (viz
  `blink_sleep`). Zprávy z `api_demo` uvidíš v libovolném BLE scanneru.

## Protokol

Všechna vícebajtová čísla jsou little-endian, CRC16 je CCITT-FALSE
(poly `0x1021`, init `0xFFFF`).

**Downlink:** Manufacturer Specific Data, company ID `0xFFFF` (= Magic):

`[Index 2B][Data 16B][CRC16 2B]`, CRC počítáno přes Magic, Index a Data.

Poslední rámec: Index `0xFFFF`, data = délka (2B), CRC16 souboru (2B), výplň `0xFF`.

**Příkaz k přepnutí:** Index `0xFFFD`, data = ID čipu (2B), `BOOT`, výplň `0xFF`.
Bootloader ho ignoruje, zpracovává ho běžící aplikace.

**Potvrzení události (brána → čip):** Index `0xFFFC`, data = ID čipu (2B), příznaky (1B),
`0`, počítadlo události (4B), značka Speck (8B). Vysílá ho brána `rfgwpico` jen na kanálu 37,
rámec je stejný jako od telefonu (CRC16). Bootloader ho ignoruje, ověřuje ho aplikace
(`bootloader/event.h`). Index `0xFFFC` proto nepoužívej pro data firmwaru.

**Uplink (ACK):** adresa `C0:F2:4B:00:00:01`, company ID `0xFFFF`, data = Index (2B).
`0xFFFF` znamená ověřeno, `0xFFFE` chybu ověření, `0xFFFD` posílá aplikace jako
potvrzení příkazu k přepnutí. Vysílá se na kanálech 37, 38 i 39.

## Odchylky od zadání

- **32 bajtů nRF24L01+.** Hlavička PDU (2) + adresa (6) + AD (24) = 32 B. Magic proto
  slouží zároveň jako company ID a BLE CRC24 se na příjmu nečte (integritu hlídá
  CRC16). Delší rámec by se do rádia nevešel, takže telefon nesmí do paketu
  přidat nic dalšího (proto non-connectable advertising).
- **Takt 1 MHz** místo 8 MHz kvůli napájení z baterií.
- **Android od verze 8 (API 26)** kvůli BLE advertising setům; přenos z této verze zkoušen jen
  na Androidu 11. Na Androidu 11 aplikace potřebuje oprávnění k poloze a zapnutou polohu.
- **Whitening seed** pro kanál 37 je `0x65` (bit 6 = 1, dolní bity = číslo kanálu),
  ne `0x55`. `0x555555` je počáteční hodnota CRC24.
- **Bootloader je na konci Flash**, ne na `0x0000`, aby šla nahrát běžně přeložená
  aplikace.
- **ACK na všech třech kanálech**, protože telefon při skenování kanály střídá.

## Bezpečnost

Přenos není nijak autentizovaný. Kdokoli v dosahu může během 3 s po resetu
(nebo kdykoli, dokud v čipu není platná aplikace) nahrát vlastní firmware. S
aplikací, která poslouchá příkaz k přepnutí, to jde kdykoli: ID má jen 16 bitů
a při vysílání je vidět, takže nechrání před úmyslným zásahem.

## Testy

```sh
# z kořene projektu (testy se importují jako nrf24.tests.*)
make -C nrf24/bootloader && make -C nrf24/blink
python3 -m unittest nrf24.tests.test_api nrf24.tests.test_bootloader nrf24.tests.test_crypto -v   # C kód bootloaderu na PC
(cd IRSendHex && ./gradlew testDebugUnitTest)   # stejné bajty z Kotlinu (tests/vectors.txt)
```

## Ověřeno na hardwaru

Platí pro původní aplikaci RF24 Sender. Nahrávání a log v IRSendHex jsou sestavené a pokryté
testy na PC (`IRSendHex/app/src/test`), ale na telefonu s čipem je ještě nikdo nezkoušel.

ATtiny84 (1 MHz, 3,3 V z Pica) + nRF24L01+ a Redmi Note 8T (Android 11):

- nahrání z UI i přes socket, obraz ve Flash přečtený přes ISP se shodoval,
- největší aplikace 6206 B za 105 s, 1 KB za 19–20 s,
- restart do nahrávání při už nainstalované aplikaci,
- `api_demo` vysílá přes tabulku skoků,
- `bl_enter_bootloader()`: čip zůstal v bootloaderu a nový program vzal bez
  resetu,
- přepnutí běžícího `blink` rádiem a nahrání bez resetu, přes `make send` i z UI;
  s cizím ID se čip nepřepnul,
- `blink_sleep`: 13 přepnutí a nahrání po sobě bez jediného selhání; zprávy
  `wake N` přicházely do logu aplikace po 9–10 s bez výpadku. Odběr ve spánku
  změřený není.

ATtiny zachytí jen část vysílání telefonu (v měření 30–45 % rámců, část s jedním
chybným bitem), proto aplikace vysílá stejný rámec ze **tří advertising setů**
najednou. S jedním trval 1 KB 31–35 s.

Neověřeno: napájení z NiMH článků, odběr, Android 12 a novější na skutečném
telefonu.
