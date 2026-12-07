.global main

; ============================================================================
; RF bootloader pro ATTINY84
; ============================================================================
; Prijem dat technikou z RH_ASK - RadioHead library - prepsanou do assembleru.
; Cilem je mit kompaktni bootloader, proto:
;  - implementace je v assembleru
;  - nevyuziva se preruseni z timeru, aby nebyl problem s tabulkou preruseni
;    (tu bude chtit vlastnit uzivatelsky program); timer se presto vyuziva
;    pro casovani, ale ceka se aktivne smyckou
;
; Programovani (tento kod) by mohl byt spusten z preruseni, pri prechodu hrany
; na low na vstupu IR receiveru. Tady zjistime, jestli jde skutecne o nejake
; vysilani pro nas - nosna 01010101 a specificky START word. Pokud do timeout
; START word nedorazi, ukoncime preruseni a pokracuje se puvodnim programem.
; Pokud zacneme prepisovat, predpokladame po dokonceni RESET.
;
; Linka je jednosmerna (bez ACK), spolehlivost zajistuje OPAKOVANI na strane
; vysilace: bud kazdou zpravu poslat nekolikrat po sobe, nebo (lepe) poslat
; cely program nekolikrat dokola. Prijimac:
;  - vadnou zpravu (neplatny symbol, neplatna adresa, index 0, spatne CRC)
;    tise zahodi a hleda dalsi START symbol
;  - prenos zahaji jen zpravou s priznakem PRVNI ZPRAVY (bit 7 v ZH); jeji
;    index urcuje celkovy pocet stranek. Bez priznaku by se prijimac mohl
;    "chytit" uprostred programu a nahrat jen jeho konec.
;  - po zahajeni prijima jen zpravu s ocekavanym indexem; vsechny ostatni
;    (duplikaty, zpravy z jineho kola opakovani) ignoruje a ceka dal
;  - dokud nebyla zapsana prvni stranka, zustava puvodni aplikace nedotcena
;  - pokud po zahajeni zapisu neprijde ocekavana stranka do RX_TIMEOUT_UNITS
;    x 32.8 s, je program ve flashi nekompletni: smaze se cela aplikacni cast
;    flash a watchdog provede RESET - CPU pak "projde" prazdnou flashi
;    (0xFFFF) az k bootloaderu a prenos se muze zopakovat od zacatku.
;
; Adresa stranky z hlavicky se kontroluje: musi byt zarovnana na stranku
; a lezet pod BOOTLOADER_START - bootloader sam sebe neprepise.
;
; Mezi zpravami musi vysilac nechat mezeru na zapis stranky (CPU pri nem
; ~9 ms stoji) a poslat novou preambuli.
;
; Format zpravy (jedna zprava = jedna flash stranka):
;   START symbol, ZH, ZL (adresa stranky), index zpravy (klesa po 1,
;   posledni stranka ma index 1), 64 bytu dat, CRC
;   ZH bit 7 = priznak prvni zpravy programu (index = pocet stranek)
; CRC-8/Maxim se pocita pres hlavicku i data; po zapocitani prijateho
; CRC bytu musi vyjit 0.
;
; Kazdy byte se prenasi jako dva 6bitove symboly (kodovani 4b -> 6b, viz
; tabulka nibbles), tedy 12 bitu na byte. Kazdy bit se vzorkuje 8x,
; o hodnote rozhoduje integrator, synchronizaci drzi softwarova PLL
; (rampa) - viz RH_ASK.cpp z RadioHead.
; ============================================================================

#include <avr/io.h>

