// Podmnozina protokolu STK500v1 (jako ArduinoISP) pro "avrdude -c stk500v1".
#ifndef STK500_H
#define STK500_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define STK_MAX_PAGE  256
#define STK_BUF_SIZE  (STK_MAX_PAGE + 8)

typedef void (*stk_write_fn)(const uint8_t *data, size_t len);

typedef struct {
    stk_write_fn write;
    uint8_t  buf[STK_BUF_SIZE];     // rozpracovany prikaz
    size_t   len;
    uint16_t address;               // flash: ve slovech, EEPROM: v bajtech
    uint16_t page_size;             // stranka flash v bajtech (SET_DEVICE)
    bool     progmode;
} stk500_t;

// Vynuluje stav protokolu; write dostava vsechny bajty odpovedi.
void stk500_init(stk500_t *s, stk_write_fn write);
// Zpracuje jeden prijaty bajt. Jakmile je prikaz kompletni (vcetne ukoncovaciho
// 0x20), provede ho a pres write posle odpoved.
void stk500_feed(stk500_t *s, uint8_t byte);

// Opusti programovaci rezim a zahodi rozpracovany prikaz (odpojeni klienta).
void stk500_reset(stk500_t *s);

#endif
