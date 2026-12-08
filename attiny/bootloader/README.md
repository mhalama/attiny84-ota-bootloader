# Bezdrátový bootloader pro ATtiny84

Bootloader v assembleru (`bootloader.S`), který přijímá program jednosměrnou
linkou (IR přijímač na PB2, modulace a kódování převzaté z RadioHead RH_ASK)
a zapisuje ho do flash. Nepoužívá přerušení, takže tabulka vektorů patří celá
aplikaci.

- Procesor: ATtiny84, 8 MHz
- Rychlost: 2000 b/s (bit trvá 500 µs)
- Velikost: 742 B z vyhrazených 768 B
- Přenos 4 kB programu: asi 29 s na jedno kolo

## Rozložení paměti

| Adresa (bajtová) | Obsah |
|---|---|
| `0x0000` | reset vektor: po ISP naprogramování `rjmp start`, po nahrání aplikace vektor aplikace |
| `0x0000`–`0x1CFF` | aplikace, nejvýše 7424 B = 116 stránek po 64 B |
| `0x1D00`–`0x1FFF` | bootloader (`BOOTLOADER_START`) |

Do oblasti bootloaderu se nikdy nezapisuje; adresa každé stránky se kontroluje.

## Kdy bootloader běží

- **Prázdná flash** (po ISP naprogramování nebo po smazání při timeoutu):
  po resetu procesor dojde na `start` – buď přes `rjmp` na adrese 0, nebo
  „projde" smazanou flashí (`0xFFFF`) až k bootloaderu.
- **Nahraná aplikace:** reset vede rovnou do aplikace. Bootloader se spustí
  jen tehdy, když do něj aplikace sama skočí (bajtová adresa `0x1D00`, slovní
  `0x0E80`). Bootloader si sám nastaví zásobník, vypne watchdog, zastaví
  Timer1 a zakáže přerušení.

Bootloader se do aplikace sám nevrací. Skončí jen úspěšným nahráním programu
nebo resetem. Dokud není zapsaná první stránka, je původní aplikace nedotčená
a reset do ní vrátí.

## Funkce pro aplikaci

Na začátku bootloaderu je tabulka skoků. Aplikace ji volá přes
`bootloader_api.h`, kód detekce tak ve své flash nenese.

| Bajtová adresa | Funkce v C | Význam |
|---|---|---|
| `0x1D00` | `boot_start()` | spustí bootloader, nevrací se |
| `0x1D02` | `boot_ir_init(&stav)` | PB2 jako vstup, Timer1 s přerušením po 64 µs |
| `0x1D04` | `boot_ir_sample(&stav)` | zpracuje jeden vzorek, vrací 1 po přijetí zavaděče |

Pořadí položek se nesmí měnit, nové se přidávají na konec.

Aplikace dodá 7 bajtů RAM na stav a obsluhu `TIM1_COMPA` (vektory patří jí).
Příklad je v `../blink/blink.c`. Vzorkování z přerušení ubírá výkon
procesoru: v simulaci se `_delay_ms` prodloužil o 28 %.

### Zavaděč

Zpráva, kterou vysílač žádá běžící aplikaci o spuštění bootloaderu:

```
preambule, START symbol, FF B0 07 53
```

Fyzická vrstva a kódování jsou stejné jako u ostatních zpráv, poslední bajt je
CRC. Běžící bootloader ji zahodí (neplatná adresa), lze ji tedy opakovat. Po
zavaděči musí vysílač počkat aspoň 1,5 s, než bootloader začne přijímat
(`IRSendHex` čeká 4,5 s).

## Průběh po startu

1. Smaže `MCUSR`, vypne watchdog, zastaví Timer1, nastaví zásobník, zakáže
   přerušení.
2. Nastaví PB1 (ladicí LED) jako výstup a 2× zabliká (dlouhý záblesk + dvě
   krátká bliknutí), celkem asi 1,5 s.
3. Rozsvítí LED, spustí Timer0 (dělička 8, 1 tik = 1 µs) a začne přijímat.
4. Po zapsání poslední stránky skočí na adresu 0.

Při skoku do aplikace zůstává: PB1 výstup (LED svítí nebo ne podle počtu
přijatých zpráv), Timer0 běží,
watchdog vypnutý, `MCUSR` = 0, přerušení zakázaná.

### Signalizace LED (PB1)

| LED | Význam |
|---|---|
| 2× dlouhý záblesk + dvě krátká bliknutí | start bootloaderu |
| svítí trvale | čeká na zprávy |
| přepíná se asi po 0,4 s | přichází data – každá zpráva se správným CRC LED přepne |
| rychle bliká asi 6 s | timeout – maže se aplikační část flash, pak reset |

## Fyzická vrstva

- Vstup: PB2. Úroveň H na pinu = bit 1. Vysílač musí počítat s tím, že IR
  přijímače typu TSOP mají výstup invertovaný (nosná = L).
- Pin se vzorkuje 8× za bit (po 64 µs, aktivním čekáním na Timer0).
  Bit je 1, pokud bylo aspoň 5 z 8 vzorků v úrovni H.