; ----------------------------------------------------------------------------
; Vyuziti registru
; r0 - r15 rezervovano pro kodovani packetu pomoci sifry Speck; vyjimkou
; jsou r0:r1, ktere vyzaduje instrukce SPM jako datovy word.
; ----------------------------------------------------------------------------
; POZOR: komentare u #define musi byt C-style /* */ - preprocesor je odstrani;
; komentar za strednikem by se vlozil do mista pouziti a "sezral" zbytek radku
#define SPM_WORD_LOW r0             /* dolni byte wordu pro SPM */
#define SPM_WORD_HIGH r1            /* horni byte wordu pro SPM */
#define ZERO r2                     /* konstantni nula */
#define RX_LAST_PIN_STATE r15       /* stav RX pinu z predchoziho vzorku */
#define RX_BITS_COUNT_REMAINS r16   /* kolik bitu zbyva do kompletnich 12 */
#define RX_BUF_LEN r17              /* stavovy citac zpravy (viz receive_data) */
#define RX_INTEGRATOR r18           /* pocet vzorku "1" v aktualnim bitu (z 8) */
#define RX_PLL_RAMP r19             /* rampa softwarove PLL (0..159) */
#define RX_BITS_LOW r20             /* poslednich 12 prijatych bitu - dolni cast */
#define RX_BITS_HIGH r21            /* poslednich 12 prijatych bitu - horni cast */
#define RX_PAGES_REMAIN r22         /* kolik stranek jeste ocekavame; 0 = do flash se zatim nezapisovalo */
#define CRC r23                     /* prubezne CRC zpravy */
#define TMP1 r24                    /* pomocny / parametr do volani funkci */
#define TMP2 r25                    /* pomocny - scratch */
#define RX_MSG_INDEX r26            /* index prave prijimane zpravy (plati az po overeni CRC) */
#define RX_TIMEOUT_CNT r27          /* timeout rozepsaneho prenosu - zbyvajici jednotky po 32.8 s */
#define RX_TIMEOUT_BITS r28         /* r29:r28 - citac prijatych bitu pro timeout (adiw) */
; Z-pointer drzi adresu pro programovani flash (SPM)
#define ZL r30
#define ZH r31

; Start symbol - "FU" (kazdy senzor by mel mit svuj vlastni)
#define START_SYMBOL 0x4655

; priznak prvni zpravy programu - bit v ZH (adresa je vzdy < 0x2000, bit je volny)
#define FIRST_MSG_BIT 7

; Timeout rozepsaneho prenosu v jednotkach 65536 bitu = 32.8 s (1 - 255).
; Musi byt delsi nez jedno cele kolo opakovani programu na strane vysilace
; (8 kB programu = cca 52 s).
#define RX_TIMEOUT_UNITS 4

; velikost flash stranky ATTINY84 v bytech
#define SPM_PAGE_LEN 64

; zacatek bootloaderu ve flash (bytova adresa) - sem se nesmi zapisovat
; POZOR: musi byt nasobek 256 - kontroly adresy porovnavaji jen horni byte
#define BOOTLOADER_START 0x1d00
#if (BOOTLOADER_START & 0xFF) != 0
#error "BOOTLOADER_START musi byt nasobek 256"
#endif

; casovani - vypocitane pomoci calctimer.c (CPU 8 MHz)
#define TIMER_PRESCALER 2           /* clk/8 -> 1 tick = 1 uS */
#define TIMER_READ_NTICKS 62        /* kazdych 1000 000 / 2000 / 8 = 62.5 uS potrebujeme cist bit */
#define TIMER_WRITE_HALF_NTICKS 250 /* x2 = 500 uS drzi vysilaci strana bit (tady nevyuzito) */

; RX pin - po resetu je pin automaticky vstup, DDR neni treba nastavovat
#define RH_ASK_RX_PIN PINB
#define RH_ASK_RX_BIT PB2

.macro RESET_TIMER
    out _SFR_IO_ADDR(TCNT0), ZERO
.endm

.macro DEBUG_LED_ON
    sbi _SFR_IO_ADDR(PORTB), PB1 ; DEBUG LED
.endm

.macro DEBUG_LED_OFF
    cbi _SFR_IO_ADDR(PORTB), PB1 ; DEBUG LED
.endm

; casovana sekvence dle datasheetu: nastavit WDCE+WDE a do 4 cyklu zapsat 0
; pouziva TMP1 a ZERO
.macro DISABLE_WATCHDOG
    wdr
    in TMP1, _SFR_IO_ADDR(WDTCSR)
    ori TMP1, (1<<WDCE)|(1<<WDE)
    out _SFR_IO_ADDR(WDTCSR), TMP1
    out _SFR_IO_ADDR(WDTCSR), ZERO
.endm

main:
    rjmp start          ; rjmp dosahne diky wrap-around pres celou 8K flash

; --------------- MAIN ---------------

.org BOOTLOADER_START

