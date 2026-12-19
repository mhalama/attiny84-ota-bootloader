#include <avr/io.h>
#include <util/delay.h>
#include "dht22.h"
#include "proto.h"

/* wait until pin == level; returns 0 on timeout (~max_us) */
static uint8_t wait_level(uint8_t level, uint8_t max_us)
{
    while (((PINA >> DHT_PIN) & 1) != level) {
        if (!max_us--) return 0;
        _delay_us(1);
    }
    return 1;
}

uint8_t dht22_read(int16_t *temp, uint16_t *hum)
{
    uint8_t d[5] = {0, 0, 0, 0, 0}, i, ok = 0, sreg = SREG;

    DDRA  |= _BV(DHT_PIN);              /* start pulse: pull low >= 1 ms */
    PORTA &= ~_BV(DHT_PIN);
    _delay_ms(2);

    __asm__ volatile("cli" ::: "memory");
    DDRA  &= ~_BV(DHT_PIN);             /* release, pull-up takes the line */
    PORTA |= _BV(DHT_PIN);
    _delay_us(10);

    /* response: low 80 us, high 80 us, then the first bit's low phase */
    if (wait_level(0, 100) && wait_level(1, 100) && wait_level(0, 100)) {
        ok = 1;
        for (i = 0; i < 40 && ok; i++) {
            if (!wait_level(1, 100)) { ok = 0; break; }
            _delay_us(40);              /* '0' ~27 us high, '1' ~70 us */
            d[i >> 3] = (d[i >> 3] << 1) | ((PINA >> DHT_PIN) & 1);
            if (i < 39 && !wait_level(0, 100)) ok = 0;
        }
    }
    SREG = sreg;
    return ok && dht22_decode(d, temp, hum);
}
