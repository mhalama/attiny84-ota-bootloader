#include <string.h>
#include "ask_rx.h"

#define RAMP_LEN      160
#define RAMP_INC      (RAMP_LEN / 8)
#define RAMP_TRANS    (RAMP_LEN / 2)
#define RAMP_ADJUST   9
#define RAMP_RETARD   (RAMP_INC - RAMP_ADJUST)
#define RAMP_ADVANCE  (RAMP_INC + RAMP_ADJUST)
#define START_SYMBOL  0xb38
#define RING          8           // power of two

static const uint8_t symbols[16] = {
    0x0d, 0x0e, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c,
    0x23, 0x25, 0x26, 0x29, 0x2a, 0x2c, 0x32, 0x34
};

static uint8_t  pll_ramp, last_sample, integrator, active, bit_count, count;
static uint16_t bits;
static uint8_t  buf[ASK_MAX_FRAME];
static uint8_t  buf_len;

static ask_frame_t ring[RING];
static volatile uint8_t head, tail;

static uint16_t crc_update(uint16_t crc, uint8_t d) {
    d ^= (uint8_t)crc;
    d ^= d << 4;
    return (uint16_t)(((uint16_t)d << 8 | (crc >> 8)) ^ (d >> 4) ^ ((uint16_t)d << 3));
}

static uint8_t sym6to4(uint8_t s) {
    for (uint8_t i = 0; i < 16; i++)
        if (symbols[i] == s) return i;
    return 0xff;
}

void ask_rx_init(void) {
    pll_ramp = last_sample = integrator = active = bit_count = buf_len = 0;
    bits = 0;
    head = tail = 0;
}

static void frame_done(void) {
    uint16_t crc = 0xffff;
    for (uint8_t i = 0; i < buf_len; i++) crc = crc_update(crc, buf[i]);
    if (crc != 0xf0b8) return;                      // CRC CCITT residue
    uint8_t next = (head + 1) & (RING - 1);
    if (next == tail) return;                       // ring full, drop
    ask_frame_t *f = &ring[head];
    f->len = buf_len - 3;                           // without count and FCS
    memcpy(f->data, buf + 1, f->len);
    __sync_synchronize();
    head = next;
}

void ask_rx_sample(bool level) {
    if (level) integrator++;
    if (level != last_sample) {
        pll_ramp += pll_ramp < RAMP_TRANS ? RAMP_RETARD : RAMP_ADVANCE;
        last_sample = level;
    } else {
        pll_ramp += RAMP_INC;
    }
    if (pll_ramp < RAMP_LEN) return;

    bits >>= 1;
    if (integrator >= 5) bits |= 0x800;
    pll_ramp -= RAMP_LEN;
    integrator = 0;

    if (active) {
        if (++bit_count < 12) return;
        bit_count = 0;
        uint8_t hi = sym6to4(bits & 0x3f), lo = sym6to4(bits >> 6);
        if (hi == 0xff || lo == 0xff) { active = 0; return; }
        uint8_t b = (uint8_t)(hi << 4 | lo);
        if (buf_len == 0) {                         // first byte = length
            count = b;
            if (count < 7 || count > ASK_MAX_FRAME) { active = 0; return; }
        }
        buf[buf_len++] = b;
        if (buf_len >= count) { active = 0; frame_done(); }
    } else if (bits == START_SYMBOL) {
        active = 1;
        bit_count = 0;
        buf_len = 0;
    }
}

bool ask_rx_get(ask_frame_t *f) {
    if (tail == head) return false;
    *f = ring[tail];
    __sync_synchronize();
    tail = (tail + 1) & (RING - 1);
    return true;
}