start:
    wdr

    clr ZERO

    out _SFR_IO_ADDR(MCUSR), ZERO   ; smazat priznaky resetu (nutne pred vypnutim WDT)

    DISABLE_WATCHDOG

    ldi r16, hi8(RAMEND)            ; inicializace zasobniku
    out _SFR_IO_ADDR(SPH), r16
    ldi r16, lo8(RAMEND)
    out _SFR_IO_ADDR(SPL), r16

    cli

    sbi _SFR_IO_ADDR(DDRB), 1           ; debug LED dioda - vystup

; uvodni zablikani (5x dlouhy zablesk + dve kratka bliknuti)
; failed_delay pouziva a neobnovuje r18, r19, r20 - tady to jeste nevadi
    ldi TMP1, 5
start_blinker:
    DEBUG_LED_ON
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    DEBUG_LED_OFF
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    DEBUG_LED_ON
    rcall failed_delay
    DEBUG_LED_OFF
    rcall failed_delay
    DEBUG_LED_ON
    rcall failed_delay
    DEBUG_LED_OFF
    rcall failed_delay
    dec TMP1
    brne start_blinker

    DEBUG_LED_ON                        ; debug LED dioda - prijem bezi

; inicializace timeru 0 - normal mode, pouze pocitani 0-255, bez preruseni
    ldi TMP1, TIMER_PRESCALER
    out _SFR_IO_ADDR(TCCR0A), ZERO
    out _SFR_IO_ADDR(TIMSK0), ZERO
    out _SFR_IO_ADDR(OCR0A),  ZERO
    out _SFR_IO_ADDR(TCCR0B), TMP1      ; prescaler - delicka; timto se timer spusti
    RESET_TIMER

    clr RX_PAGES_REMAIN                 ; stranek k zapsani - nastavi se prvni strankou
main_loop:
    rcall receive_data                  ; nacteme a zapiseme dalsi stranku
    rjmp main_loop

; ----------------------------- CTENI bez preruseni -----------------------------
; Cteme stav RX pinu kazdych cca 62.5 uS - aktivne cekame, az prijde cas,
; protoze kod bezi v bootloaderu a pouziti preruseni je problematicke
; (bude ho chtit uzivatel).
;
; T flag = _rxActive: 0 = hledame START symbol, 1 = prijimame zpravu.
;
; RX_BUF_LEN slouzi jako stav prijmu zpravy:
;   0xFF   -> cekame 1. byte hlavicky (ZH - horni byte adresy stranky)
;   0xFE   -> cekame 2. byte hlavicky (ZL - dolni byte adresy stranky)
;   0xFD   -> cekame 3. byte hlavicky (index zpravy, klesa k 1)
;   65 - 2 -> datove byty stranky (64 bytu)
;   1      -> CRC byte
;
; Navrat: po uspesnem prijmu a zapisu jedne kompletni stranky, nebo po
; zahozeni vadne / neocekavane zpravy - volajici v obou pripadech vola
; receive_data znovu.
; Pri timeoutu rozepsaneho prenosu se skace na failed (bez navratu), po
; posledni strance se skace primo do nahraneho programu.

; konstanty softwarove PLL - hodnoty z RadioHead RH_ASK
#define RH_ASK_RAMP_TRANSITION 80   /* polovina rampy */
#define RH_ASK_RX_RAMP_LEN 160      /* delka rampy = 8 vzorku po 20 */
#define RH_ASK_RAMP_INC 20          /* zakladni krok rampy na jeden vzorek */
#define RH_ASK_RAMP_ADJUST 9        /* korekce rampy pri detekovane hrane */

; ------------------------------------------------
; RECEIVE DATA
; r24 pouzivame jako temp pro ulozeni aktualniho stavu pinu
; r25 pomocny pouzivame pro rekonstrukci bytu ze dvou 4bitovych nibblu
receive_data:
    clr RX_INTEGRATOR
    clr RX_PLL_RAMP
    clr RX_BITS_LOW                     ; at stare bity nevytvori falesny START
    clr RX_BITS_HIGH
    in RX_LAST_PIN_STATE, _SFR_IO_ADDR(RH_ASK_RX_PIN)
    clt                                 ; T = _rxActive = false

wait_for_next_read_timer_tick:
    in r24, _SFR_IO_ADDR(TCNT0)
    cpi r24, TIMER_READ_NTICKS
    brcs wait_for_next_read_timer_tick

    RESET_TIMER

    in r24, _SFR_IO_ADDR(RH_ASK_RX_PIN) ; aktualni stav PINu
    sbrc r24, RH_ASK_RX_BIT
    inc RX_INTEGRATOR                   ; hlasovani o hodnote bitu

