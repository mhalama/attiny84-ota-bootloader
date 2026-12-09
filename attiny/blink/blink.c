/* Blikání LED na PB1 (ATtiny84, 8 MHz): 0,5 s svítí, 0,5 s nesvítí.
 * Na pozadí čeká na zavaděč z IR přijímače (PB2) a spustí bootloader. */
#include <avr/interrupt.h>
#include <avr/io.h>
#include <avr/pgmspace.h>
#include <util/delay.h>

#include "bootloader_api.h"

/* Popis programu pro IRSendHex: ve flash obrazu se hledá značka "APPINFO1",
 * za ní následuje jméno a verze, obojí ASCII doplněné nulami (a jimi i
 * ukončené). Číslice ve značce je verze tohoto formátu. */
struct app_info {
    char magic[8];              /* bez ukončovací nuly */
    char name[16];              /* nejvýše 15 znaků */
    char version[8];            /* nejvýše 7 znaků */
};

/* "used": program strukturu nečte, překladač by ji jinak vypustil */
static const struct app_info app_info PROGMEM __attribute__((used)) = {
    .magic = "APPINFO1",
    .name = "blink",
    .version = "1.0",
};

static struct boot_ir_state ir;

ISR(TIM1_COMPA_vect)
{
    if (boot_ir_sample(&ir))
        boot_start();
}

int main(void)
{
    DDRB |= _BV(PB1);           /* PB1 jako výstup */
    boot_ir_init(&ir);
    sei();

    for (;;) {
        PORTB ^= _BV(PB1);      /* překlopí LED */
        _delay_ms(150);
    }
}
