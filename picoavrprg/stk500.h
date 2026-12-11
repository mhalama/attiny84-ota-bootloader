// Subset of the STK500v1 protocol (like ArduinoISP) for "avrdude -c stk500v1".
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
    uint8_t  buf[STK_BUF_SIZE];     // command being assembled
    size_t   len;
    uint16_t address;               // flash: in words, EEPROM: in bytes
    uint16_t page_size;             // flash page in bytes (SET_DEVICE)
    bool     progmode;
} stk500_t;

// Resets the protocol state; write receives all reply bytes.
void stk500_init(stk500_t *s, stk_write_fn write);
// Processes one received byte. Once the command is complete (including the terminating
// 0x20), executes it and sends the reply through write.
void stk500_feed(stk500_t *s, uint8_t byte);

// Leaves programming mode and discards the unfinished command (client disconnect).
void stk500_reset(stk500_t *s);

#endif