if_edge_change:
        eor RX_LAST_PIN_STATE, r24      ; nenulovy RX bit = zmena stavu pinu
        sbrs RX_LAST_PIN_STATE, RH_ASK_RX_BIT
        rjmp always_inc_pll
    edge_change_detected: ; (rxSample != _rxLastSample)
        ; hrana prisla drive/pozdeji, nez cekame - dorovname rampu;
        ; spolu s +20 nize: retard = +11, advance = +29 (jako v RH_ASK)
        cpi RX_PLL_RAMP, RH_ASK_RAMP_TRANSITION
        brlo pll_retard
    pll_advance:
        subi RX_PLL_RAMP, -RH_ASK_RAMP_ADJUST ; pozor --x -> +x
        rjmp always_inc_pll
    pll_retard:
        subi RX_PLL_RAMP, RH_ASK_RAMP_ADJUST

    always_inc_pll: ; zakladni krok rampy - nastane vzdy, +20
        subi RX_PLL_RAMP, -RH_ASK_RAMP_INC ; pozor --x -> +x
edge_endif:

    mov RX_LAST_PIN_STATE, r24 ; ulozime aktualni stav pinu pro pristi vzorek

if_ramp:
    cpi RX_PLL_RAMP, RH_ASK_RX_RAMP_LEN
if_ramp_not_finished:
    brlo wait_for_next_read_timer_tick
if_ramp_finished: ; (_rxPllRamp >= RH_ASK_RX_RAMP_LEN) - mame cely bit
    ; rxBits >>= 1 - v puvodni RH_ASK
    ; my mame obracene nez v RH_ASK: rxBits <<= 1
    lsl RX_BITS_LOW
    rol RX_BITS_HIGH

    cpi RX_INTEGRATOR, 5 ; if (_rxIntegrator >= 5) - vetsina z 8 vzorku byla 1
    brlo not_adding_one
    ori RX_BITS_LOW, 0x01 ; nastavime nejnizsi bit - opacne nez v RH_ASK
not_adding_one:
    subi RX_PLL_RAMP, RH_ASK_RX_RAMP_LEN ; _rxPllRamp -= RH_ASK_RX_RAMP_LEN
    clr RX_INTEGRATOR ; pripravime RX_INTEGRATOR na dalsi bitove hlasovani

    ; --- timeout rozepsaneho prenosu: pocitame prijate bity (2000 za sekundu) ---
    ; bezi jen kdyz je flash rozepsana; citac se nuluje zapisem kazde stranky
    ; (tst, adiw ani dec nemeni T flag)
    tst RX_PAGES_REMAIN
    breq timeout_endif
    adiw RX_TIMEOUT_BITS, 1
    brne timeout_endif
    dec RX_TIMEOUT_CNT
    brne timeout_endif
    rjmp failed         ; ocekavana stranka neprisla - vse smazat a zacit znovu
timeout_endif:

if_rx_active:
    brts rx_is_active ; tady nemuzeme skocit az na rx_is_not_active, protoze je moc daleko
    rjmp rx_is_not_active
    rx_is_active:
        dec RX_BITS_COUNT_REMAINS
        brne wait_for_next_read_timer_tick
    all_12_bits_read: ; _rxBitCount == 12 - mame dva 6bitove symboly
    ; uint8_t this_byte = (symbol_6to4(_rxBits & 0x3f)) << 4 | symbol_6to4(_rxBits >> 6);

    andi RX_BITS_HIGH, 0xF ; vycistime srot z minula a ponechame jen 4 dolni bity

    mov r24, RX_BITS_LOW
    andi r24, 0x3F ; nechame jen spodnich 6 bitu - pozdeji vyslany symbol

    rcall code_to_nibble
    sbrc r24, 4    ; 0x10 = neplatny symbol - zpravu hned zahodime
    rjmp rx_error
    mov r25, r24   ; dolni nibble vysledneho bytu

    ; posuneme horni dva bity RX_BITS_LOW do dolnich 2 bitu RX_BITS_HIGH
    lsl RX_BITS_LOW
    rol RX_BITS_HIGH
    lsl RX_BITS_LOW
    rol RX_BITS_HIGH

    mov r24, RX_BITS_HIGH ; drive vyslany symbol - horni nibble
    rcall code_to_nibble
    sbrc r24, 4    ; 0x10 = neplatny symbol - zpravu hned zahodime
    rjmp rx_error
    swap r24
    or r25, r24 ; v r25 mame nyni kompletni rekonstruovany byte

    mov r24, r25
    rcall calc_crc ; pricte byte do CRC; r24 je pak zase k dispozici

    ; --- stavovy automat hlavicky podle RX_BUF_LEN (viz popis vyse) ---
    cpi RX_BUF_LEN, 0xFF ; zatim jsme nic neprecetli - 1. byte hlavicky
    brne after_header_1
    mov ZH, r25          ; horni byte adresy stranky
    rjmp continue_next_byte ; dekrementuje i RX_BUF_LEN