- Synchronizaci drží softwarová PLL z RH_ASK (rampa 160, krok 20, korekce ±9
  při každé hraně).

### Kódování

Každý bajt se posílá jako dva 6bitové symboly (kódování 4b→6b z RadioHead),
tedy 12 bitů na bajt:

| Nibble | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 |
|---|---|---|---|---|---|---|---|---|
| Symbol | `0x0D` | `0x0E` | `0x13` | `0x15` | `0x16` | `0x19` | `0x1A` | `0x1C` |

| Nibble | 8 | 9 | A | B | C | D | E | F |
|---|---|---|---|---|---|---|---|---|
| Symbol | `0x23` | `0x25` | `0x26` | `0x29` | `0x2A` | `0x2C` | `0x32` | `0x34` |

**Pořadí je opačné než v RH_ASK:** nejdřív symbol horního nibblu, pak dolního,
každý symbol od nejvyššího bitu. Standardní vysílač RH_ASK proto nelze použít
beze změny.

Neplatný symbol ukončí příjem zprávy okamžitě.

### START symbol

Zpráva začíná ve chvíli, kdy posledních 16 přijatých bitů je START symbol (příklad `0x4655`)
(`0100 0110 0101 0101`, vysíláno zleva). Hned za ním následuje první bajt
hlavičky. Před START symbol patří preambule (střídání 1 a 0), na které se
zachytí PLL.

Hodnota je v `START_SYMBOL` a každé zařízení může mít vlastní. Nastaví se při
překladu a tentýž kód (bez `0x`) se zadá ve vysílači:

```sh
make flash START_SYMBOL=0x1C97                  # jen bootloader
make -C ../blink flash START_SYMBOL=0x1C97      # aplikace i bootloader
```

Bez parametru se použije výchozí `0x1C97` z Makefile, a to i při dalším nahrávání téhož
zařízení – kód uveď pokaždé. Platí i pro zavaděč; aplikace na něm nezávisí.

Ověřené hodnoty, které se navzájem liší aspoň v 6 bitech:
`0x4655` `0x1177` `0x1C97` `0x28BB` `0x345B` `0x44EB` `0x519B` `0x5CAC`
`0x68C7`

Vlastní hodnota by měla mít 8 jedniček a 8 nul, nejvýše 3 stejné bity za sebou
a nesmí se podobat preambuli (např. `0xAAAA`, `0x5555`).

## Formát zprávy

Jedna zpráva nese jednu stránku flash:

| Pořadí | Bajtů | Obsah |
|---|---|---|
| 1 | 1 | `ZH` – horní bajt adresy stránky; **bit 7 = příznak první zprávy programu** |
| 2 | 1 | `ZL` – dolní bajt adresy stránky |
| 3 | 1 | index zprávy |
| 4 | 64 | data stránky v pořadí, v jakém leží v binárním obrazu |
| 5 | 1 | CRC |

Celkem 68 bajtů = 816 bitů = 408 ms, s preambulí a START symbolem asi 432 ms.

- **Adresa** je bajtová, musí být násobek 64 a menší než `0x1D00`.
- **Index** klesá po jedné. První zpráva programu má index rovný počtu stránek,
  poslední má index 1. Index 0 je neplatný.
- **Příznak první zprávy** smí mít jen zpráva s nejvyšším indexem.
- **CRC** je CRC-8/Maxim (reflektovaný polynom `0x8C`, počáteční hodnota 0)
  přes `ZH` (včetně příznaku), `ZL`, index a data. Po započtení přijatého CRC
  bajtu musí vyjít 0.
- Neúplnou poslední stránku je potřeba doplnit, typicky `0xFF`.
- Stránky, které program neposílá, si ponechají starý obsah.

### Ukázka sestavení zprávy

Ilustrační kód pro vysílač; proti hardwaru nebyl zkoušen.

```python
SYMBOLS = [0x0D, 0x0E, 0x13, 0x15, 0x16, 0x19, 0x1A, 0x1C,
           0x23, 0x25, 0x26, 0x29, 0x2A, 0x2C, 0x32, 0x34]

def crc8(data):
    crc = 0
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = (crc >> 1) ^ 0x8C if crc & 1 else crc >> 1
    return crc

def message_bits(addr, index, page, first):
    """addr: bajtová adresa stránky, page: 64 bajtů, first: první zpráva programu"""
    zh = (addr >> 8) | (0x80 if first else 0)
    body = bytes([zh, addr & 0xFF, index]) + page
    body += bytes([crc8(body)])

    bits = [1, 0] * 18                                   # preambule
    bits += [(0x4655 >> i) & 1 for i in range(15, -1, -1)]  # START symbol
    for b in body:
        for sym in (SYMBOLS[b >> 4], SYMBOLS[b & 0x0F]):
            bits += [(sym >> i) & 1 for i in range(5, -1, -1)]
    return bits                                          # každý bit 500 µs
```

## Chování přijímače

Linka nemá potvrzování, spolehlivost zajišťuje opakování na straně vysílače.

