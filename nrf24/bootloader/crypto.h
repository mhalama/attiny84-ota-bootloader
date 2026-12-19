#ifndef CRYPTO_H
#define CRYPTO_H

#include <stdint.h>

#include "event.h"

/* Speck64/128 (NSA, 2013): 64-bit block, 128-bit key, 27 rounds. Encryption only.
 * Block = two 32-bit words (x, y). key[0] = k0, key[1..3] = l0..l2. */
void speck_encrypt(const uint32_t key[4], uint32_t *x, uint32_t *y);

/* The 16 bytes of an event (see event.h). */
void event_build(const uint32_t key[4], uint32_t counter, uint16_t device, uint8_t event,
                 uint8_t vbat, uint16_t arg, uint8_t out[EVENT_LEN]);

/* The 16 data bytes of the gateway's acknowledgement (see event.h). */
void ack_build(const uint32_t key[4], uint32_t counter, uint16_t device, uint8_t flags,
               uint8_t out[ACK_LEN]);

/* frame = a decoded packet (ble_decode_frame). Returns the flags of the acknowledgement if it
 * confirms the event with this counter of this device, -1 otherwise. */
int16_t ack_check(const uint32_t key[4], const uint8_t *frame, uint16_t device, uint32_t counter);

#endif
