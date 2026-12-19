/* Authenticated event of a chip, sent as a BLE advertisement: 'S' and 16 bytes
 * (two Speck64/128 blocks in CBC mode, like ../../rf433/sensor/proto.h).
 *
 *   P1 = { x: counter,        y: device | event << 16 | vbat << 24 }
 *   P2 = { x: arg,            y: EVENT_MAGIC ^ P1.x ^ P1.y }
 *   C1 = E(P1);  C2 = E(P2 ^ C1)
 *
 * P2 depends on all of P1 and the upper half of P2.x must be zero. Without the P1 term a
 * changed bit of C1 would only garble P1 and flip the same bit of P2.x, which is not checked
 * (that is how the 433 MHz packet works). Now a wrong key or any change of the 16 bytes is
 * detected with probability 1 - 2^-48. The counter never repeats
 * (it survives resets), the receiver drops what it has seen. Words are little-endian.
 *
 * device: chip ID (0x0100..0xFFFE), event: bit mask, vbat: supply voltage in 20 mV steps
 * (0 = unknown), arg: free, e.g. the number of wake-ups.
 */
#ifndef EVENT_H
#define EVENT_H
#include <stdint.h>

#define EVENT_MARK   'S'
#define EVENT_LEN    16
#define EVENT_MAGIC  0xB1E5A55AUL
#define EVENT_VBAT_MV 20

#define EV_TIMER     0x04   /* periodic wake-up */
#define EV_BOOT      0x80   /* power-up or reset */

/* Acknowledgement of an event, from the gateway to the chip. Advertisement in the format of
 * the phone's frames (index ACK_INDEX, 16 data bytes, see bootloader_api.h):
 *
 *   data[0..1] device ID, data[2] flags, data[3] 0, data[4..7] counter of the event,
 *   data[8..15] tag = C2 of  P1 = { x: counter, y: device | flags << 16 }
 *                            P2 = { x: ACK_MAGIC, y: P1.x ^ P1.y },  C1 = E(P1), C2 = E(P2 ^ C1)
 *
 * The tag depends on the counter, so an old acknowledgement is useless, and on the flags, so
 * they cannot be changed. ACK_MAGIC has bits in the upper half of P2.x, which an event
 * (P2.x = arg, 16 bits) never has: a tag can not be taken from an event. All words are
 * little-endian.
 */
#define ACK_INDEX    0xFFFCu   /* next to BL_IDX_BOOT; the bootloader ignores it */
#define ACK_LEN      16
#define ACK_MAGIC    0xA5C0DE1BUL
#define ACK_STAY_AWAKE 0x01    /* flag: the chip stays awake and listens (STAY_AWAKE_MS) */

#endif