| Situace | Reakce |
|---|---|
| Neplatný symbol, špatná adresa, index 0, špatné CRC | zpráva se zahodí, hledá se další START |
| Přenos ještě nezačal, zpráva nemá příznak první zprávy | ignoruje se |
| Přenos ještě nezačal, zpráva má příznak první zprávy | index určí počet stránek, stránka se zapíše |
| Přenos běží, index je očekávaný | stránka se zapíše, očekávaný index klesne o 1 |
| Přenos běží, index je jiný (duplikát, jiné kolo) | ignoruje se, čeká se dál |
| Zapsána stránka s indexem 1 | skok do aplikace |
| Přenos běží a očekávaná stránka nepřišla do timeoutu | smazání aplikační části, reset watchdogem |

Stránka se do flash zapisuje až po ověření celé zprávy (CRC, adresa, index).
Do té doby jsou data jen v dočasném bufferu stránky.

### Timeout

Běží jen po zapsání první stránky a každá další zapsaná stránka ho nuluje.
Délka je `RX_TIMEOUT_UNITS` × 32,8 s, výchozí 4 = asi 131 s. Musí být delší
než jedno celé kolo opakování programu (8 kB je asi 52 s).

Po vypršení se smaže celá aplikační část flash (asi 6 s) a watchdog do 2 s
provede reset. Bootloader pak čeká na nový přenos od první zprávy.

### Vzorkování a rychlost vysílače

Vysílač posílá nominálně 500 µs na bit, bootloader počítá s 512 µs
(8 × 64 µs). Na zkoušeném čipu a telefonu měl signál podle hodin čipu 514 µs
a fungovaly periody 63–66 µs. U jiného kusu může být potřeba doladit délku
bitu ve vysílači nebo `TIMER_READ_NTICKS`. Simulace v `simavr` na toto
neodpovídá skutečnému čipu.

## Doporučení pro vysílač

1. Poslat celý program 2–3× dokola. Přijímač si v dalším kole vyzvedne
   stránky, které mu chybí. Opakování každé stránky hned po sobě je horší:
   ztráta všech kopií jedné stránky skončí timeoutem a smazáním.
2. Mezi zprávami nechat mezeru aspoň 10 ms – při mazání a zápisu stránky
   procesor asi 9 ms stojí – a poslat novou preambuli.
3. Příznak první zprávy nastavit v každém kole u zprávy s nejvyšším indexem.

## Překlad a nahrání

```sh
make                      # bootloader.hex
make flash                # nahrání přes picoavrprg
make fuses                # pojistky
```

Aplikaci i s bootloaderem najednou nahraje `make flash` v `../blink`.

Bootloader se nahrává přes ISP. Potřebné nastavení pojistek (konkrétní hodnoty
ověř podle datasheetu a svého zapojení):

- **SELFPRGEN** naprogramovaná – bez ní instrukce SPM nefunguje.
- **Hodiny 8 MHz** (interní RC, bez CKDIV8) – na tom závisí veškeré časování.
- **BOD** doporučeně zapnutý – zápis do flash při podpětí může poškodit její
  obsah včetně bootloaderu.

## Nastavení v `bootloader.S`

| Konstanta | Výchozí | Význam |
|---|---|---|
| `START_SYMBOL` | `0x1C97` (Makefile) | 16bitový vzor zahajující zprávu; lze zadat v `make` |
| `BOOTLOADER_START` | `0x1D00` | začátek bootloaderu; musí být násobek 256 |
| `RX_TIMEOUT_UNITS` | 4 | timeout rozepsaného přenosu, jednotka 32,8 s |
| `TIMER_READ_NTICKS` | 64 | perioda vzorkování v µs |
| `RH_ASK_RX_PIN` / `RH_ASK_RX_BIT` | `PINB` / `PB2` | vstup z přijímače |
| `FIRST_MSG_BIT` | 7 | bit v `ZH` označující první zprávu |

Ladicí LED je napevno na PB1.

## Známá omezení

- **Výpadek napájení během přenosu** může nechat ve flashi napůl nahraný
  program. Pokud už je zapsaná stránka 0, reset vede do něj a bootloader se
  sám nespustí; oprava je možná jen přes ISP.
- **Aplikace musí umět bootloader zavolat.** Aplikace, která to neumí nebo
  spadne dřív, jde přepsat jen přes ISP.
- **Bez přenosu čeká bootloader donekonečna** na plný výkon; timeout existuje
  jen pro rozepsaný přenos.
- **Nový program uprostřed běžícího přenosu se neprosadí hned.** Přijímač
  ignoruje první zprávu, dokud nedokončí původní přenos nebo nevyprší timeout.
- **CRC má jen 8 bitů.** Hlavní ochranou proti šumu je kontrola platnosti
  symbolů; poškození, které dá jiné platné symboly, projde s pravděpodobností
  1/256.
- **Žádné ověření původu.** Program může nahrát kdokoli, kdo zná START symbol.
  Šifra Speck, pro kterou jsou rezervované registry r0–r15, v kódu není.
- **Časování vzorků** se odvozuje od nulování čítače, takže se zpoždění
  zpracování přičítá k periodě. Při 2000 b/s to PLL vyrovná, pro vyšší
  rychlosti by bylo potřeba přejít na režim CTC.
