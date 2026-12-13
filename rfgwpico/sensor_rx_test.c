// Host test: independent RH_ASK encoder -> 8 samples/bit with jitter -> decoder.
// Build and run: make test
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "ask_rx.h"
#include "sensor_msg.h"
#include "speck.h"
#include "keys.h"
#include "../attiny/sensor/proto.h"

static const uint8_t sym[16] = {0x0d,0x0e,0x13,0x15,0x16,0x19,0x1a,0x1c,
                                0x23,0x25,0x26,0x29,0x2a,0x2c,0x32,0x34};
static uint8_t bitsq[6000]; static int nb;
static void put_sym(uint8_t s) { for (int i = 0; i < 6; i++) bitsq[nb++] = (s >> i) & 1; }
static uint16_t crc;
static void put(uint8_t b) {
    uint8_t d = b ^ (uint8_t)crc; d ^= d << 4;
    crc = ((uint16_t)d << 8 | (crc >> 8)) ^ (d >> 4) ^ ((uint16_t)d << 3);
    put_sym(sym[b >> 4]); put_sym(sym[b & 15]);
}
static void encode(uint8_t from, uint8_t id, const uint8_t *p, int len) {
    nb = 0;
    const uint8_t pre[8] = {0x2a,0x2a,0x2a,0x2a,0x2a,0x2a,0x38,0x2c};
    for (int i = 0; i < 8; i++) put_sym(pre[i]);
    crc = 0xffff; put(len + 7); put(0xff); put(from); put(id); put(0);
    for (int i = 0; i < len; i++) put(p[i]);
    uint16_t c = ~crc;
    put_sym(sym[(c >> 4) & 15]); put_sym(sym[c & 15]);
    put_sym(sym[(c >> 12) & 15]); put_sym(sym[(c >> 8) & 15]);
}
static void feed(int jitter_pct) {
    for (int i = 0; i < 200; i++) ask_rx_sample(0);          // noise/silence
    for (int i = 0; i < nb; i++) {
        int n = 8 + (rand() % 100 < jitter_pct ? (rand() % 2 ? 1 : -1) : 0);
        for (int k = 0; k < n; k++) ask_rx_sample(bitsq[i]);
    }
    for (int i = 0; i < 200; i++) ask_rx_sample(0);
}
int main(void) {
    int fail = 0;
    ask_rx_init(); sensor_msg_reset();
    uint8_t pkt[PROTO_LEN];
    proto_build(SENSOR_KEY, 1234, 7, EV_DIN | EV_TIMER, ST_DIN | ST_TEMP_OK, -123, 456, 150, pkt);
    for (int pass = 0; pass < 2; pass++) {
        encode(7, 0xd2, pkt, PROTO_LEN);
        feed(pass ? 10 : 0);
        ask_frame_t f; sensor_msg_t m;
        if (!ask_rx_get(&f)) { puts("FAIL: frame not received"); return 1; }
        msg_status_t s = sensor_msg_decode(f.data, f.len, &m);
        printf("pass %d: status %d dev %u ev %u ctr %u\n", pass, s, m.device, m.event, m.counter);
        if (pass == 0 && !(s == MSG_OK && m.device == 7 && m.counter == 1234 && m.event == 6 && m.status == 6 && m.temp == -123 && m.hum == 456 && m.vbat_mv == 3000)) fail = 1;
        if (pass == 1 && s != MSG_REPLAY) fail = 1;
    }
    puts(fail ? "FAIL" : "OK");
    return fail;
}
