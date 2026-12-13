#include "sensor_msg.h"
#include "speck.h"
#include "keys.h"

#define MAGIC 0xA55A5AA5u

static uint32_t last_ctr[256];
static bool     seen[256];

void sensor_msg_reset(void) {
    for (int i = 0; i < 256; i++) seen[i] = false;
}

static uint32_t le32(const uint8_t *p) {
    return p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24;
}

msg_status_t sensor_msg_decode(const uint8_t *d, uint8_t len, sensor_msg_t *m) {
    if (len != 4 + 16) return MSG_BAD_LEN;
    d += 4;                                         // preskoc to,from,id,flags
    uint32_t c1x = le32(d), c1y = le32(d + 4), c2x = le32(d + 8), c2y = le32(d + 12);
    uint32_t x1 = c1x, y1 = c1y, x2 = c2x, y2 = c2y;
    speck_decrypt(SENSOR_KEY, &x1, &y1);
    speck_decrypt(SENSOR_KEY, &x2, &y2);
    x2 ^= c1x; y2 ^= c1y;                           // CBC
    if (y2 != MAGIC) return MSG_BAD_KEY;
    m->counter = x1;
    m->device = y1 & 0xff;
    m->event = (y1 >> 8) & 0xff;
    m->status = (y1 >> 16) & 0xff;
    m->vbat_mv = (y1 >> 24) * 20;                   // PROTO_VBAT_MV
    m->temp = (int16_t)(x2 & 0xffff);
    m->hum = x2 >> 16;
    // vysilac posila kazdy paket 2x se stejnym citacem -> duplicita = replay
    if (seen[m->device] && (int32_t)(x1 - last_ctr[m->device]) <= 0) return MSG_REPLAY;
    seen[m->device] = true;
    last_ctr[m->device] = x1;
    return MSG_OK;
}
