#include <avr/io.h>
#include <util/delay.h>
#include "proto.h"
#include "vbat.h"

static uint16_t convert(void)
{
    ADCSRA |= _BV(ADSC);
    while (ADCSRA & _BV(ADSC)) ;
    return ADC;
}

uint8_t vbat_read(void)
{
    uint16_t adc, v;

    PRR &= ~_BV(PRADC);
    ADMUX  = _BV(MUX5) | _BV(MUX0);     /* input 1.1 V, reference VCC */
    ADCSRA = _BV(ADEN) | _BV(ADPS2) | _BV(ADPS1);   /* 8 MHz / 64 */
    _delay_ms(2);                       /* bandgap settle */
    convert();                          /* first result is discarded */
    adc = convert();
    ADCSRA = 0;                         /* off, saves power in sleep */
    PRR |= _BV(PRADC);

    if (!adc) return 255;
    v = (BANDGAP_MV * 1024 / adc + PROTO_VBAT_MV / 2) / PROTO_VBAT_MV;
    return v > 255 ? 255 : v;
}
