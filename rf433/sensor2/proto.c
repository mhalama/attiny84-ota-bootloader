#include "proto.h"
#include "speck.h"

void proto_build(const uint32_t key[4], uint32_t counter, uint8_t device,
                 uint8_t event, uint8_t status, int16_t temp, uint16_t hum,
                 uint8_t vbat, uint8_t out[PROTO_LEN])
{
    uint32_t x1 = counter;
    uint32_t y1 = (uint32_t)device | ((uint32_t)event << 8) | ((uint32_t)status << 16)
                  | ((uint32_t)vbat << 24);
    uint32_t x2 = (uint16_t)temp | ((uint32_t)hum << 16);
    uint32_t y2 = PROTO_MAGIC;
    uint8_t i;

    speck_encrypt(key, &x1, &y1);
    x2 ^= x1; y2 ^= y1;
    speck_encrypt(key, &x2, &y2);

    for (i = 0; i < 4; i++) {
        out[i]      = x1 >> (8 * i);
        out[4 + i]  = y1 >> (8 * i);
        out[8 + i]  = x2 >> (8 * i);
        out[12 + i] = y2 >> (8 * i);
    }
}

uint8_t dht22_decode(const uint8_t d[5], int16_t *temp, uint16_t *hum)
{
    if ((uint8_t)(d[0] + d[1] + d[2] + d[3]) != d[4]) return 0;
    int16_t t = ((d[2] & 0x7f) << 8) | d[3];
    *temp = (d[2] & 0x80) ? -t : t;
    *hum = ((uint16_t)d[0] << 8) | d[1];
    return 1;
}
