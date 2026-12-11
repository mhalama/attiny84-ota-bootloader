/* Transmit-only port of RadioHead RH_ASK (433 MHz ASK, e.g. STX882) for
 * ATtiny84, in plain C. Wire-compatible with RH_ASK receivers:
 * 4b6b symbols, 8-symbol preamble, header(to,from,id,flags), CRC-16 CCITT. */
#ifndef ASK_TX_H
#define ASK_TX_H
#include <stdint.h>

#ifndef F_CPU
#define F_CPU 8000000UL
#endif
#ifndef ASK_SPEED
#define ASK_SPEED 2000          /* bits per second, same as RH_ASK default */
#endif
#ifndef ASK_MAX_MSG
#define ASK_MAX_MSG 16          /* max payload bytes (RAM limited) */
#endif

/* Pins (PORTB): data to STX882 DATA, LED indicator */
#define ASK_TX_PIN   PB0
#define ASK_LED_PIN  PB1        /* LED: lit while transmitting */

void ask_init(void);
/* Blocking send (~0.12 s for 8 bytes at 2000 bps). Returns 0 on bad length. */
uint8_t ask_send(uint8_t to, uint8_t from, uint8_t id, uint8_t flags,
                 const uint8_t *data, uint8_t len);
#endif