after_header_1:
    cpi RX_BUF_LEN, 0xFE ; je to druhy byte hlavicky?
    brne after_header_Z
    mov ZL, r25          ; dolni byte adresy stranky
    ; kontrola adresy: zarovnana na stranku a pod bootloaderem
    andi r25, SPM_PAGE_LEN - 1
    brne goto_rx_error
    mov r24, ZH          ; ZH bez priznaku prvni zpravy (r24 je tu volny)
    andi r24, ~(1 << FIRST_MSG_BIT) & 0xFF
    cpi r24, hi8(BOOTLOADER_START)
    brsh goto_rx_error
    rjmp continue_next_byte ; dekrementuje i RX_BUF_LEN

after_header_Z:
    cpi RX_BUF_LEN, 0xFD ; je to treti byte hlavicky - index zpravy?
    brne after_header_done

    tst r25              ; index 0 je neplatny (posledni stranka ma index 1)
    breq goto_rx_error

    ; index si jen zapamatujeme - vyhodnoti se az po overeni CRC
    ; (message_is_correct), hlavicka zatim neni duveryhodna. I zpravu
    ; s neocekavanym indexem docteme celou, at zustaneme v synchronizaci
    ; a jeji data nevytvori falesny START symbol.
    mov RX_MSG_INDEX, r25
    ldi RX_BUF_LEN, 66 ; 64 bytu stranka + 1 CRC + 1 protoze se za chvili odecte
    rjmp continue_next_byte
goto_rx_error:
    rjmp rx_error        ; vadna hlavicka

after_header_done:                        ; hlavicka je kompletni - datove byty stranky
    sbrc RX_BUF_LEN, 0                    ; lichy citac (65, 63, ...) = prvni byte wordu
    rjmp not_word_aligned_have_first_byte
    mov SPM_WORD_HIGH, r25                ; mame kompletni word - ulozime ho
    ldi r25, (1 << SPMEN)                 ; SPM: zapis wordu do temp bufferu stranky
    out _SFR_IO_ADDR(SPMCSR), r25
    spm                                   ; slovo v bufferu vybiraji bity Z[5:1]
    rjmp prepare_read_next_data_byte
not_word_aligned_have_first_byte:
    mov SPM_WORD_LOW, r25
prepare_read_next_data_byte:
    adiw ZL, 1                            ; posuneme Z na dalsi byte ve strance
    ; pozn.: touto cestou projde i CRC byte (RX_BUF_LEN == 1, lichy) - zapise
    ; se neskodne jen do SPM_WORD_LOW; Z je pak zacatek stranky + 65
continue_next_byte:
    dec RX_BUF_LEN
    breq buffer_is_completely_read
    ldi RX_BITS_COUNT_REMAINS, 12         ; dalsi byte = dalsich 12 bitu
    rjmp wait_for_next_read_timer_tick
buffer_is_completely_read:
    tst CRC ; po zapocitani prijateho CRC bytu musi byt CRC = 0
    breq message_is_correct

rx_error:
    ; Vadna nebo neocekavana zprava - tise ji zahodime, vysilac ji zopakuje.
    ; Docasny buffer stranky muze byt (castecne) naplneny a kazde slovo v nem
    ; jde zapsat jen jednou - pred dalsim pokusem ho musime vycistit.
    ldi TMP1, (1 << CTPB) | (1 << SPMEN)
    out _SFR_IO_ADDR(SPMCSR), TMP1
    spm
    ret ; zpet do main_loop - receive_data zacne znovu hledat START symbol

