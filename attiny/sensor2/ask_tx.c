#include <avr/io.h>
#include <avr/pgmspace.h>
#include <util/delay.h>
#include "ask_tx.h"

#define PREAMBLE_LEN 8
#define HEADER_LEN   4
#define BUF_LEN      (PREAMBLE_LEN + 2 * (1 + HEADER_LEN + ASK_MAX_MSG + 2))

/* 4b -> 6b symbols, identical to RH_ASK */
static const uint8_t symbols[16] PROGMEM = {
    0x0d, 0x0e, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c,
    0x23, 0x25, 0x26, 0x29, 0x2a, 0x2c, 0x32, 0x34
};
static const uint8_t preamble[PREAMBLE_LEN] PROGMEM = {
    0x2a, 0x2a, 0x2a, 0x2a, 0x2a, 0x2a, 0x38, 0x2c
};

static uint8_t buf[BUF_LEN];     /* one 6-bit symbol per byte */
static uint8_t n;                /* symbols in buf */
static uint16_t crc;

static void put(uint8_t b)
{
    /* CRC-16 CCITT update (same as RHcrc_ccitt_update / avr-libc) */
    uint8_t d = b ^ (uint8_t)crc;
    d ^= d << 4;
    crc = ((uint16_t)d << 8 | (crc >> 8)) ^ (d >> 4) ^ ((uint16_t)d << 3);

    buf[n++] = pgm_read_byte(&symbols[b >> 4]);
    buf[n++] = pgm_read_byte(&symbols[b & 0x0f]);
}

void ask_init(void)
{
    PORTB &= ~(_BV(ASK_TX_PIN) | _BV(ASK_LED_PIN));
    DDRB  |=  _BV(ASK_TX_PIN) | _BV(ASK_LED_PIN);
}

uint8_t ask_send(uint8_t to, uint8_t from, uint8_t id, uint8_t flags,
                 const uint8_t *data, uint8_t len)
{
    uint8_t i, b, sym;

    if (len > ASK_MAX_MSG) return 0;

    for (i = 0; i < PREAMBLE_LEN; i++) buf[i] = pgm_read_byte(&preamble[i]);
    n = PREAMBLE_LEN;
    crc = 0xffff;
    put(len + HEADER_LEN + 3);          /* byte count incl. header + FCS */
    put(to); put(from); put(id); put(flags);
    for (i = 0; i < len; i++) put(data[i]);
    {   /* FCS: ones complement, low byte first */
        uint16_t c = ~crc;
        buf[n++] = pgm_read_byte(&symbols[(c >> 4) & 0x0f]);
        buf[n++] = pgm_read_byte(&symbols[c & 0x0f]);
        buf[n++] = pgm_read_byte(&symbols[(c >> 12) & 0x0f]);
        buf[n++] = pgm_read_byte(&symbols[(c >> 8) & 0x0f]);
    }

    /* Timer1 CTC at the bit rate; polled, so no ISR is needed. */
    PRR &= ~_BV(PRTIM1);
    TCCR1A = 0;
    TCCR1B = _BV(WGM12) | _BV(CS10);
    OCR1A  = (uint16_t)(F_CPU / ASK_SPEED - 1);
    TCNT1  = 0;
    TIFR1  = _BV(OCF1A);

    PORTB |= _BV(ASK_LED_PIN);
    _delay_ms(5);                       /* transmitter settle */

    for (i = 0; i < n; i++) {
        sym = buf[i];
        for (b = 0; b < 6; b++) {       /* LSB first */
            while (!(TIFR1 & _BV(OCF1A))) ;
            TIFR1 = _BV(OCF1A);
            if (sym & 1) PORTB |= _BV(ASK_TX_PIN);
            else         PORTB &= ~_BV(ASK_TX_PIN);
            sym >>= 1;
        }
    }
    while (!(TIFR1 & _BV(OCF1A))) ;     /* hold last bit for full period */

    PORTB &= ~(_BV(ASK_TX_PIN) | _BV(ASK_LED_PIN));
    TCCR1B = 0;
    PRR |= _BV(PRTIM1);
    return 1;
}
