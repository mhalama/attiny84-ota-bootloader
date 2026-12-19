/* Packet format (hardware independent, also used by the receiver tests).
 *
 * Payload = 16 bytes = two Speck64/128 blocks, CBC-chained:
 *   P1 = { x: counter,            y: device | event<<8 | status<<16 | vbat<<24 }
 *   P2 = { x: temp | hum<<16,     y: PROTO_MAGIC }
 *   C1 = E(P1);  C2 = E(P2 ^ C1)
 * Every byte of the packet influences the check word, so tampering or a wrong
 * key is detected with probability 1 - 2^-32. All words little-endian.
 *
 * event  (bitmask): what caused the report
 * status (bitmask): current state of ALL inputs, always complete
 * vbat: supply voltage in PROTO_VBAT_MV steps, 0 = not reported
 */
#ifndef PROTO_H
#define PROTO_H
#include <stdint.h>

#define PROTO_LEN        16
#define PROTO_MAGIC      0xA55A5AA5UL
#define PROTO_VBAT_MV    20     /* 255 -> 5.1 V */

#define EV_PIR           0x01   /* PIR changed */
#define EV_DIN           0x02   /* RCWL radar changed */
#define EV_TIMER         0x04   /* periodic measurement */
#define EV_BOOT          0x80   /* power-up / reset */

#define ST_PIR           0x01   /* PIR output high */
#define ST_DIN           0x02   /* RCWL radar output high */
#define ST_TEMP_OK       0x04   /* temp/hum valid (DHT22 read succeeded) */

/* temp in 0.1 degC (signed), hum in 0.1 %RH */
void proto_build(const uint32_t key[4], uint32_t counter, uint8_t device,
                 uint8_t event, uint8_t status, int16_t temp, uint16_t hum,
                 uint8_t vbat, uint8_t out[PROTO_LEN]);

/* DHT22 5-byte frame -> values; returns 1 if checksum OK */
uint8_t dht22_decode(const uint8_t d[5], int16_t *temp, uint16_t *hum);
#endif
