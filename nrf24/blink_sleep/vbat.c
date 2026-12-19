#include <avr/io.h>
#include <util/delay.h>
#include "bootloader_api.h"
#include "vbat.h"

static uint16_t convert(void)
{
    ADCSRA |= _BV(ADSC);
    while (ADCSRA & _BV(ADSC))
        ;
    return ADC;
}

uint8_t vbat_read(void)
{
    PRR &= ~_BV(PRADC);
    ADMUX  = _BV(MUX5) | _BV(MUX0);                     /* input 1.1 V, reference VCC */
    ADCSRA = _BV(ADEN) | _BV(ADPS1) | _BV(ADPS0);       /* 1 MHz / 8 */
    _delay_ms(2);                                       /* bandgap settle */
    convert();                                          /* the first result is discarded */
    uint16_t adc = convert();
    ADCSRA = 0;                                         /* off, saves power in sleep */
    PRR |= _BV(PRADC);

    if (!adc)
        return 255;
    uint16_t v = (BANDGAP_MV * 1024 / adc + EVENT_VBAT_MV / 2) / EVENT_VBAT_MV;
    return v > 255 ? 255 : v;
}
