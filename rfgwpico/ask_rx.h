// 433 MHz receiver (plain C port of the receiving part of RadioHead RH_ASK).
// The decoder is hardware independent: call ask_rx_sample() 8 times per bit
// (every 62.5 us at 2000 bps) with the level of the data pin.
#ifndef ASK_RX_H
#define ASK_RX_H
#include <stdbool.h>
#include <stdint.h>

#define ASK_SPEED        2000
#define ASK_SAMPLE_HZ    (ASK_SPEED * 8)
#define ASK_MAX_FRAME    32      // count + 4 header + data + 2 FCS

typedef struct {
    uint8_t len;                 // bytes in data[]: to,from,id,flags,payload...
    uint8_t data[ASK_MAX_FRAME];
} ask_frame_t;

void ask_rx_init(void);
// One sample; call from one thread/core only.
void ask_rx_sample(bool level);
// Fetches the next valid (CRC OK) frame; may run on the other core.
bool ask_rx_get(ask_frame_t *f);
#endif
