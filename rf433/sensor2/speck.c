#include "speck.h"

#define ROR8(v)  (((v) >> 8) | ((v) << 24))
#define ROL3(v)  (((v) << 3) | ((v) >> 29))
#define ROUNDS   27

/* The key schedule is computed on the fly: no round-key table in RAM. */
void speck_encrypt(const uint32_t key[4], uint32_t *px, uint32_t *py)
{
    uint32_t x = *px, y = *py;
    uint32_t k = key[0];
    uint32_t l[3] = { key[1], key[2], key[3] };
    uint8_t i, j = 0;

    for (i = 0; i < ROUNDS; i++) {
        x = (ROR8(x) + y) ^ k;
        y = ROL3(y) ^ x;
        if (i < ROUNDS - 1) {
            uint32_t t = (k + ROR8(l[j])) ^ i;
            l[j] = t;
            k = ROL3(k) ^ t;
            if (++j == 3) j = 0;
        }
    }
    *px = x; *py = y;
}

/* Used by the receiver / host tests only (not linked into the firmware). */
void speck_decrypt(const uint32_t key[4], uint32_t *px, uint32_t *py)
{
    uint32_t rk[ROUNDS], l[3] = { key[1], key[2], key[3] };
    uint32_t x = *px, y = *py, k = key[0];
    uint8_t i, j = 0;

    for (i = 0; i < ROUNDS; i++) {
        rk[i] = k;
        uint32_t t = (k + ROR8(l[j])) ^ i;
        l[j] = t;
        k = ROL3(k) ^ t;
        if (++j == 3) j = 0;
    }
    for (i = ROUNDS; i-- > 0; ) {
        y ^= x; y = (y >> 3) | (y << 29);
        x ^= rk[i]; x -= y; x = (x << 8) | (x >> 24);
    }
    *px = x; *py = y;
}
