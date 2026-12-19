/* Speck64/128 (NSA, 2013): 64-bit block, 128-bit key, 27 rounds.
 * Block = two 32-bit words (x, y), little-endian on the wire. */
#ifndef SPECK_H
#define SPECK_H
#include <stdint.h>

/* key[0] = k0 (the "lowest" key word), key[1..3] = l0..l2 */
void speck_encrypt(const uint32_t key[4], uint32_t *x, uint32_t *y);
void speck_decrypt(const uint32_t key[4], uint32_t *x, uint32_t *y);
#endif