failed:
    ; Timeout rozepsaneho prenosu - program ve flashi je nekompletni.
    ; Smazeme celou aplikacni cast (od stranky 0 az k bootloaderu) a nechame
    ; jen bootloader, at to zkusi znovu. Po resetu CPU "projde" smazanou
    ; flashi (0xFFFF) az k bootloaderu.
    clr ZL
    clr ZH
    cli                             ; uz by melo byt - pro jistotu

clean_failed_program:
    DEBUG_LED_ON

    rcall failed_delay              ; blikame, at je selhani videt

    ldi TMP1, (1 << PGERS) | (1 << SPMEN) ; smaz stranku na adrese Z
    out _SFR_IO_ADDR(SPMCSR), TMP1
    spm
    rcall wait_for_flash            ; pouziva a neobnovuje TMP1 (r24)

    DEBUG_LED_OFF

    ldi TMP1, SPM_PAGE_LEN
    add ZL, TMP1
    adc ZH, ZERO                    ; Z = dalsi stranka
    cpi ZH, hi8(BOOTLOADER_START)   ; tady uz sedi bootloader, tam nesmime zapisovat
    brlo clean_failed_program

    ; mame smazano - nasadime watchdog a pockame si na RESET (za ~2 s)
    ldi TMP1, (1 << WDCE) | (1 << WDE)
    ldi TMP2, (1 << WDE) | (1 << WDP2) | (1 << WDP1) | (1 << WDP0)
    out _SFR_IO_ADDR(WDTCSR), TMP1
    out _SFR_IO_ADDR(WDTCSR), TMP2
    wdr

wait_for_watchdog_reset:
    ; nekonecna smycka; POZOR: "rjmp ." tento avr-as prelozi jako skok
    ; na NASLEDUJICI instrukci, proto je nutny label
    rjmp wait_for_watchdog_reset

; zpozdeni cca 50 ms pri 8 MHz
; pouziva a neobnovuje r18, r19, r20
failed_delay:
    ldi  r18, 3
    ldi  r19, 8
    ldi  r20, 120
failed_delay_L1:
    dec  r20
    brne failed_delay_L1
    dec  r19
    brne failed_delay_L1
    dec  r18
    brne failed_delay_L1
    ret

message_is_correct: ; zapiseme pripravenou stranku do flash
    clt ; _rxActive = false
    ; Z je nyni zacatek stranky + 65 (64 datovych bytu + CRC byte),
    ; vratime ho na zacatek stranky (sbiw umi odecist max 63)
    sbiw ZL, 63
    sbiw ZL, 2

    ; CRC sedi - teprve ted verime hlavicce a rozhodneme, jestli zpravu chceme
    tst RX_PAGES_REMAIN
    brne expect_next_message
    ; prenos jeste nezacal: bereme jen zpravu s priznakem prvni zpravy
    sbrs ZH, FIRST_MSG_BIT
    rjmp rx_error
    rjmp message_accepted
expect_next_message:
    ; prenos bezi: bereme jen ocekavany index, ostatni (duplikaty, jine kolo
    ; opakovani vcetne znovu vyslane prvni zpravy) ignorujeme
    cp RX_PAGES_REMAIN, RX_MSG_INDEX
    breq message_accepted
    rjmp rx_error
message_accepted:
    andi ZH, ~(1 << FIRST_MSG_BIT) & 0xFF ; z adresy odstranime priznak
    ; U prvni zpravy tim nastavime pocet stranek, u dalsich je hodnota stejna.
    ; Od teto chvile je RX_PAGES_REMAIN != 0 = flash je rozepsana.
    mov RX_PAGES_REMAIN, RX_MSG_INDEX
    ; nova stranka = novy timeout
    clr RX_TIMEOUT_BITS
    clr r29
    ldi RX_TIMEOUT_CNT, RX_TIMEOUT_UNITS

    ldi TMP1, (1 << PGERS) | (1 << SPMEN) ; smaz stranku
    out _SFR_IO_ADDR(SPMCSR), TMP1
    spm
    rcall wait_for_flash

    ldi TMP1, (1 << PGWRT) | (1 << SPMEN) ; zapis temp buffer do stranky
    out _SFR_IO_ADDR(SPMCSR), TMP1
    spm
    rcall wait_for_flash

    dec RX_PAGES_REMAIN
    breq bootloader_finished_properly
    ret ; zpet do main_loop - pokracujeme dalsi zpravou

