/* Blinking LED on PB1 (ATtiny84, 8 MHz): 0.5 s on, 0.5 s off.
 * In the background it waits for the launch message from the IR receiver (PB2) and starts the bootloader. */
#include <avr/interrupt.h>
#include <avr/io.h>
#include <avr/pgmspace.h>
#include <util/delay.h>

#include "bootloader_api.h"

/* Program description for IRSendHex: the flash image is searched for the "APPINFO1"
 * marker, followed by the name and version, both ASCII padded with zeros (and also
 * terminated by them). The digit in the marker is the version of this format. */
struct app_info {
    char magic[8];              /* without a terminating zero */
    char name[16];              /* at most 15 characters */
    char version[8];            /* at most 7 characters */
};

/* "used": the program does not read the structure, the compiler would otherwise drop it */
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
    DDRB |= _BV(PB1);           /* PB1 as output */
    boot_ir_init(&ir);
    sei();

    for (;;) {
        PORTB ^= _BV(PB1);      /* toggles the LED */
        _delay_ms(150);
    }
}
