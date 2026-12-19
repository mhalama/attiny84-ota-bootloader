#include "crypto.h"
#include "ble.h"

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

/* Two blocks in CBC mode: w = { x1, y1, x2, y2 } -> C1 = E(P1), C2 = E(P2 ^ C1), in place. */
__attribute__((noinline)) static void cbc2(const uint32_t key[4], uint32_t w[4])
{
    speck_encrypt(key, &w[0], &w[1]);
    w[2] ^= w[0];
    w[3] ^= w[1];
    speck_encrypt(key, &w[2], &w[3]);
}

/* Little-endian bytes of n words. */
__attribute__((noinline)) static void put_words(uint8_t *p, const uint32_t *w, uint8_t n)
{
    for (uint8_t i = 0; i < n; i++) {
        uint32_t v = w[i];
        for (uint8_t j = 0; j < 4; j++) {
            *p++ = v;
            v >>= 8;
        }
    }
}

void event_build(const uint32_t key[4], uint32_t counter, uint16_t device, uint8_t event,
                 uint8_t vbat, uint16_t arg, uint8_t out[EVENT_LEN])
{
    uint32_t w[4];

    w[0] = counter;
    w[1] = (uint32_t)device | ((uint32_t)event << 16) | ((uint32_t)vbat << 24);
    w[2] = arg;
    w[3] = EVENT_MAGIC ^ w[0] ^ w[1];           /* binds P2 to P1 */
    cbc2(key, w);
    put_words(out, w, 4);
}

void ack_build(const uint32_t key[4], uint32_t counter, uint16_t device, uint8_t flags,
               uint8_t out[ACK_LEN])
{
    uint32_t w[4];

    w[0] = counter;
    w[1] = (uint32_t)device | ((uint32_t)flags << 16);
    w[2] = ACK_MAGIC;
    w[3] = w[0] ^ w[1];
    cbc2(key, w);

    out[0] = device;
    out[1] = device >> 8;
    out[2] = flags;
    out[3] = 0;
    put_words(out + 4, &counter, 1);
    put_words(out + 8, w + 2, 2);
}

/* The cheap checks come first: the tag takes two Speck blocks. */
int16_t ack_check(const uint32_t key[4], const uint8_t *frame, uint16_t device, uint32_t counter)
{
    const uint8_t *data = frame + BLE_OFF_DATA;
    uint8_t expected[ACK_LEN], diff = 0;

    if (frame[BLE_OFF_INDEX] != (ACK_INDEX & 0xFF) || frame[BLE_OFF_INDEX + 1] != (ACK_INDEX >> 8) ||
        data[0] != (uint8_t)device || data[1] != (uint8_t)(device >> 8))
        return -1;
    ack_build(key, counter, device, data[2], expected);
    for (uint8_t i = 0; i < ACK_LEN; i++)
        diff |= expected[i] ^ data[i];
    return diff ? -1 : data[2];
}
