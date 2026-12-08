/* Blikání LED na PB1 (ATtiny84, 8 MHz): 0,5 s svítí, 0,5 s nesvítí.
 * Na pozadí čeká na zavaděč z IR přijímače (PB2) a spustí bootloader. */
#include <avr/interrupt.h>
#include <avr/io.h>
#include <util/delay.h>

#include "bootloader_api.h"

static struct boot_ir_state ir;

ISR(TIM1_COMPA_vect)
{
    if (boot_ir_sample(&ir))
        boot_start();
}

int main(void)
{
    DDRB |= _BV(PB2);           /* PB2 jako výstup */
    boot_ir_init(&ir);
    sei();

    for (;;) {
        PINB = _BV(PB2);        /* zápis 1 do PINx překlopí výstup */
        _delay_ms(500);
    }
}