; aktivni cekani, az flash dokonci probihajici SPM operaci
; pouziva a neobnovuje TMP1 (r24)
wait_for_flash:
    in TMP1, _SFR_IO_ADDR(SPMCSR)
    sbrc TMP1, SPMEN ; je SPMEN porad 1?
    rjmp wait_for_flash
    ret

bootloader_finished_properly:
    ; A konec damy a panove, loucime se a odchazime do nacteneho programu
    ldi  ZL, 0
    ldi  ZH, 0
    ijmp ; skok na adresu 0 - sbohem, zase nekdy

rx_is_not_active:
    ; dokud jsme jen tady, muzeme se jeste vratit do puvodniho kodu -
    ; do flash zatim nebylo zasazeno; cekame, az poslednich 12 prijatych
    ; bitu utvori START symbol
    cpi RX_BITS_LOW, lo8(START_SYMBOL) ; 'U'
    brne endif_ramp ; zatim nemame - wait_for_next_read_timer_tick je pro brne daleko

    cpi RX_BITS_HIGH, hi8(START_SYMBOL) ; 'F'
    brne endif_ramp ; zatim nemame - wait_for_next_read_timer_tick je pro brne daleko

    ; hura aktivujeme cteni, ale uz neni cesty zpet
    set_active_state:
        set ; nastavime T bit -> _rxActive = true
        clr CRC ; pripravime si CRC pro zpravu
        ldi RX_BITS_COUNT_REMAINS, 12
        ldi RX_BUF_LEN, 0xFF ; stav: cekame 1. byte hlavicky (ZH)

endif_ramp:
    rjmp wait_for_next_read_timer_tick

; ----------------------------------------------------------------------------
; CODE_TO_NIBBLE - prevod 6bitoveho symbolu v r24 na 4bitovy nibble v r24
;
; Tabulka nibbles je vzestupne serazena a toho hledani vyuziva:
; cp nastavi C, kdyz je polozka < hledany kod, a inc C nemeni - brlo tedy
; pokracuje jen dokud jsme hledany kod jeste nemohli minout. Jakmile
; polozka hledany kod preskoci (nejpozdeji zarazka 0xFF), vratime 0x10.
; Volajici neplatny symbol (bit 4 vysledku) hned vyhodnoti jako chybu.
;
; r23 (CRC) a r25 se docasne pouzivaji, proto je ulozime; Z drzi adresu
; pro SPM, takze ho musime ulozit take.
code_to_nibble:
    push r23 ; tohle by slo optimalizovat vhodnou volbou registru
    push r25 ; tohle by slo optimalizovat vhodnou volbou registru
    push ZL
    push ZH
    ldi ZL, lo8(nibbles)
    ldi ZH, hi8(nibbles)
    clr r23

code_to_nibble_search:
    lpm r25, z+
    cp r25, r24                ; C = (polozka < hledany kod); breq/inc C nemeni
    breq nibble_found
    inc r23
    brlo code_to_nibble_search ; hledame dal, dokud jsme kod nemohli minout
    ldi r23, 0x10              ; kod v tabulce neni - vratime neplatnou hodnotu
nibble_found:
    mov r24, r23
    pop ZH
    pop ZL
    pop r25
    pop r23
    ret

; ----------------------------------------------------------------------------
; CALC_CRC - pricte byte v r24 do prubezneho CRC v r23
; CRC-8/Maxim (Dallas 1-Wire), reflektovany polynom 0x8C.
; Zprava se zapocitanym vlastnim CRC bytem musi dat vysledek 0.
calc_crc: ; (CRC, r24: data) -> CRC
    push    r18
    push    r19
    push    r25
    eor     CRC, r24
    ldi     r25, 8          ; 8 bitu
    ldi     r18, 0x8C       ; polynom
calc_crc_loop:
    mov     r19, CRC
    lsr     CRC
    sbrc    r19, 0          ; byl nejnizsi bit 1?
    eor     CRC, r18
    dec     r25
    brne    calc_crc_loop
    pop     r25
    pop     r19
    pop     r18
    ret

; kodovaci tabulka 4b -> 6b z RadioHead (symboly s vyvazenym poctem 0 a 1);
; index v tabulce = dekodovany nibble, tabulka je vzestupne serazena
nibbles:
    .byte 0xd, 0xe, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c
    .byte 0x23, 0x25, 0x26, 0x29, 0x2a, 0x2c, 0x32, 0x34, 0xFF ; 0xFF zarazka
