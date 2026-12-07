/* Blikání LED na PB1 (ATtiny84, 8 MHz): 0,5 s svítí, 0,5 s nesvítí. */
#include <avr/io.h>
#include <util/delay.h>

int main(void)
{
    DDRB |= _BV(PB1);           /* PB1 jako výstup */

    for (;;) {
        PINB = _BV(PB1);        /* zápis 1 do PINx překlopí výstup */
        _delay_ms(500);
    }
}
